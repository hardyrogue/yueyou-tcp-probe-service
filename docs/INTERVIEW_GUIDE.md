# Java TCP探测服务答辩指南

本指南只描述当前仓库实现。命令与实际测试结果见README及VALIDATION_LOG；不声称高并发性能、可用性指标或公网部署。

## 1. 两分钟介绍

我实现了一个Java TCP连接探测后端。客户端通过HTTP提交单个或最多100个目标，服务在H2中一起创建任务和逐项目标，立即返回任务ID，后台固定10个消费者建立真实TCP连接，客户端轮询进度和结果。限流按目标数计费，容量100、每秒恢复10，另外限制未完成目标1000个，防止大批量绕过限流或无限排队。

实现用Spring Boot、JdbcTemplate、Flyway和JDK Socket，没有使用现成探测SDK。主要关注事务边界、总超时预算、Socket释放、批量部分失败、重启恢复和可复现交付。开发中强杀测试发现H2默认延迟刷盘可能丢刚提交的任务，因此改为WRITE_DELAY=0并重新验证。提供本地Jar、Docker Compose、真实回环Smoke和逐模块学习文档。

这是基于当前代码的介绍模板；个人贡献和掌握程度应以本人实际开发、学习及答辩能力陈述，不把AI协助生成内容说成已独立掌握。

## 2. 完整调用链

```mermaid
sequenceDiagram
    participant C as Client
    participant API as ProbeTaskController
    participant S as ProbeTaskService
    participant DB as H2 / Repository
    participant W as ProbeWorker
    participant P as TcpProbe
    C->>API: POST targets
    API->>S: validated request
    S->>S: backlog + TokenBucket
    S->>DB: create task + target transaction
    DB-->>S: committed task ID
    S-->>C: 202 pending
    W->>DB: claimNext short transaction
    W->>P: DNS + Socket outside transaction
    P-->>W: typed measurement
    W->>DB: complete + aggregate transaction
    C->>API: GET task ID
    API->>DB: repeatable-read snapshot
    DB-->>C: ordered results and progress
```

## 3. 核心源码导读

以下路径位于`src/main/java/com/yueyou/tcpprobe/`，方法名均可在仓库找到。

| 顺序 | 类/方法 | 必须能解释 |
| --- | --- | --- |
| 1 | api/dto/ProbeTaskRequest、validation/HostValidator.valid | 批量/字段约束，为什么校验阶段不做DNS |
| 2 | api/ProbeTaskController.submit/find | 202快照、UUID校验和GET语义 |
| 3 | service/ProbeTaskService.submit | 准入锁、容量、按目标计费、提交未知为什么不退款 |
| 4 | limit/TokenBucket.consume | 单调时钟、补充/扣费原子性与Retry-After |
| 5 | repository/ProbeTaskRepository.create/claimNext | 父子事务、父锁、条件更新、为什么连接前先提交 |
| 6 | probe/TcpProbe.probe | DNS总预算、多候选、0超时陷阱、错误优先级 |
| 7 | probe/JdkDnsResolver.resolve、JdkSocketConnector.connect | 有界DNS池、取消限制、try-with-resources |
| 8 | repository/ProbeTaskRepository.complete/find | 同批完成竞争和同快照查询、不可达不等于任务失败 |
| 9 | worker/ProbeWorker.start/stop、repository.recover | 单JVM恢复、关闭顺序、故障退出 |
| 10 | src/main/resources/db/migration/V1__create_probe_tables.sql | CHECK/FK/唯一位置与跨行逻辑的分工（位于资源目录） |

## 4. 关键问题与追问

**TCP连接成功等于业务健康吗？** 不等。只建立并关闭连接，不发送应用载荷；HTTP/TLS/业务返回值均未验证。目标不通也可能是路由、防火墙或超时，不直接断言服务器宕机。

**为什么不使用ping或InetAddress.isReachable？** 它们不是对任意指定端口的等价TCP探测，题目明确连接探测，因此直接Socket.connect。

**固定10线程为什么还要令牌桶？** 线程数是同时在做几项，令牌桶是按时间允许接受多少目标。每次1ms时10线程也可能高速发起大量连接；每批100目标也必须扣100枚。

**为什么不用每个目标一个@Async？** 需要明确有界资源和持久任务；仅注解不会自动提供重启恢复、全局目标额度或数据库状态机。当前队列在DB，执行器只运行固定消费者循环。

**connect设置3秒为什么还需要DNS池？** 地址解析发生在连接之前，JDK connect参数不能包住先前解析；独立有界解析池按剩余预算等待。系统解析可能不立即被中断，因此不宣称完全可撤销。

**怎么避免0毫秒导致无限等待？** 先算剩余单调时间；不足1ms直接timeout，不把截断后的0传给connect。还有迟到成功结果的预算检查。

**如何避免任务一半写入？** create在同一事务插入父和全部子行；批内字段错在HTTP层整批拒绝，数据库失败也整体回滚。

**为什么完成时先锁父行？** 两个末项目标如果分别更新后都看不见另一事务结果，可能都认为“还没完成”。父锁让汇总串行，最后获得锁的线程看到已提交结果，正确写终态。

**为什么全部目标失败仍completed？** 目标网络结果和平台执行结果是不同维度。已完成有效测量就是completed，内部错误才failed，internal_error的reachable为空。

**如何恢复？** 单H2文件限制一个JVM，旧JVM退出后新实例才打开。启动先恢复非终态目标，已completed不动；尚未落库测量可能重复，不承诺恰好一次。强杀、文件重开和真实Jar恢复分别有测试。

**数据库COMMIT失败时可以直接退令牌吗？** 不能，可能实际已提交。TransactionSystemException保留扣费；已确认回滚才退款，避免超发。即使丢了HTTP响应，重复POST也明确是新测量，不提供幂等承诺。

**为什么不直接shutdownNow？** 中断不保证终止系统DNS，且可能影响嵌入DB的IO。先停准入/领取，等待或关闭Socket，再等消费者结束，最后关数据源；DNS池独立且不访问DB。

## 5. 测试证据与讲解顺序

先运行TcpProbeSmokeTest证明真实网络；再用ProbeTaskApiTest的Latch展示POST先返回；用TokenBucketTest/RateLimitApiTest解释并发扣费；用RepositoryWorkerTest展示跨批共享10槽、父终态竞争、恢复和强杀；最后verify的DeliveryAcceptanceIT展示最终Jar的真实HTTP与连接链路。

单元/Mock测试不等于真实网络；内存H2不等于文件持久；镜像构建不等于容器接口访问；设计图不等于实际功能。准确区分这些证据是答辩重点。

## 6. 模块资料与取舍

- [需求设计](interview/00-requirements-and-design.md)
- [初始化与迁移](interview/01-bootstrap-and-persistence.md)
- [TCP核心](interview/02-tcp-probe.md)
- [HTTP批量与限流](interview/03-http-batch-and-limits.md)
- [并发与恢复](interview/04-concurrency-and-recovery.md)
- [交付与测试](interview/05-delivery-and-testing.md)

替代方案和当前未实现范围见DESIGN：没有Redis、Netty、多实例调度、协议健康检查、自动重试、鉴权或公网部署，不将它们当作当前亮点。
