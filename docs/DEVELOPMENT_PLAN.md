# 开发计划与阶段记录

当前状态：S0 需求分析与S1 架构设计完成，S2 尚未开始。2026-11-26。本轮到 S1 结束，不提前编写业务代码。

## 1. 阶段与独立验收门槛

| 阶段 | 范围与产出 | 通过条件 | 计划本地提交主题 | 状态 |
| --- | --- | --- | --- | --- |
| S0 需求分析 | 完整 PDF、需求矩阵、环境检查、仓库卫生、初始 README | 3 页核对；原文与补充约束分开；所有加分与排除项入表；确认无用户文件覆盖 | `docs: analyze assignment requirements and environment` | 已完成，提交05df708 |
| S1 架构设计 | DESIGN、TEST_PLAN、阶段计划、设计学习材料 | API / 表 / 状态机 / 事务 / 重试 / 恢复 / 删除 / 幂等自洽；每个必测场景有验收编号 | `docs: design recording service and staged acceptance` | 已完成，提交见Git日志 |
| S2 项目初始化 | pyproject、锁定依赖、应用骨架、环境配置、P0表与Alembic基础迁移、Compose基础设施 | Python 3.12安装成功；应用健康检查；P0空库迁移可重复执行；不以启动时create_all替代迁移 | `chore: bootstrap application database and tooling` | 未开始 |
| S3a P0 上传与查询 | recordings / tasks 表、存储、上传、列表与详情、统一错误、基础接口测试 | T01～T07、T16、T21～T25、T37、T39 中本模块场景通过；含文件一致性异常 | `feat: add recording upload query and deletion` | 未开始 |
| S3b P0 异步处理 | 单消费者持久化队列、Mock ASR、真实 LLM Provider、结构校验、状态日志 | T08～T15、T38；Provider Mock 测试确定；默认运行真实 LLM；自动重试暂关闭 | `feat: process transcription and structured summaries` | 未开始 |
| S3c P0 重试及验收 | 失败手动重试、并发重复请求、完整 P0 回归、README 基础运行 | T17～T20；全部 P0 集成测试通过；记录尚未完成的加分项及恢复局限 | `feat: add safe manual retries and verify core workflow` | 未开始 |
| S4 并发与自动化 | 默认3消费者、单活协调、并发探针、整理确定性测试套件 | T42、T43及全部P0回归；第4任务排队；第二 Worker 不执行任务 | `feat: bound worker concurrency with deterministic tests` | 未开始 |
| S5a 自动重试 | 阶段调用记录、每阶段额外3次、持久化指数退避、错误分类 | T28～T31；SDK重试为0；无第5次调用；等待不占处理槽 | `feat: persist bounded stage retries with backoff` | 未开始 |
| S5b 重启恢复 | 租约、心跳、执行硬超时、阶段检查点、旧令牌隔离、关闭恢复 | T32～T36；真实子进程重启测试；处理中删除不能回写 | `feat: recover interrupted tasks with fenced leases` | 未开始 |
| S5c 上传幂等 | Idempotency-Key、文件指纹、唯一约束、冲突补偿 | T26、T27；并发同键一个录音一个初始任务；同键不同内容409 | `feat: make uploads idempotent with database constraints` | 未开始 |
| S6 综合测试与交付 | Compose一键启动、迁移/e2e、真实LLM Smoke、`.http`、README、答辩总指南、已知问题 | 全测试与交付清单有实际结果；外部条件缺失写明，不伪报通过 | `docs: finalize delivery and verified interview guide` | 未开始 |

阶段可进一步拆成实际可审查的提交，但不能为凑历史制造空提交、回填日期或把尚未完成的工作记为完成。每个模块的基础测试随功能提交；S4 是扩展并发测试与整体组织，不把必要测试拖到最后。

S2先建立P0使用的录音、任务、阶段执行记录、文件补偿结构及必要约束；S5新增自动调度、租约恢复或幂等字段/索引时用增量迁移。DESIGN展示的是最终目标模型，不能据此把加分功能提前标记为实现完成。

## 2. 每阶段固定流程

1. 核对需求编号与当前实现范围，不覆盖用户文件。
2. 完成可验收增量，并在 `docs/interview/` 补充该模块十项学习内容。
3. 检查差异、依赖、异常路径与敏感文件；运行本阶段必要测试。
4. 在 `docs/VALIDATION_LOG.md` 写真实命令、结果、失败 / 跳过 / 未执行原因。
5. 更新本计划、需求追踪和已知问题，使用 Conventional Commits 做本地提交。
6. 向用户汇报：内容、关键文件、决策及原因、验证结果、当前问题、下一阶段。

