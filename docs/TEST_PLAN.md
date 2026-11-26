# 测试与验收方案

状态：待实现。以下T01～T43是测试规格，**当前没有业务测试文件，全部未执行**。设计阶段仅检查文档一致性，不把它当作接口验收。

## 1. 分层与确定性

- 单元：Mock ASR、LLM解析/错误分类、状态转换、计数和退避计算。替换随机源、等待函数、Provider与时钟，不连接真实模型、不等待真实5～15秒。
- 接口/集成：真实PostgreSQL、Alembic建表、隔离测试数据库、HTTPX ASGITransport、临时存储目录；显式运行lifespan，不假设HTTPX自动触发生命周期。
- 并发/恢复：独立数据库连接、屏障与asyncio.Event精确控制交错；Worker进程级重启另设集成测试。不能只共享同一个会话并发调用来“模拟”数据库竞争。
- 真实Smoke：显式opt-in，默认不执行网络调用；无配置skip并记录原因。通过Mock测试只证明逻辑，不证明厂商配置可用。
- P0失败测试使用MAX_AUTO_RETRIES=0，便于验证第一次错误；加分重试测试启用3。生产Mock ASR保留20%随机行为，测试注入确定性的成功/失败序列。
- PostgreSQL事务、部分唯一索引、SKIP LOCKED、advisory lock必须在PostgreSQL上测试；不使用SQLite作为其通过证据。

## 2. 用例矩阵

以下文件名为拟定测试位置，未创建；实现后补充真实用例函数位置。

