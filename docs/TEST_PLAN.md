# Java TCP探测：测试与验收规格

TCP-Java-v1，2026-11-27。30项验收规格已映射到当前测试源码；实际通过/失败/跳过数量见VALIDATION_LOG。参数化用例数不等于规格数量。 不沿用旧录音的T01～T43。

## 1. 方法与边界

- JUnit5单元：TokenBucket、host/port校验、错误分类、预算计算；注入Clock/LongSupplier、DnsResolver、SocketConnector，避免真实等待和公网DNS。
- HTTP：Spring Boot Test + MockMvc验证DTO/校验/错误结构，真实端口集成另用TestRestTemplate完成提交与轮询；不能只调Service冒充API验收。
- TCP真实路径：JUnit启动回环ServerSocket，使用操作系统分配端口；连接拒绝使用受控本地端口，防止测试间端口冲突。超时和DNS失败用确定性注入，不依赖某个“应该不可达”的公网IP。
- 并发：CountDownLatch、CyclicBarrier和AtomicInteger精确控制交错；测试有最大等待期限，失败不能挂住构建；不靠Thread.sleep猜调度。
- 数据库：使用与运行一致的H2和实际Flyway迁移；内存库仅用于普通测试，文件库/独立JVM验证持久化、进程锁与恢复。测试库使用@TempDir，不清理用户真实数据。
- 独立Smoke：真实JDK Socket + 回环服务，不需要Key或公网；单列执行结果，不能把Mockito测试计作真实TCP成功。

## 2. 用例矩阵

以下为真实测试类，位于`src/test/java/com/yueyou/tcpprobe/`；probe/limit/service子包见代码树。