不推送远程，不创建公开仓库。提交身份沿用仓库现有配置，不伪造作者、时间或过去的工作。

## 3. 时间安排与优先级

PDF 的 12～16 小时可用作 P0 和基本交付的规划基线：需求设计约2小时、骨架与迁移约2小时、P0约5～7小时、回归与基本交付约3～5小时。这是规划区间，**不是实际耗时记录**。

用户要求的多项恢复保护、完整异常测试和逐模块答辩资料需要额外预算。先完成 P0 门槛，再按并发、自动化、自动重试、恢复、幂等顺序推进；SSE / 公网部署不占用当前交付预算。若接近实际截止日期，以真实完成状态交付并列明未完成项，不跳过 P0 或虚报测试。

## 4. S0 实际记录

- 实现内容：全文及3页图片核对；P-01～P-34原文条目、U-01～U-22补充约束；初始工具和Git检查；需求-计划代码-验收编号矩阵。
- 文件：`docs/REQUIREMENTS.md`、`docs/ENVIRONMENT.md`、本计划、README、`.gitignore`、`.gitattributes`。
- 决策：推荐主栈保留；本轮只做准备文档；未确认的收题日期不自行计算截止时间；外部原PDF保持只读。
- 验证：原文全量阅读和逐页图片检查完成。文档一致性及Git检查的具体结果见 VALIDATION_LOG；没有业务代码，未运行业务测试。
- 问题：Docker引擎未运行，缺少项目依赖与项目级LLM配置；具体包兼容性尚未验证。
- 下一步：S1完成数据模型、API、状态机、并发恢复与验收方案。

## 5. S1 实际记录

- 实现内容：最终目标架构、四张表、六个API契约、五态及扩展转换、上传/删除文件一致性、手动/自动重试、领取锁序、单活协调、恢复令牌与外部调用保证边界；43个待实现测试规格；设计模块十项学习资料。
- 文件：`docs/DESIGN.md`、`docs/TEST_PLAN.md`、`docs/interview/00-requirements-and-design.md`；同步需求、README、阶段计划与验证记录，修正Git文本行尾规则。
- 决策：50MB解释为50MiB；按失败阶段额外3次重试；手动新任务保持父子关系；文件清理未确认不返回204；幂等响应重放首任务创建快照；外部LLM不承诺恰好调用一次。
- 验证：文档编号、43个规格引用、相对链接、代码块、十项学习内容、四张Mermaid图块和无业务代码检查通过；已手工审阅事务、锁序与状态边界。图为Mermaid源码，当前未渲染验证；没有业务测试/迁移/模型调用通过记录。
- 问题：Docker引擎未运行；Python业务依赖尚未安装和锁定；真实LLM配置尚未提供；推荐主栈尚未发现必须调整的证据，但依赖兼容仍需S2实测。
- 下一步：S2创建独立虚拟环境、解析锁定依赖、配置与健康检查、数据库模型和迁移、Compose基础设施及对应学习资料。真实LLM测试前再由用户在本地配置Key/Base URL/模型。

## 6. 最终交付核对（均未完成）

- [ ] 完整后端源码、独立真实LLM模块、无核心TODO。
- [ ] Python 3.12依赖文件与可复现版本锁，`.env.example`无真实Key。
- [ ] Dockerfile、`docker-compose.yml`、迁移独立步骤、数据库与存储持久卷。
- [ ] README：一键启动、详细本地步骤、架构与流程图、表结构、技术取舍、重启语义、错误与重试、已知问题。
- [ ] `api/recordings.http`覆盖6个必做接口及完整调用顺序。
- [ ] 单元 / PostgreSQL集成 / 并发 / 重启 / 删除 / 幂等测试。
- [ ] 独立真实LLM Smoke Test及真实执行或明确跳过记录。
- [ ] 空数据库迁移、重复upgrade、服务启动、健康检查、API与端到端实测。
- [ ] 每模块十项答辩资料和 `docs/INTERVIEW_GUIDE.md`，源码位置均核对。
- [ ] 无密钥、环境文件、音频、运行日志、虚拟环境混入Git；本地完整真实commit历史。
- [ ] GitHub / Gitee仓库链接：只有用户明确授权远程操作后才完成该外部提交步骤。