| ID | 场景 | 关键断言 | 拟定文件 / 层 |
| --- | --- | --- | --- |
| T01 | 正常上传四种后缀、大小写后缀 | 202、pending、合法ID；一个录音一个首任务；文件完整；路径非原名 | `integration/test_upload.py` |
| T02 | 缺file、字段名错误、空filename、空文件、损坏multipart、多文件 | 统一400；无录音/任务/临时残留 | `integration/test_upload.py` |
| T03 | 非法后缀、双后缀、路径穿越文件名 | 非法最终后缀400；合法后缀也只能写UUID存储路径 | `integration/test_upload.py` |
| T04 | 精确大小边界 | 52,428,800可接受，多1字节413；无残留 | `integration/test_upload_limits.py` |
| T05 | 缺失/虚假的Content-Length、分块超限、总请求体超限 | 实际字节计数与接收层都有效，不以header绕过限制 | `integration/test_upload_limits.py` |
| T06 | 慢上传超时、连接中断、写盘失败 | 确定性触发超时/异常；安全400/413/503；临时文件清理 | `integration/test_upload_failures.py` |
| T07 | 上传后立即返回 | ASR被Event阻塞直到测试主动释放，上传响应已返回；无须脆弱的毫秒性能断言 | `integration/test_pipeline.py` |
| T08 | 正常状态转换、处理中阶段 | 屏障逐段验证pending→transcribing→summarizing→done；结果持久化 | `integration/test_pipeline.py` |
| T09 | 成功结果与详情 | transcript正确；真实Provider接口的测试替身返回三字段；summary严格结构 | `integration/test_queries.py` |
| T10 | Mock ASR延时/随机失败机制 | 注入边界随机值和fake sleep；延时在5～15；0.2阈值；不等待真实时间 | `unit/test_asr.py` |
| T11 | ASR失败 | P0首错failed、failed_stage=transcribing、LLM未调用、原因有记录 | `integration/test_pipeline_errors.py` |
| T12 | LLM超时 | 注入SDK超时及外层总超时；failed_stage=summarizing；无假摘要 | `unit/test_llm.py`、集成错误用例 |
| T13 | LLM非法JSON/空响应/非JSON正文 | 错误码区分；不强行截取文本拼结果 | `unit/test_llm.py` |
| T14 | 错字段类型/缺字段/null/额外字段 | summary数字、key_points字符串、todos元素数字都拒绝；空数组允许 | `unit/test_llm.py` |
| T15 | 网络、429、5xx、401、错误模型、拒绝/截断 | 分类可重试/永久错误；脱敏错误；P0不自动重试 | `unit/test_llm.py`、集成错误用例 |
| T16 | 无资源、非法UUID、未知路由和方法 | 合法不存在404、非法400、方法405；统一结构 | `integration/test_errors.py` |
| T17 | failed手动重试 | 新pending ID、retry_of正确、sequence+1、计数重置；旧任务不改 | `integration/test_manual_retry.py` |
| T18 | pending/transcribing/summarizing/done重试 | 全部409，无新任务 | `integration/test_manual_retry.py` |
| T19 | 并发重复重试 | 两个真实连接被屏障同步；仅一个子任务；202/200返回同一个ID | `integration/test_manual_retry.py` |
| T20 | 重试请求重放、旧父任务、子任务已完成/失败 | 复用既有子任务；不会沿旧父任务再开分支；删除后404 | `integration/test_manual_retry.py` |
| T21 | 分页与排序 | 默认/边界/越界空页/非法分页；同created_at按id稳定排序；total正确 | `integration/test_queries.py` |
| T22 | 最新任务判定 | 自动重试不改变sequence；手动子任务为最新；列表/详情一致、不混用旧结果 | `integration/test_queries.py` |
| T23 | 正常删除和不存在删除 | 文件、录音、全部任务、attempt、结果删除；成功204、再删404 | `integration/test_delete.py` |
| T24 | 处理中删除 | 在ASR/LLM等待屏障时删除；释放旧Provider后不能写回；所有查询404 | `integration/test_delete.py` |
| T25 | 文件/DB故障窗口 | 回滚清自己文件；提交未知不误删；unlink失败202且清理表保留、重启后清理；DB不可用不扫孤儿 | `integration/test_storage_consistency.py` |
| T26 | 同键同文件并发上传、响应丢失重放 | UNIQUE最终保证一录音一首任务；败者文件清理；done/手动重试后仍重放初始创建快照 | `integration/test_idempotency.py` |
| T27 | 同键不同内容/后缀、不同键同内容、键格式、删除后复用 | 冲突409；不同键可新建；非法键400；删除释放键 | `integration/test_idempotency.py` |
| T28 | 自动重试上限 | 每阶段首次+3；第4次失败failed；第5次Provider绝不调用；手动另开预算 | `integration/test_auto_retry.py` |
| T29 | 指数退避、429 Retry-After | 假时钟验证1/2/4；到期前不能领取；429合法/非法/上限分支 | `unit/test_backoff.py`、集成重试 |
| T30 | 摘要重试复用transcript | ASR仅一次，LLM失败序列后成功；对应attempt和计数正确 | `integration/test_auto_retry.py` |
| T31 | 永久错误与SDK嵌套重试 | 401/模型错误等仅一次；SDK配置max_retries=0；无隐藏修复请求 | `unit/test_llm.py`、集成重试 |
| T32 | pending与transcribing崩溃恢复 | 数据保留；仅过期租约可回收；重启继续；原attempt中断、预算不归零 | `integration/test_recovery.py` |
| T33 | summarizing检查点恢复 | ASR不重复；相同transcript；新claim_token；LLM次数按剩余额度 | `integration/test_recovery.py` |
| T34 | 心跳、硬超时、旧Worker迟到结果 | 心跳延租但不越硬期限；过期不能续租；旧令牌影响0行 | `integration/test_recovery.py` |
| T35 | SIGTERM/强杀和真实进程重启 | 优雅关闭停止领取并await；强杀后租约过期；新进程从同DB恢复；无永久running | `integration/test_worker_process.py` |
| T36 | 竞争领取/恢复/删除/写回 | 独立连接精确交错；一个有效令牌；无死锁反向锁序；删除不会被旧Worker复活 | `integration/test_queue_races.py` |
| T37 | 全局错误结构 | 请求校验、HTTP异常、DB不可用、未知异常、413都同结构；敏感输入不回显 | `integration/test_errors.py` |
| T38 | 生命周期日志与脱敏 | 创建/领取/阶段/失败/重试/恢复/删除可用ID关联；不含测试Key和完整transcript | `integration/test_logging.py` |
| T39 | 数据库迁移 | PostgreSQL空库upgrade head、再次upgrade无变更；隔离测试库downgrade/upgrade；约束与索引存在 | `integration/test_migrations.py` |
| T40 | Compose启动与核心e2e | config/build、db healthy→migrate完成→API+Worker；健康、上传/轮询/详情/重试/删除；清洁卷另测 | Compose验收 + `integration/test_e2e.py` |
| T41 | 真实LLM Smoke | 显式配置真实Provider，summary三字段校验通过；记录厂商/模型/耗时/错误，禁止记Key和完整文本 | `smoke/test_live_llm.py` |
| T42 | 默认并发3、排队、公平性 | 注入Provider事件探针；4+任务最多3在途，第4保持DB pending；完成/退避后才领下一个 | `integration/test_concurrency.py` |
| T43 | 第二Worker与协调锁丢失 | 第二进程拿不到会话锁不执行；首Worker失连接停止，重新取得协调锁后才能工作 | `integration/test_worker_process.py` |

## 3. 数据库和测试隔离

测试专用数据库显式命名并用独立凭据/配置，不对用户业务库执行drop或downgrade。不能在多个独立事务的并发用例外层包一个始终回滚的共享事务，这会隐藏真实提交和锁行为。每用例在隔离数据库/独立schema中准备已迁移结构，并在确认专用目标后清理；集成测试初版可串行执行，不追求并行速度。

T39的降级验证只在临时数据库执行。T40不执行未授权的`docker compose down -v`删除用户持久卷；清洁启动使用独立测试项目名/卷。

## 4. 命令与报告约定

实现后计划提供：`pytest tests/unit`、`pytest tests/integration`、显式启用环境变量后`pytest -m smoke tests/smoke`；具体安装/标记在S2配置后写入README并实际验证。当前不可用这些命令宣称已通过，因为测试文件还不存在。

每次记录命令、解释器/数据库版本、通过数、失败数、跳过数和原因。真实LLM记录实际Provider、实际模型与日期；只记录结构验证和安全元数据，不存凭据或未经核验的质量分数。随机ASR导致一次演示失败可如实展示/重试，不改日志或伪造done。

集成测试可以使用确定性Provider做稳定端到端；最终还须单独运行默认真实LLM路径。LLM缺配置或Docker不可用时标记未执行/跳过，不将其转换为成功。
