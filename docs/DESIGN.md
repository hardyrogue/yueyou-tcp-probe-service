# Java TCP连接探测服务设计

TCP-Java-v1，2026-11-27。本文与当前源码对齐，记录已实现的设计及取舍；运行结果单独见VALIDATION_LOG。新题要求HTTP接收任务、后台TCP探测、批量、限流和可复现交付，用户指定Java。需求见 [REQUIREMENTS](REQUIREMENTS.md)，测试见 [TEST_PLAN](TEST_PLAN.md)。

## 1. 技术与范围

| 选择 | 理由与边界 |
| --- | --- |
| Java17 | 本机已验证17.0.13，可避免为本题额外升级JDK；主线不再使用Python |
| Spring Boot3.5.x / Spring MVC | 配置、JSON、校验、HTTP错误、生命周期成熟；N1固定实际可解析的补丁版本，不使用动态LATEST |
| Maven + Wrapper | pom固定父版本、直接依赖和非BOM插件版本；Wrapper固定构建工具版本；UTF-8源码与报告编码 |
| Spring JDBC / JdbcTemplate / TransactionTemplate | 两张业务表与显式SQL容易阅读和解释；不引入JPA或通用仓储抽象 |
| H2文件数据库 | Java进程内启动并持久化，无需安装额外数据库；测试使用同一数据库产品，不冒充PostgreSQL一致性证据 |
| Flyway | SQL迁移可重复启动并校验，不用运行时自动建表代替版本管理 |
| JDK Socket / InetAddress / ThreadPoolExecutor | 自行实现探测和受限执行，不用封装好的第三方探测组件 |
| 自实现简单全局令牌桶 | 核心算法短小，按目标计费，容易做确定性并发测试；不引入Redis或限流框架 |
| JUnit5 / Spring Boot Test / Mockito | 业务、HTTP、线程竞争、数据库与真实本地Socket测试；依赖由Boot BOM管理并实际验证 |
| Dockerfile / Compose | 可复现运行；本地java -jar也必须可运行，不把Docker当唯一前提 |

Spring Boot3.5支持Java17及Maven3.6.3以上；已用本机JDK17.0.13/Maven3.9.11编译并验证Boot3.5.16，也在Linux镜像中验证同一源码。[官方系统要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)

