# 简易 TCP 连接探测服务

北京悦游招聘作业的Java实现：HTTP接受单目标或批量探测，后台建立真实TCP连接，持久化逐项结果，提供查询及简单限流。使用JDK Socket实现，未使用第三方探测组件。

技术：Java17、Spring Boot3.5.16、Maven3.9.11（Wrapper）、Spring JDBC、H2文件数据库、Flyway、JUnit5。模块化单体，默认一个JVM；不需要外部数据库、Redis或API Key。

Git仓库：[hardyrogue/yueyou-tcp-probe-service](https://github.com/hardyrogue/yueyou-tcp-probe-service)，默认分支为`codex/tcp-probe-service`。仓库为私有，需要访问权限才能查看或克隆；向招聘方提交链接时需给阅卷者授权访问。

```bash
git clone https://github.com/hardyrogue/yueyou-tcp-probe-service.git
cd yueyou-tcp-probe-service
```

收到作业压缩包后，可先阅读 [交付说明](docs/DELIVERY.md)：包内另附可执行JAR、可恢复的Git历史和本次验证记录。下面的源码与Docker启动方式同样适用。

## 快速启动：Docker

需要可用的Docker引擎及Compose。首次构建需下载镜像和Maven依赖；构建会执行完整测试。

```bash
docker compose --profile demo up --build -d
```

服务地址：`http://localhost:8080`。`GET /health`应为200，database与worker均为up。demo profile同时启动`tcp-demo:9001`作为容器内可连接的测试目标，默认不映射到宿主机。

```bash
curl http://localhost:8080/health
curl -X POST http://localhost:8080/v1/probe-tasks -H "Content-Type: application/json" -d '{"targets":[{"host":"tcp-demo","port":9001},{"host":"tcp-demo","port":1}],"timeout_ms":3000}'
```

POST返回202及task_id。将返回ID填入：

```text
GET http://localhost:8080/v1/probe-tasks/<task_id>
```

PowerShell可直接运行真实HTTP验证脚本：

```powershell
.\scripts\smoke.ps1 -BaseUrl http://localhost:8080 -TargetHost tcp-demo -TargetPort 9001
```

查看日志和停止（停止保留数据卷）：

```bash
docker compose logs -f app
docker compose down
```

可选：复制`.env.example`为`.env`调整端口/限流等；没有.env也能按默认值启动。Compose在容器内固定8080，SERVER_PORT改变宿主机映射端口。容器内localhost指容器本身，不能用它代指宿主机演示服务；demo场景使用tcp-demo。

## 本地启动：JDK17

Windows PowerShell：

```powershell
.\mvnw.cmd verify
& "$env:JAVA_HOME\bin\java.exe" -jar target/tcp-probe-service.jar
```

如果JAVA_HOME未配置，先将它设为自己JDK17的安装目录。本机开发验证使用`C:\Program Files\Java\jdk-17`；不要依赖可能指错版本的Oracle javapath启动器。

Linux/macOS：

```bash
./mvnw verify
java -jar target/tcp-probe-service.jar
```

另一个终端启动本地探测目标：

```bash
java -jar target/tcp-probe-service.jar --demo-tcp 9001
```

此时请求host用`127.0.0.1`或localhost。Windows也可用上面的JAVA_HOME绝对路径启动demo。Spring Boot不会自动加载.env；本地以环境变量或启动参数配置，例如`--server.port=18080`。H2默认位于`./data/probe.mv.db`，Flyway随启动自动迁移；重新启动保留任务及结果。

## API

可直接使用 [api/probes.http](api/probes.http)，默认目标为Compose的tcp-demo；本地Jar演示改targetHost为localhost。IntelliJ HTTP Client会自动保存taskId，其他客户端可手动填入POST返回的ID。

| 接口 | 行为 |
| --- | --- |
| `POST /v1/probe-tasks` | 接受任务，持久化后202；单目标就是一个元素的targets数组 |
| `GET /v1/probe-tasks/{task_id}` | 200返回状态、进度、时间和按输入顺序排列的逐项结果 |
| `GET /health` | 数据库和消费者就绪200，停止/不可用503；不对公网做探测 |

提交示例：

```json
{"targets":[{"host":"127.0.0.1","port":9001},{"host":"localhost","port":9002}],"timeout_ms":3000}
```

targets为1～100项，端口为整数1～65535，host支持标准IPv4、IPv6字面量、ASCII域名。URL、附带端口、空白和IPv6方括号不接受；国际化域名请传punycode。重复目标保留且分别计费。timeout_ms默认3000，范围100～10000，覆盖每个目标开始执行后的DNS等待和连接总预算，不包含排队时间。

创建响应中的pending是创建快照。任务状态为pending/running/completed/failed；GET可能已看到更晚状态。全部测量完成即completed，即使全部不通；只有内部执行错误使父任务failed。每项outcome为：

| outcome | 含义 |
| --- | --- |
| reachable | 成功建立TCP连接；不发送应用载荷，不代表HTTP/TLS/业务健康 |
| connect_error | 连接建立失败，包括拒绝等；不依赖操作系统异常英文文案 |
| timeout | 总预算或候选连接超时，error.code区分DNS与连接阶段 |
| dns_error | 主机解析失败或无地址 |
| network_error | 无路由等其他网络IO错误 |
| internal_error | 服务自身无法完成测量；reachable为null，不能伪称目标不通 |

duration_ms为DNS和所有候选尝试的总耗时；connect_ms仅在成功时给出最后一次连接耗时。结果在任务完成前可部分查询。

错误统一为：

```json
{"error":{"code":"RATE_LIMITED","message":"Probe rate limit exceeded","details":{}},"request_id":"UUID"}
```

参数/JSON/UUID错误400，不存在404，方法405，Content-Type415，速率429（含Retry-After），积压/停止/数据库不可用503，未预期服务错误500。无效批次整批拒绝，不部分入库。网络不通是查询结果，不是POST的HTTP500。

## 架构与执行

```mermaid
flowchart LR
    C[HTTP客户端] --> API[Spring MVC / 参数校验]
    API --> A[全局令牌桶 + 积压准入锁]
    A --> DB[(H2任务及目标表)]
    W[固定10个后台消费者] --> DB
    W --> DNS[有界DNS池]
    W --> TCP[JDK Socket.connect]
    TCP --> T[指定目标]
```

提交事务创建父任务和全部目标；消费者短事务领取一项，释放事务后解析/连接，再用短事务保存结果和汇总。领取及完成统一先锁父行，避免最后两项同时完成导致父状态遗漏。Socket每个候选都用try-with-resources关闭。

按目标计费的令牌桶容量100、每秒恢复10；一个100目标请求耗费100。10个消费者限制全服务在途测量，和速率限制是不同维度。默认未完成目标最多1000，超过503；任务排在数据库，不堆进无界线程池。

H2文件以WRITE_DELAY=0提交刷新。启动后恢复未完成目标、保留已完成结果；测试已覆盖独立JVM强杀恢复。恢复可能重复一次尚未写回的测量，不承诺恰好一次。只支持单JVM文件模式，不启用AUTO_SERVER。关闭先停准入/消费者，再关数据库；持久化故障触发非零退出，由下次启动恢复。

## 数据与配置

两张业务表：probe_task保存任务状态/时间/超时/恢复次数，probe_target保存输入位置、目标和逐项结果；task_id外键级联，(task_id,position)唯一，CHECK保护合法状态和结果字段。另有Flyway迁移历史表。完整表结构见 [设计](docs/DESIGN.md) 和 [V1 SQL](src/main/resources/db/migration/V1__create_probe_tables.sql)。

| 环境变量 | 默认 | 用途 |
| --- | --- | --- |
| SERVER_PORT | 8080 | 本地HTTP端口 / Compose宿主机映射 |
| DB_FILE | ./data/probe | 本地H2文件前缀；Compose固定/data/probe |
| MAX_BATCH_SIZE | 100 | 每批上限，不得超过100 |
| PROBE_CONCURRENCY | 10 | 全局消费者数 |
| DEFAULT_TIMEOUT_MS / MAX_TIMEOUT_MS | 3000 / 10000 | 单目标预算及最大允许值 |
| PER_ADDRESS_TIMEOUT_MS | 1000 | 单个地址候选连接上限 |
| RATE_CAPACITY / RATE_REFILL_PER_SECOND | 100 / 10 | 全局目标数令牌桶 |
| MAX_OUTSTANDING_TARGETS | 1000 | pending+running目标上限 |
| DNS_THREADS / DNS_QUEUE_CAPACITY | 2 / 20 | 系统解析资源上限 |
| SHUTDOWN_GRACE_SECONDS | 15 | 在途测量关闭等待 |

配置有单字段和跨字段校验，例如桶容量不能小于最大批量。日志用request_id/task_id/target_id串联创建、领取、结果、恢复和结束；不输出完整请求体。完整代码/测试/设计追踪见 [需求](docs/REQUIREMENTS.md)、[测试矩阵](docs/TEST_PLAN.md)。

## 测试与答辩

```bash
./mvnw test
./mvnw verify
./mvnw -Dtest=TcpProbeSmokeTest test
```

Windows用`mvnw.cmd`。test运行单元和进程内集成/故障测试；verify在打包后追加独立Jar HTTP/TCP端到端、限流、重启与配置失败测试。Smoke真实连接回环服务器，测试不依赖公网目标。IPv6不可用会明确skip；失败、跳过与未执行不混算。最终实际结果及迭代中发现的问题见 [VALIDATION_LOG](docs/VALIDATION_LOG.md)。

[答辩总指南](docs/INTERVIEW_GUIDE.md)包含真实调用链、关键源码和追问；[模块资料](docs/interview/00-requirements-and-design.md)及各阶段文档分别覆盖十项学习内容。项目保留真实分阶段提交；旧录音题分析已撤换，原因见 [需求变更](docs/REQUIREMENTS_CHANGE.md)，不属于本项目实现成果。

## 已知限制与未完成项

- 单JVM、本地文件库；限流为本进程全局，重启恢复满桶，不承诺分布式配额。
- OS的DNS解析可能不立即响应中断；有界池限制线程与排队，资源饱和会明确报告内部错误。
- 测量是本机在该时刻的连接结果，不能推出目标宕机或业务健康；未做协议检测和历史数据自动清理。
- 没有注册/鉴权、前端、定时任务、自动重试、扫描端口范围或公开部署。
