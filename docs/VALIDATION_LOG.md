# 验证记录

只记录实际执行。当前基线为TCP-Java-v1，最终验收见N5；前面各段按当时状态保留，2026-11-26的录音题记录不是当前TCP业务证据。

## 2026-11-26 / S0 需求分析

| 检查 | 方法 | 结果 |
| --- | --- | --- |
| 工作区 | `Get-ChildItem -Force`、`git status --short --branch`、`git rev-parse --show-toplevel` | 初始只有`.git`，master无提交，无用户文件覆盖 |
| 原始文件 | `Get-Item`、`Get-FileHash -Algorithm SHA256` | 文件存在，158,825字节；指纹见ENVIRONMENT |
| 原文提取 | PyMuPDF遍历全部页面，保存UTF-8临时文本 | 3页全文已读取 |
| 页面核对 | Poppler `pdftoppm -scale-to 1600 -png`，打开3张页面图 | 3页逐页核对，正文、接口、提交要求与排除项纳入需求 |
| 环境 | Python / Git / Docker / Compose版本、Python模块可用性、`docker info` | Python3.12.2；Docker引擎不可连接；依赖缺失如实记录 |
| 需求文档检查 | Python标准库检查ID、6个必做路由、文件、相对链接与代码块；`git diff --check` | 通过：34个原文条目、22个补充条目，7个文档/配置文件存在且链接与代码块完整；diff检查无输出 |
| 业务测试、迁移、服务与LLM | 尚无业务实现 | 未执行，不计为通过 |

Git提交在检查完成后执行。提交ID以实际 `git log` 为准，不提前填写预测值。

S0实际提交：`05df708 docs: analyze assignment requirements and environment`；提交前`git diff --cached --check`通过，暂存区仅7个文档/配置文件，`tmp/`被忽略；提交后工作树干净。只操作本地`codex/recording-service`分支。

## 2026-11-26 / S1 架构与验收设计

| 检查 | 方法 | 结果 |
| --- | --- | --- |
| 主栈依据 | 阅读PostgreSQL17、SQLAlchemy2.0、FastAPI、Pydantic、OpenAI SDK、Compose官方文档，链接就近放在DESIGN | 核实会话隔离、队列行锁、协调锁、SDK隐藏重试、严格校验、启动依赖；不代表项目依赖已安装验证 |
| 结构一致性 | Python标准库遍历8个Markdown文件，检查P/U/T编号、测试引用、相对链接、代码块、尾空格和替代字符 | 通过：34个原文需求、22个用户约束、43个测试规格；所有本地链接有效 |
| 学习资料 | 检查模块文档1～10节完整 | 通过；明确无业务源码，未捏造函数/行号 |
| 架构图 | 检查Mermaid图块数量并手工审阅 | 4个：架构、ER、状态、流程；尚未运行Mermaid渲染器，不宣称视觉渲染通过 |
| 设计审查 | 对照需求逐项检查事务边界、锁顺序、重试额度、迟到写回、文件故障和幂等重放 | 已记录设计决定与保证边界；仍需实现后的PostgreSQL/进程测试证明 |
| 范围 | 检查app目录和test_*.py均不存在 | 符合本轮仅分析设计的范围 |
| 差异 | `git diff --check`、暂存后`git diff --cached --check`及文件清单 | 均通过；暂存8个文档/配置变更，未混入业务代码、音频、密钥或PDF临时文件 |
| Git忽略规则 | `git check-ignore --no-index`探测6种本地/敏感/运行路径及.env.example例外 | 通过；6种路径被忽略，.env.example允许入库 |
| 业务测试/容器/迁移/真实LLM | 没有实现；Docker引擎不可用；尚无项目LLM配置 | 全部未执行；43条为规格，不是43个已通过测试 |

S1本地提交在最终暂存检查后执行，实际提交ID以Git日志为准。

## 2026-11-27 / N0 更换试题并改用Java