| ID | 场景 | 断言 | 实际测试类 |
| --- | --- | --- | --- |
| TCP-T01 | 单目标提交 | 202/pending/UUID/poll_url；一父一子；提交已持久化 | ProbeTaskApiTest |
| TCP-T02 | 批量混合结果 | 每项独立、按position顺序返回、进度统计正确、不丢失败项 | ProbeTaskApiTest |
| TCP-T03 | HTTP不等待测量 | Connector用Latch阻塞时POST已返回，测试主动释放后才有结果 | ProbeTaskApiTest |
| TCP-T04 | 目标数/重复项 | 1和100合法，0和101拒绝；重复host:port保留且分别计费 | ProbeTaskApiTest |
| TCP-T05 | 端口边界/类型 | 1/65535合法；0/负数/65536/字符串/小数/bool/null等400 | TcpProbeTest / ProbeTaskApiTest |
| TCP-T06 | host语法 | IPv4、IPv6、ASCII域名和localhost；空/URL/路径/空白/方括号IPv6/无效标签拒绝 | TcpProbeTest / ProbeTaskApiTest |
| TCP-T07 | 时间预算边界 | 默认3000；100/10000合法；0/越界拒绝；剩余取整不得传connect timeout=0 | TcpProbeTest |
| TCP-T08 | JSON与批内原子校验 | 非JSON、未知字段、缺字段、单项非法整批400且无DB/令牌变化 | ProbeTaskApiTest |
| TCP-T09 | 查询状态与资源 | pending/running/终态可见；不存在404、UUID非法400；未完成结果为null | ProbeTaskApiTest |
| TCP-T10 | 真实本地可连接 | JDK Socket连接回环ServerSocket，reachable=true、connected_ip、非负耗时 | TcpProbeSmokeTest |
| TCP-T11 | 本地连接拒绝 | 真实连接受控本地关闭端口；connect_error而非HTTP500；不靠英文异常文本归类 | TcpProbeSmokeTest |
| TCP-T12 | DNS错误/资源饱和 | 注入UnknownHost、空地址、DNS拒绝执行；分别dns_error/internal_error | TcpProbeTest |
| TCP-T13 | DNS及连接超时 | 可控Future/Connector触发超时；总预算包含DNS排队，阶段错误码正确 | TcpProbeTest |
| TCP-T14 | 多IP候选 | 第一失败第二成功、去重、候选预算/总预算、混合错误优先级与每个Socket关闭 | TcpProbeTest |
| TCP-T15 | IPv6 | 本地IPv6可用则真实连接；不支持时显式skip；IPv4回环不可随之跳过 | TcpProbeSmokeTest |
| TCP-T16 | 资源与取消 | 成功/拒绝/超时/异常/关闭均释放Socket；DNS取消移除排队任务，不宣称中断必然结束系统解析 | TcpProbeSmokeTest / DnsBoundTest |
| TCP-T17 | 全部目标不可达 | 全部测量完成则task completed；completed_count等于total；不是平台failed | ProbeTaskApiTest |
| TCP-T18 | 单项内部异常 | 该项internal_error/nullable reachable，其余继续；全部结束父failed，保留已测结果 | ProbeTaskApiTest |
| TCP-T19 | 按目标限流 | 初始100令牌；提交N扣N；同样请求数不同批量扣费不同；整批接受或拒绝 | TokenBucketTest |
| TCP-T20 | 补充/Retry-After | 注入nanoTime；容量上限、准确恢复、缺口向上取整、不sleep等令牌 | TokenBucketTest |
| TCP-T21 | 并发扣令牌 | 多线程屏障竞争剩余额度，不能超发/负数；只有成功准入请求写DB | AdmissionTest / TokenBucketTest |
| TCP-T22 | 429与提交故障 | 429含Retry-After且无新记录；参数错误不扣费；确认回滚退款，提交不明不盲目退款 | ProbeTaskApiTest |
| TCP-T23 | 积压上限 | 接受后未完成总量≤1000；超上限503且不扣费；完成后容量释放 | AdmissionTest / TokenBucketTest |
| TCP-T24 | 全局执行并发 | 多批并发用Latch+计数器观察最多10目标，后续目标仍在DB pending；不是每批10个 | RepositoryWorkerTest |
| TCP-T25 | JDBC事务与状态汇总 | 父子一起提交/回滚、唯一位置/FK/状态CHECK、两个末项目标并发完成不留running | RepositoryWorkerTest |
| TCP-T26 | 持久化与重启 | 文件H2保留已完成结果；恢复pending/running，已完成目标不重做；统计与恢复次数正确 | RepositoryWorkerTest / DeliveryAcceptanceIT |
| TCP-T27 | 启停及第二JVM | H2文件第二JVM拒绝；停止接收/领取、Socket回收、消费者先于DataSource关闭；不粗暴中断DB线程 | BootstrapTest / RepositoryWorkerTest |
| TCP-T28 | Flyway迁移 | 临时空文件库migrate、validate、重复启动无重复变更；两张业务表及必要索引；迁移失败不就绪 | BootstrapTest |
| TCP-T29 | 错误/日志/配置 | 400/404/405/429/503/500统一，ID可追踪创建到终态；非法配置启动失败；/health反映Worker就绪 | ApiFailureTest / ProbeTaskApiTest / DeliveryAcceptanceIT |
| TCP-T30 | 可复现启动与核心e2e | Maven verify、java -jar、Compose另验；启动本地/容器演示目标，提交/轮询/批量/限流，真实Socket执行 | DeliveryAcceptanceIT及实际命令 |

## 3. 计划命令与结果记录

可执行`./mvnw test`、`./mvnw verify`及Windows的`mvnw.cmd`。Surefire执行*Test（包括进程内集成与独立JVM故障夹具）；Failsafe执行打包后的DeliveryAcceptanceIT。独立真实网络命令为`./mvnw -Dtest=TcpProbeSmokeTest test`。文件/进程测试并非都属于Failsafe，按实际类命名和报告区分。

真实记录命令、JDK/Maven/H2版本、通过/失败/跳过数量和原因。IPv6缺失或Docker不可用标skip/未执行，不与真实通过混算。不对普通用户数据库执行clean或删除持久卷；全部数据清理只针对当前用例@TempDir或独立Compose测试项目。
