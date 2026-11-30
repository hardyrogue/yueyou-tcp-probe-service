# TCP探测服务：开发计划

TCP-Java-v1，2026-11-27。N1～N5已完成本地实现、Windows/Linux测试和容器验收；阶段提交见Git。2026-11-30已按用户授权创建、推送GitHub仓库并改为公开，链接见README；旧S0/S1仅为历史。

## 1. 分阶段交付

| 阶段 | 工作与产出 | 独立验收 | 计划提交主题 | 状态 |
| --- | --- | --- | --- | --- |
| N0 重新分析与设计 | 新PDF全文/页面核对，需求差异、Java架构/接口/表/状态、测试规格、设计学习资料 | 全14项原文与12项通用约束入表；30条测试规格；无旧业务混入当前计划 | `docs: rebase assignment on Java TCP probe service` | 已完成文档检查，提交见Git日志 |
| N1 项目初始化 | JDK17/Maven/Wrapper、pom固定版本、Spring Boot配置/健康检查、H2/Flyway、生命周期骨架 | Maven编译/测试入口、空库migrate/重复validate、启动/关闭；第二JVM明确拒绝 | `chore: bootstrap Java TCP probe service and persistence` | 通过，5项测试、verify打包成功 |
| N2 真实TCP核心 | Bean Validation、自定义host校验、InetAddress地址候选、Socket.connect、DNS/连接预算、错误分类和资源关闭 | TCP-T05～TCP-T07、TCP-T10～TCP-T16；真实本地回环连接与拒绝 | `feat: implement bounded TCP connection probes` | 核心已实现，26项核心/Smoke测试通过；HTTP字段验证在N3继续 |
| N3 HTTP与后台批量 | POST/GET、H2任务/逐项结果、固定消费者、进度/汇总、线程安全令牌桶和积压控制 | TCP-T01～TCP-T09、TCP-T17～TCP-T25；限流/并发不是仅纸面设计 | `feat: accept batch probe tasks with rate limits` | 已实现；54项全量测试通过，执行并发/恢复专项继续N4 |
| N4 稳定性与综合验证 | 重启续跑、SmartLifecycle关闭、日志、JDBC事务/并发、JUnit5回归 | TCP-T16、TCP-T25～TCP-T29与全部核心回归；无任务永远running | `test: verify probe lifecycle limits and recovery` | 67项全量测试通过；强杀恢复发现并修复延迟刷盘问题 |
| N5 文档与交付 | README实际运行步骤、Dockerfile/Compose、离线演示目标、.http、模块资料与INTERVIEW_GUIDE | TCP-T30；干净环境迁移/启动/接口/真实TCP/批量/限流；逐项交付核查 | `feat: package reproducible TCP probe delivery` | Windows/Linux各74项通过，Compose运行/重启/Smoke通过 |

每阶段可按真实完成的模块拆提交；基础测试和学习文档随模块编写，不等N4/N5才补。源码不存在时不能在答辩资料中编函数或行号。

## 2. 每阶段执行约定

1. 对照Y/G需求与TCP-T验收编号，完成能运行的增量。
2. 检查异常、事务、网络资源、并发与配置；运行本阶段相关确定性测试。
3. 在VALIDATION_LOG记录真实命令、版本和结果；失败、跳过、未执行分开。
4. 更新当前计划、需求映射、已知问题，以及模块十项学习资料。
5. 检查差异和敏感/运行文件，做Conventional Commit本地提交。
6. 汇报实现内容、关键文件、决策原因、验证结果、问题和下一阶段。

不重写旧提交，不补造历史；未经用户明确授权不推远程或创建公开仓库。本次用户已授权创建、推送远程仓库，随后明确要求改为公开，现已执行。测试不依赖公网网站、真实DNS服务是否稳定或不受控超时IP。

## 3. 三天安排建议

新题仅写3天内，没有工时预估。实际收题/起算时间未知，下面是实施顺序建议，不能作为已消耗时间或承诺日期：

- 第一天：N1骨架/迁移/单实例边界，N2真实TCP与基础单元测试。
- 第二天：N3 HTTP后台批量、结果、限流与并发，完成核心验收。
- 第三天：N4异常与重启回归，N5可复现启动、文档和答辩整理。

延期风险优先通过减少额外功能控制：不做前端/用户系统、端口范围自动展开、定时扫描、协议健康检查、分布式Worker、Redis、自动指数重试或复杂监控。Docker暂不可用时先完成本地H2流程，不能因此伪报容器验证。

## 4. N0实际记录