| 检查 | 方法 | 实际结果 |
| --- | --- | --- |
| 初始状态 | git status/log、文件列表 | 干净工作树；05df708/c2b0a62旧题文档历史，无业务实现 |
| 新PDF | Get-Item/Get-FileHash、PyMuPDF全文、Poppler渲染并查看 | 352,604字节、1页；Y-01～Y-14均由新页提取；渲染提示字体类型警告但页面中文可读，已视觉核对 |
| 语言纠正 | 用户最新指令 | 改为Java；尚未完成/提交的Python TCP草稿同步替换，不伪造中间完成阶段 |
| Java工具 | JAVA_HOME绝对路径java/javac -version | 两项退出0，17.0.13；PATH启动器检查被中止，未修改系统环境 |
| Maven | mvn.cmd -version，子进程限定8秒 | 退出0，3.9.11和JDK17；stderr的Access is denied如实保留为待核实 |
| Docker | docker info | 无法连接引擎；构建/启动未执行 |
| 技术依据 | 阅读JDK Socket/InetAddress/线程池、Boot3.5系统要求、H2及Flyway官方文档 | 在DESIGN就近链接；不视作Maven依赖兼容验证 |
| 文档一致性 | Python标准库核对9份Markdown的编号/链接/代码块、Java主线及源码不存在 | 通过：Y14/G12/TCP-T30编号连续且引用有效；10节学习内容；4个Mermaid图块；图未渲染，不宣称视觉渲染通过 |
| Git卫生 | git diff --check、git check-ignore --no-index | 通过；target/data/配置/日志/PDF临时文件被忽略；pom/Wrapper/.env.example允许入库 |
| 暂存检查 | git diff --cached --check及暂存文件清单 | 通过；11个文档/配置变更，无业务源码或运行文件；分支改名codex/tcp-probe-service，旧提交保留 |
| 业务验证 | 无pom/Java源码/测试 | 30条TCP规格均未执行；无编译/迁移/服务/真实TCP/容器通过记录 |

当前只做需求/设计纠正的本地提交，不修改或删除旧提交。提交ID以实际Git日志为准。

## 2026-11-27 / N1 初始化

- 固定Spring Boot3.5.16、Java17，Maven Wrapper3.3.4使用Maven3.9.11及官方HTTPS下载地址；不携带本机镜像配置。
- 初次`mvn -Dmaven.repo.local=.m2 -B -ntp test`：3项通过。加入真实HTTP与第二JVM锁验证后`mvnw.cmd -Dmaven.repo.local=.m2 -B -ntp verify`：5项通过、0失败/错误/跳过，Jar打包成功。
- 真实验证空库迁移、重复validate/migrate不重复建表、DB约束、跨字段配置校验、文件库重开保留数据、第二JVM被H2拒绝、实际HTTP /health返回200。
- Wrapper下载源修正后再次`mvnw.cmd -version`：3.9.11/JDK17.0.13/UTF-8，退出0。原settings.xml的Repository标签警告属于本机已有配置，未修改用户文件，构建仍通过。
- 当前还未实现业务API、TCP探测、限流或Worker，不能把本阶段健康检查计作完整服务验收。Docker引擎仍不可用。
- 学习资料：interview/01-bootstrap-and-persistence.md。下一步N2：真实Socket/DNS/超时/资源清理及确定性测试。

## 2026-11-27 / N2 TCP核心

- 实现HostValidator、JDK DNS/Socket提供器、整体预算与单地址预算、多地址去重/尝试、六类结果、Socket关闭和独立有界DNS线程池。
- 首轮`mvnw.cmd -Dmaven.repo.local=.m2 -B -ntp test`：30项通过（包含5项N1），0失败/错误/跳过。内部错误测试刻意触发RejectedExecutionException并写错误日志，不是构建失败。
- 补充迟到连接不得越过总预算后，`-Dtest=TcpProbeTest,TcpProbeSmokeTest test`：26项通过，0失败/错误/跳过。
- 3项独立真实Smoke全部通过：IPv4连接并读取到无业务载荷的EOF、本地拒绝端口、IPv6回环连接；不依赖公网或第三方探测组件。
- 决策：ConnectException归类connect_error，不依赖本地化文案；剩余不足1ms直接超时；DNS系统解析中断不保证立即终止，线程/排队上限明确保留。
- 学习资料：interview/02-tcp-probe.md。下一步N3：事务队列、HTTP批量、全局限流和状态汇总。

## 2026-11-27 / N3 HTTP、队列与限流