H2仅使用本地文件模式，关闭Web Console，不启用AUTO_SERVER或TCP Server。该模式数据库只能由一个JVM打开，第二实例应在启动数据库时失败。支持的是单机、单JVM、一个Spring应用上下文，不宣称分布式或多副本限流。[H2嵌入模式](https://h2database.com/html/features.html)

文件URL设置WRITE_DELAY=0。N4的独立JVM强杀测试发现默认延迟刷新可能丢失刚提交的任务，已修改并通过回归；不靠延时睡眠掩盖此窗口。[H2提交与刷新设置](https://h2database.com/html/commands.html#set_write_delay)

不做前端、鉴权、音频/LLM、端口范围展开、定时扫描、协议健康检查、自动指数重试或分布式Worker。Netty/NIO/虚拟线程有使用场景，但10个有界IO工作线程已经足够本题，暂不引入额外模型。

## 2. 架构与模块

```mermaid
flowchart LR
    Client[客户端 / probes.http] --> API[Spring MVC<br/>提交与查询]
    API --> Admission[参数校验 / 令牌桶 / 积压控制]
    Admission --> DB[(H2文件数据库<br/>task + target)]
    Worker[同JVM固定10个后台消费者] --> DB
    Worker --> DNS[有界DNS线程池]
    Worker --> Socket[JDK Socket.connect]
    Socket --> Target[指定host和port]
    Flyway[Flyway SQL迁移] --> DB
```

当前核心目录：

```text
pom.xml / mvnw / mvnw.cmd / .mvn/wrapper/
src/main/java/com/yueyou/tcpprobe/
  TcpProbeApplication.java
  config/ProbeProperties.java           配置与合法性校验
  api/ProbeTaskController.java          POST / GET
  api/dto/                             Java record请求/响应
  api/GlobalExceptionHandler.java       统一HTTP错误
  service/ProbeTaskService.java         提交事务、查询和准入
  repository/ProbeTaskRepository.java   JDBC任务/目标和状态操作
  domain/                              状态、结果、配置无关领域值
  probe/TcpProbe.java                   单目标测量，预算与错误归类
  probe/DnsResolver.java                可注入解析接口
  probe/JdkDnsResolver.java             有界系统解析
  probe/SocketConnector.java            可注入连接接口
  probe/JdkSocketConnector.java         Socket与关闭管理
  worker/ProbeWorker.java               消费、检查点、恢复、启停
  limit/TokenBucket.java                按目标数量扣费
  tools/LocalTools.java                 离线演示TCP目标与镜像健康检查
src/main/resources/application.yml
src/main/resources/db/migration/V1__create_probe_tables.sql
src/test/java/com/yueyou/tcpprobe/       JUnit5单元/集成/本地TCP Smoke
api/probes.http
scripts/                               后续真实启动与演示脚本
docs/interview/                        每模块十项资料
```

不为每个类再造接口；只有时间源、DNS和Socket等需替换的外部行为保留清晰测试边界。Controller不执行连接探测，Repository不发网络请求。网络调用不持有事务或数据库连接。

## 3. API与输入契约

### 提交

`POST /v1/probe-tasks`，JSON，单目标与批量共用：

```json
{
  "targets": [
    {"host": "127.0.0.1", "port": 9001},
    {"host": "localhost", "port": 9002}
  ],
  "timeout_ms": 3000
}
```

规则：targets长度1～100；port必须整数1～65535；timeout_ms默认3000、范围100～10000，作用于**每个目标开始执行后的总预算**，不含数据库排队等待。重复目标保留并分别计费，position按输入顺序编号。批内任一参数无效则整批400，不部分入库。

host支持IPv4、IPv6字面量与ASCII DNS名称（包括localhost）；不接受URL、协议、路径、附带端口、空白、IPv6方括号或scope id。IPv4使用四段十进制；域名按DNS标签长度和字符规则检查，IPv6按字面量规则检查，不在HTTP校验阶段做DNS或联网。非ASCII域名先由客户端提供punycode；国际化域名自动转换不是本题核心。使用Bean Validation加host校验器，Jackson拒绝未知字段及数值类型的宽松转换。

事务提交后202：

```json
{
  "task_id": "UUID",
  "status": "pending",
  "poll_url": "/v1/probe-tasks/UUID"
}
```

pending是创建时快照；消费者可能在响应发送前已经领取。HTTP需要等待校验和持久化，但不等待DNS、TCP或全部批量完成。重复POST默认是新测量，无幂等键承诺；响应丢失后重发可能产生新任务，这是明确取舍。

### 查询

`GET /v1/probe-tasks/{task_id}`，200，返回task_id、status、timeout_ms、total、completed_count、reachable_count、unreachable_count、internal_error_count、时间、task_error、results。results始终按position排序，包括pending/running项。

每项目标返回position、host、port、status、outcome、reachable、connected_ip、duration_ms、connect_ms、error及起止时间。未完成时outcome/reachable/耗时/结果为空；internal_error时reachable为空，避免把服务自身错误伪称网络不通。已完成的网络测量中reachable仅连接成功为true，其余已知失败为false。

### 错误和健康

错误统一为`{"error":{"code":"...","message":"...","details":{}},"request_id":"..."}`。400参数/JSON/UUID错误；404任务不存在；405方法错误；429令牌不足并含Retry-After；503积压满、停止接收或数据库暂不可用；500未预期服务异常。端口不可达不是HTTP400/500，而是后台结果。异常信息不原样输出Java堆栈或完整请求体。

提供`GET /health`，检查应用和数据库/Worker就绪，不联网探测外部目标。DTO使用snake_case序列化，以保持上述契约；字段类型由真实HTTP测试确认。

## 4. 数据模型与状态

两张业务表，另有Flyway自身的迁移历史表，不把它计为业务表。

| probe_task字段 | 类型与规则 |
| --- | --- |
| id | UUID主键，应用生成 |
| status | VARCHAR CHECK：pending/running/completed/failed |
| timeout_ms / total_count | INTEGER；100～10000 / 1～100 |
| created_at / started_at / finished_at | TIMESTAMP WITH TIME ZONE；API输出UTC ISO8601 |
| recovery_count | INTEGER默认0；记录重启继续执行，不代表业务自动重试 |
| error_code / error_message | 服务级故障的安全信息，正常网络失败不填 |

| probe_target字段 | 类型与规则 |
| --- | --- |
| id / task_id | UUID主键；task_id非空FK关联任务，ON DELETE CASCADE |
| position / host / port | position≥0，UNIQUE(task_id,position)；host≤253字符；port1～65535 |
| status | pending/running/completed |
| outcome | reachable/connect_error/timeout/dns_error/network_error/internal_error，未完成为空 |
| connected_ip | 仅成功时填实际连接的IP，不触发反向DNS |
| duration_ms / connect_ms | 非负数；总测量耗时 / 成功那次连接耗时，失败connect_ms为空 |
| error_code / error_message | 安全归一化原因，成功为空 |
| started_at / finished_at | 该项目标测量时间，未发生时为空 |

索引：task(created_at,id)、target(status,task_id,position)、target(task_id,position)。不重复持久化聚合计数；查询从子表统计，结果写入后同事务判断任务是否全部完成。使用prepared参数绑定，不拼接用户SQL。

迁移CHECK保证目标completed时outcome/finished_at非空，pending/running时结果字段为空；任务终态有finished_at。父任务与所有子目标的聚合一致性由同一完成事务保证，不能用单行CHECK冒充跨表约束。

```mermaid
erDiagram
    PROBE_TASK ||--|{ PROBE_TARGET : contains
    PROBE_TASK {
        uuid id PK
        string status
        int timeout_ms
        int total_count
        int recovery_count
    }
    PROBE_TARGET {
        uuid id PK
        uuid task_id FK
        int position
        string status
        string outcome
    }
```

```mermaid
stateDiagram-v2
    [*] --> pending: 接受并持久化
    pending --> running: 首项目标领取
    running --> completed: 所有测量完成且无内部错误
    running --> failed: 所有目标终结且有内部错误
    running --> pending: 单实例重启恢复未完成项
    completed --> [*]
    failed --> [*]
```

目标测量失败仍是“完成了一次测量”，不是没有执行。全部连接被拒绝/超时/DNS失败时任务仍completed；仅内部执行故障导致failed。单目标内部异常转为internal_error，其他目标继续，全部结束后父任务failed，避免一项失败吞掉整批结果。

```mermaid
flowchart TD
    A[POST目标列表] --> V[校验 / 令牌 / 积压]
    V --> TX[事务创建父任务和目标]
    TX --> R[202返回任务ID]
    TX --> W[消费者短事务领取]
    W --> DNS[有界DNS与剩余预算]
    DNS --> C[TCP候选逐个连接]
    DNS --> E[解析错误或超时]
    C --> O[可达或连接失败结果]
    E --> SAVE[事务保存逐项结果并汇总]
    O --> SAVE
    SAVE --> END[completed或内部错误failed]
    R --> GET[GET轮询进度和结果]
```

## 5. 真实TCP探测

1. 消费者领取目标后用System.nanoTime建立截止时间，墙上时间仅用于created/started等记录。
2. 对主机解析使用可注入DnsResolver。JDK实现通过独立小型有界线程池执行InetAddress.getAllByName，Future.get只等待剩余总预算。得到IPv4/IPv6候选后按返回顺序去重。
3. 对每个候选新建Socket，使用已解析InetAddress构造InetSocketAddress，避免connect前隐式再次DNS；每个地址超时为`min(剩余预算,1000ms)`。剩余不足1ms时结束，绝不把取整后的0传入connect。
4. Socket.connect成功立即记录connected_ip和connect_ms，关闭连接，不发送应用数据、不做TLS/HTTP检测。失败在剩余预算内尝试下一地址；所有Socket用try-with-resources关闭。
5. duration_ms包含DNS排队/解析、失败候选和成功连接，connect_ms只计成功候选的connect。域名可能有多个地址，返回结果不承诺已遍历全部地址：总预算用尽即结束。

Socket.connect的0超时表示无限等待，且是建立连接的超时；设计不把它当作域名解析的总期限。[JDK Socket文档](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/net/Socket.html)

| 异常或情况 | 结果 |
| --- | --- |
| connect成功 | reachable |
| UnknownHostException / 没有可用地址 | dns_error |
| 总预算或候选连接超时，最终无成功 | timeout；DNS_TIMEOUT或CONNECT_TIMEOUT区分阶段 |
| ConnectException | connect_error，包含连接拒绝等连接建立失败；不靠英文消息断言所有系统都一定是ECONNREFUSED |
| NoRouteToHostException等其他网络IOException | network_error |
| DNS线程池拒绝或程序内部异常 | internal_error，不能伪称目标不通 |

候选有成功则成功；无成功时优先timeout，其次其他网络错误，只有全部都是ConnectException时为connect_error。DNS错误只在解析阶段归类。目标不通不能推出主机宕机，TCP连接成功也不能推出应用健康。

DNS线程池默认2线程+20个等待位、AbortPolicy。解析等待计入总预算；超时取消Future并移除仍在队列中的任务。**JDK/操作系统解析未必能被中断立即终止**，不宣称Future.cancel等于结束系统调用；有界池防止无上限增加线程，饱和以明确internal_error报告。DNS线程为daemon且绝不访问数据库。InetAddress的系统解析与缓存是实际运行环境的一部分，测试替换解析器以避免依赖公网。[JDK主机解析文档](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/net/InetAddress.html)

## 6. 限流、并发与队列

这些是三项不同限制，具体值由本设计选择，PDF未规定数值：

| 限制 | 默认 | 行为 |
| --- | --- | --- |
| 目标数令牌桶 | 容量100，恢复10个目标/秒 | 一批N个目标扣N令牌；不足整批429，Retry-After为缺口/恢复速率向上取整 |
| 执行并发 | 10个长期消费者线程 | 每线程一次处理一个目标，每目标串行连接候选；正常最多10个在途TCP connect |
| 未完成积压 | pending+running目标≤1000 | 申请超过上限503+Retry-After；不把所有目标先拉进内存 |

令牌桶使用System.nanoTime及synchronized/同一ReentrantLock保护补充、检查和扣除：`tokens=min(capacity,tokens+elapsed*rate)`。不使用Thread.sleep等待令牌，也不让HTTP线程执行探测。请求参数不合法不扣令牌；容量必须≥最大批量，否则有合法请求永远不能被接受。

准入锁只串行提交的短临界区：检查停止状态、数据库积压、令牌、扣费、创建任务与目标的事务。插入确认回滚可返还令牌；提交结果不明时保持扣费并记录错误，不盲目补偿造成超发。恢复令牌时同样加锁并限制不超容量。消费者完成只减少积压，所以并发完成最多导致保守拒绝，不会使提交超过上限。

令牌状态只保存在当前JVM，重启恢复满桶，这是简单限流的明确边界；持久化的是任务与测量结果。GET轮询不消耗探测令牌，不按X-Forwarded-For推断客户端配额。限流是单服务全局的，不宣称多实例或跨重启的严格速率保证。

消费者执行器固定10线程，显式有界队列，仅提交10个长期消费循环；用户任务排在数据库，不往线程池无限submit。DNS使用独立有界执行器，禁止消费者等待“同一个已占满池”里的子任务。两池均不用CallerRunsPolicy/DiscardPolicy，防止把网络阻塞转移到调用线程或静默丢任务。[JDK线程池与拒绝策略](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html)

## 7. 事务、领取和恢复

| 场景 | 数据库内 | 事务外 |
| --- | --- | --- |
| 接受批量 | 一起插入task和全部target；全部提交后202 | 仅校验、令牌和响应，不联网 |
| 领取 | 无锁选候选ID；先锁父task，再锁target，重查pending；改running并提交 | DNS、Socket和等待 |
| 完成 | 同样父→子顺序，更新逐项结果，再聚合余项并确定父任务终态 | 测量计算和socket关闭 |
| 恢复 | 启动后重置未完成running目标、保留已完成目标、恢复父状态/次数 | 启动消费者 |

每个消费者使用自己的JDBC事务，不在线程之间传递Connection。TransactionTemplate限定短事务；CAS状态条件与UNIQUE(task_id,position)作为最终不变量。候选按父任务created_at、id和position排序，竞争失败重新选；不宣称每个批次平均分配槽位，但有限批量下FIFO会推进。

父行先锁可串行同一批次的状态汇总，避免两个最后完成目标互相漏看而父任务永远running。所有路径锁序一致，不在外部连接时持锁。READ COMMITTED足够；未出现明确问题不增加分布式锁或SERIALIZABLE。

无法持久化结果的数据库故障不能被Worker吞掉后继续运行。此时停止接收/领取、就绪状态失败、记录安全错误并触发应用非零退出；未确认的结果保留为未完成，由下一次启动恢复。不会为了掩盖数据库故障把目标写成“网络不通”。

H2默认文件模式限制一个JVM，N1须实测第二进程拒绝。启动在迁移通过、数据库就绪后，先把非终态任务的running目标改pending；已完成结果保留，不重复探测。按子项重算父状态；未完成任务恢复排队，再开启HTTP就绪和消费者。进程崩溃后重新连接可能重复一次未落库的TCP测量，不承诺恰好一次；没有自动业务重试或上传幂等概念。

正常关闭用SmartLifecycle：停止接收和领取、唤醒等待线程，给在途测量15秒完成；需提前停止则关闭登记的活动Socket，由网络线程退出并在短事务中重新排队未完成项。不要对正在执行嵌入式数据库操作的线程粗暴shutdownNow；消费者结束后再关闭DataSource。DNS线程池单独取消等待任务，系统解析可能继续到返回，但不触碰DB。数据库文件锁只能在旧JVM终止或有序关闭后释放。

H2文档特别说明中断执行嵌入数据库IO的线程存在风险，因此取消仅用于隔离的DNS工作及关闭Socket，不把中断当通用事务回滚手段。[H2线程中断边界](https://h2database.com/html/features.html)

## 8. 配置、日志和启动

计划配置：SERVER_PORT=8080，DB_FILE=./data/probe（转为H2本地file URL，禁用AUTO_SERVER），MAX_BATCH_SIZE=100，PROBE_CONCURRENCY=10，DEFAULT_TIMEOUT_MS=3000，MAX_TIMEOUT_MS=10000，PER_ADDRESS_TIMEOUT_MS=1000，RATE_CAPACITY=100，RATE_REFILL_PER_SECOND=10，MAX_OUTSTANDING_TARGETS=1000，DNS_THREADS=2，DNS_QUEUE_CAPACITY=20，SHUTDOWN_GRACE_SECONDS=15。

使用@ConfigurationProperties与Bean Validation验证相互关系；application.yml仅含安全默认值，.env.example供Compose引用。Spring Boot原生不会因为存在.env就自动加载它，本地步骤需显式设置环境变量或使用命令行参数。无模型Key或远端数据库要求。

SLF4J日志包含request_id、task_id、target_id、position、host/port、生命周期event、outcome、耗时、安全错误码。关键事件为创建、限流/积压拒绝、领取、解析/连接完成、逐项结果、父任务终态、恢复、启动/关闭；日志格式可用固定key=value，不额外堆栈JSON日志框架。内部堆栈可在服务日志中定位，但不进API，不记录完整JSON请求或不必要的凭据。

Flyway使用db/migration的版本SQL；Boot启动在消费者之前完成迁移，迁移失败不能进入就绪状态。[Flyway的H2支持](https://documentation.red-gate.com/flyway/reference/database-driver-reference/h2)

已提供Maven Wrapper、java -jar、Docker Compose和ServerSocket演示入口；Compose使用同一镜像的app与可选tcp-demo，持久化/data。LocalTools在创建Spring上下文前处理--demo-tcp/--check-health模式，不打开H2。容器内localhost指自身，演示目标用tcp-demo。实际运行命令见README，验收结果见VALIDATION_LOG。

## 9. 设计取舍与限制

| 决策 | 原因与替代方案 |
| --- | --- |
| D-01 Java17 + Boot3.5 | 遵守语言要求并复用已验证JDK；更高JDK/Boot可用但本题无升级需求，N1固定实际版本 |
| D-02 H2 + JDBC | 单Jar可启动，SQL可解释；PostgreSQL适合后续多实例，但增加当前启动依赖；不承诺只改URL就兼容全部SQL |
| D-03 后台任务+轮询两接口 | 体现后台执行且批量不会占住HTTP；同步批量更简单但易长时间阻塞 |
| D-04 目标粒度并发与计费 | 防止按请求限流被100目标批量绕过；固定10线程不等于每秒10次 |
| D-05 标准Socket + 有界DNS池 | 易解释且满足禁用第三方探测组件；NIO/Netty或虚拟线程可减少线程开销但增加本题无必要的实现差异 |
| D-06 保留重复目标、无自动重试 | 一次提交表示一次测量；重试会改变采样语义；重复POST是新任务 |
| D-07 DNS和connect共用总预算 | connect超时不能覆盖域名解析；DNS系统调用取消的能力有限，明确边界并限制资源 |
| D-08 网络失败仍completed | 测量成功执行与目标可达是两个维度，避免把结果混成平台故障 |
| D-09 两张业务表和单JVM恢复 | 防止纯内存任务丢失；不继承录音项目的租约/心跳/自动重试/文件补偿四表设计 |
| D-10 Java17/Spring Boot/JUnit5为当前主线 | 旧Python、SQLite草稿及旧43项测试不再是当前实现承诺；历史事实单独保留 |

已实际编译并测试的BOM版本：Spring JDBC6.2.19、H22.3.232、Flyway11.7.2；不将它们的组合泛化为其他数据库兼容结论。已知限制：单JVM、本地文件；重启恢复满桶；网络结果受时点/路径影响；DNS取消不保证强制终止；无历史清理API。测试发现和实际验收见VALIDATION_LOG，不以设计图替代结果。