本节只记录N0当时事实，下面的依赖/Docker/未开发问题已在N1～N5解决；当前成果见验收日志及交付清单。

- 内容：完整核对1页新PDF；明确新题替换旧题；重建需求/测试编号和当前入口文档；原历史保留。
- 决策：Java17 + Spring Boot；JDK Socket自行探测；Spring JDBC + H2 + Flyway；两个核心API、全局令牌桶按目标扣费、默认10个后台消费者、单JVM两张业务表。
- 文件：README、REQUIREMENTS、DESIGN、TEST_PLAN、本计划、REQUIREMENTS_CHANGE、设计学习文档；ENVIRONMENT和VALIDATION_LOG追加新记录。
- 验证：PDF文字/页面已核对；9份Markdown的编号/链接/代码块、十项学习内容、四张Mermaid图块及Java忽略规则检查通过；图尚未渲染；没有运行业务测试或TCP请求。
- 当前问题：JDK17.0.13和Maven3.9.11已确认；Spring等项目依赖尚未解析；Docker引擎不可连接；30条用例均待实现。H2不依赖Docker；不再需要LLM配置。
- 下一步：N1创建Maven/Wrapper、配置、H2/Flyway与Spring生命周期；不是旧项目的S2。

## 5. 最终交付清单

- [x] 完整可执行Java源码，JDK实现TCP探测，无第三方探测组件。
- [x] 单目标/批量提交、后台结果查询、逐项错误、进度、限流、并发/积压控制。
- [x] pom.xml固定依赖/插件版本，Maven Wrapper，.env.example，Flyway SQL和配置说明。
- [x] README：本地/容器启动、验证步骤、API、架构与流程、表结构、取舍、重启和限制、已知问题。
- [x] Dockerfile、docker-compose.yml及离线演示TCP目标；无外部Key或数据库依赖。
- [x] api/probes.http可直接完成单目标/批量/轮询/错误及限流调试。
- [x] JUnit5确定性单元/HTTP/并发/JDBC/重启测试及真实结果。
- [x] 真实本地TCP Smoke、空库迁移、实际服务启动和核心e2e；Docker已实际验收。
- [x] 每模块十项学习资料、最终docs/INTERVIEW_GUIDE.md，所有源码引用真实有效。
- [x] 无.env、数据库/WAL文件、运行日志、虚拟环境或凭据入库；完整真实Git历史。
- [x] 用户授权后已创建并推送Git仓库，提供链接及README克隆/启动方法；现已按要求公开，无需单独授权访问。

## 6. 2026-11-30 交付整理

- 新增docs/DELIVERY.md，说明压缩包结构、预构建JAR运行、源码/容器验证、Git bundle恢复及远程仓库链接的提交边界。
- 本轮重新执行离线Maven verify：72项Surefire和2项Failsafe，共74项，0失败、0错误、0跳过；业务源码未改动。
- Docker构建上下文额外排除dist/runtime/history/verification，避免交付附件参与源码镜像构建。
- 交付产物放在已忽略的dist/中；使用受版本管理的文件生成源码快照，额外附JAR、Git bundle、真实测试摘要和SHA-256清单。打包后的实际校验结果随包记录在verification/TEST_RESULTS.md。
- 该次打包时仍未创建远程仓库或推送；此后用户已授权并完成远程交付，见第7节。

## 7. 2026-11-30 远程仓库交付

- 用户明确要求创建或推送远程仓库，并完成GitHub官方设备授权；凭据由本机Git Credential Manager管理，不写入代码、压缩包或日志。
- 创建私有仓库：https://github.com/hardyrogue/yueyou-tcp-probe-service；默认分支codex/tcp-probe-service，保留所有真实历史，不做强制推送。
- 首次推送4f6db30成功，GitHub API返回对应完整SHA，与本地HEAD一致；随后同步README、交付说明和当前计划。
- 本阶段仅修改交付文档，业务代码未变，不重复声称执行了业务测试；74项测试通过记录见本日打包前复核。
- 创建阶段采用私有可见性，未邀请外部人员；后续按用户要求公开，见第8节。

## 8. 2026-11-30 公开仓库

- 用户明确要求“改为公开”，已将原仓库可见性更新为public；地址、默认分支和历史保持一致。
- 匿名GitHub API及仓库网页均返回200；禁用Git凭据后可读取远程分支，SHA与本地一致。
- 同步README与交付说明，旧压缩包中的私有说明属于历史状态；当前信息以公开仓库为准。
- 仅修改交付文档，未改动业务源码，不重复运行与此变更无关的业务测试。