- 实现POST/GET、严格JSON/UUID/Bean Validation、统一错误和request_id、持久化批量任务、短事务领取/汇总、10消费者、全局按目标令牌桶、积压控制、健康状态及持久化故障退出边界。
- `mvnw.cmd -Dmaven.repo.local=.m2 -B -ntp test`：54项通过，0失败/错误/跳过。新增19项API用例、1项真实MVC限流流程、3项令牌桶用例，其余为前阶段回归。
- 关键证据：Latch阻塞网络时POST已202；100目标可提交、101拒绝；字符串/小数/bool端口等400；重复目标和位置保留；全部超时仍completed、内部错误failed；一次100目标扣完100令牌后429带Retry-After；20线程竞争仅10批可扣成功。
- 加固了生命周期失败路径：fatal只触发一次，isRunning依据执行器是否终止，避免停止标记让Spring跳过消费者关闭；此路径的专项故障测试在N4进行。
- 学习资料：interview/03-http-batch-and-limits.md。下一步N4：跨批次全局并发、容量竞争、重启恢复、数据库异常和关闭专项。

## 2026-11-27 / N4 并发、故障与恢复

- 新增真实文件H2的父子回滚/FK/唯一约束、并发末项汇总、跨批次10槽、重启续跑、正常关闭、强杀独立JVM恢复；补充准入容量竞争、确认回滚/未知提交计费、DNS饱和/取消、503/500错误与request_id验证。
- 首次测试编译失败：stop重载方法引用存在歧义，改为明确void lambda后9项专项通过。扩展全量测试时，Mockito重复配置异常桩造成1项测试错误，修正为doThrow；没有把该轮计为成功。
- 随后67项中强杀用例失败：任务已提交但新连接找不到记录。核对H2官方WRITE_DELAY文档（默认500ms）后，生产URL及文件故障夹具设WRITE_DELAY=0。没有用sleep等待刷盘来让测试“看起来通过”。
- 修复后`mvnw.cmd -Dmaven.repo.local=.m2 -B -ntp test`：67项通过，0失败/错误/跳过，包含独立JVM强杀恢复。实际网络仍由独立Smoke验证，恢复夹具的测量结果为明确的测试替身。
- 恢复日志在提交后记录task_id；工作线程MDC在finally清理；停止与数据源关闭边界已测试。关闭预算设40秒以覆盖网络/事务等待，不对DB线程shutdownNow。
- 已以隐藏方式启动本机Docker Desktop，docker info实际返回服务端29.8.2；未安装额外软件。下一步N5可执行容器构建验收。
- 学习资料：interview/04-concurrency-and-recovery.md。下一步N5：Jar真实HTTP端到端、Docker/Compose、调试文件与完整README/答辩总指南。

## 2026-11-27 / N5 最终交付验收

### 构建和自动化

- 新增独立Jar验收夹具初次编译失败：变量java遮蔽包名，改名javaExecutable后继续；未将失败轮计为通过。
- 最终Windows命令：`mvnw.cmd -Dmaven.repo.local=.m2 -B -ntp verify`，72项Surefire + 2项Failsafe（DeliveryAcceptanceIT）通过，总74项，0失败/错误/跳过。
- `docker compose config --quiet`通过；`docker compose build app`从源码构建，构建内在Linux执行同样verify：72+2共74项通过，0失败/错误/跳过。最终本地镜像tcp-probe-service:local，未推送镜像仓库。
- 独立Jar实际启动HTTP，完成真实Socket、单个/99目标批量、429+Retry-After、旧结果持久重开、running/pending检查点恢复后真实连接、非法配置非零退出及健康检查CLI。IPv4/IPv6/拒绝端口3项真实Smoke均通过。
- 精确运行依赖从Jar确认：Spring JDBC6.2.19、Flyway11.7.2、H22.3.232。所有业务运行Java17，不需要Python或外部API Key。

### 容器运行

- 先核对无同名已有项目，在独立tcp-probe-acceptance项目、18080端口启动app和tcp-demo（本次测试临时将恢复速率设0.001，便于稳定验证限流）。
- 真实HTTP混合批次结果为reachable/connect_error；98目标批量全部reachable，合计100目标耗完令牌，下一目标429并带Retry-After；非法端口400、缺失任务404，request_id与响应头一致。
- 重启app后用原task_id读取，两批100条完成结果均保留；容器健康检查为healthy。日志确认worker_stopped先于Hikari Shutdown initiated。
- 实际执行`scripts/smoke.ps1 -BaseUrl http://localhost:18080 -TargetHost tcp-demo -TargetPort 9001`成功，得到completed/reachable。
- 核对测试卷标签归属后，只删除本次的tcp-probe-acceptance容器/合成测试卷。默认tcp-probe项目用正常10目标/秒配置启动在8080，命名卷保留供用户使用。

### 文件与边界

- 交付README、Dockerfile/Compose、.env.example、Maven Wrapper/pom、Flyway、api/probes.http、PowerShell Smoke、模块00～05十项学习资料、INTERVIEW_GUIDE和需求-测试追踪。
- 无前端、注册/鉴权、第三方探测SDK或公网部署；不声称分布式限流、恰好一次执行或未测量的性能指标。单JVM、DNS取消、重启满桶与历史清理边界已写README。
- 远程Git推送/公开建仓未授权、未执行；仓库链接是外部待授权项，不能标为已提交。
- 最终文档检查通过：相对链接、Y14/G12/TCP-T30编号、6份模块各10节、交付文件及Surefire/Failsafe XML统计一致；git diff --check通过。Mermaid交付为可渲染源码，未另行宣称导出图片视觉验收。
- 交付复核将probes.http默认目标对齐推荐Compose环境的tcp-demo，本地Jar如何改为localhost已注明；仅调试示例/文档变更，业务代码与已验证镜像不变，未无意义重复运行测试。

## 2026-11-30 / 作业打包前复核

- 初始工作树干净，当前实现为Java TCP探测服务；没有混入录音/LLM业务。此次不改变业务源码。
- 首次尝试`mvnw.cmd -o -Dmaven.repo.local=.m2 -B -ntp clean verify`，因本机未缓存maven-clean-plugin 3.4.1而在清理阶段失败；未运行该轮业务测试，没有将其计为成功。
- 随后执行`mvnw.cmd -o -Dmaven.repo.local=.m2 -B -ntp verify`：BUILD SUCCESS，72项Surefire与2项Failsafe全部通过，总74项、0失败、0错误、0跳过。原有用户Maven settings.xml标签警告仍存在，本次未修改用户配置。
- 新增交付说明与README入口，Docker忽略交付附件；压缩包将包含受版本管理的源码、此次JAR及可恢复的真实Git历史，不附带本机缓存、数据库、日志或配置密钥。
- 包内另提供verification/TEST_RESULTS.md记录产物和解压运行检查；最终压缩文件不进入源码Git历史，避免提交二进制产物。

## 2026-11-30 / 远程仓库交付

- 用户授权创建或推送远程仓库。最初本机缓存凭据被GitHub返回401拒绝；本机Git代理的socks5入口与GCM不兼容，登录命令临时改用已有HTTP代理入口，未修改全局代理配置。
- 用户在GitHub官方设备登录页完成授权；后续API确认当前账号为hardyrogue，目标仓库不存在。没有记录密码或令牌。
- 已创建私有仓库https://github.com/hardyrogue/yueyou-tcp-probe-service，设置本地origin并执行普通push -u，未强推或重写历史。
- 首次远程默认分支codex/tcp-probe-service，GitHub API返回HEAD为4f6db30271b5bee42ea4147f0590406ff5717705，与本地一致。
- 同步README、DELIVERY及开发计划中的远程交付状态；本阶段业务源码未修改，未重复运行业务测试。本日74项成功结果仍来自前文实际verify运行。

## 2026-11-30 / 仓库改为公开

- 用户明确要求“改为公开”。API核对仓库归属hardyrogue及管理员权限后，PATCH更新private=false，返回200；未新建仓库或改写提交历史。
- 不携带GitHub凭据访问仓库API和网页，均返回200，visibility=public。禁用Git凭据及交互提示后，git ls-remote成功返回c815ec29033992e676c185acfa79aefc7103c2a7，与当时本地HEAD一致。
- README、交付说明及计划同步公开状态；原私有交付记录按时间保留。较早压缩包不覆盖，以仓库最新文档为准。
- 本轮只修改交付文档，运行差异检查及远程访问验证，没有重复运行业务测试或容器构建。
