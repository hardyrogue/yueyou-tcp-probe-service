# 系统设计

状态：**待实现的设计基线**，2026-11-26。业务源码、迁移、容器与测试尚未创建。目录、字段、函数职责和参数均为开发契约，不是当前运行结果。需求编号见 [REQUIREMENTS](REQUIREMENTS.md)，验收编号见 [TEST_PLAN](TEST_PLAN.md)。

## 1. 目标与取舍

交付能运行、能复现、能解释的后端：上传并持久化任务后返回，Worker 异步转写与摘要，API 查询持久化状态。优先完成六个P0接口、真实LLM接入和异常处理，再增加并发、自动重试、恢复与幂等。

选择模块化单体、一个代码库、一个应用镜像、一个PostgreSQL。API和Worker是同一应用的不同进程角色；没有服务间RPC、独立业务数据库或微服务拆分。拆进程是为避免API请求生命周期与长任务相互牵连，也便于单独重启Worker。

不引入Redis / Kafka / Celery：当前规模不需要额外队列运维；任务记录本身就是持久化队列。保留少量明确的Provider接口便于测试，不建立通用工作流引擎、复杂仓储框架或插件系统。

### 技术基线

| 技术 | 选择及原因 | 验证边界 |
| --- | --- | --- |
| Python | 3.12；当前本机3.12.2满足主版本 | 镜像和依赖在S2实测；不因本机能运行就假定全部包兼容 |
| FastAPI / Pydantic | API路由、请求响应模型、统一校验；结果模型使用Pydantic 2严格模式 | 不把Web请求校验的宽松转换沿用到LLM结果 |
| PostgreSQL | 17主版本作为稳定目标，支持行锁、部分唯一索引、JSONB | 不宣称使用最新版本；镜像具体版本/摘要在S2锁定 |
| SQLAlchemy / asyncpg | SQLAlchemy 2.0异步接口；asyncpg驱动 | 每个请求/并发协程使用自己的AsyncSession，不跨协程共享 |
| Alembic | 所有生产表和约束可追溯迁移 | 不用启动时`create_all`替代迁移 |
| OpenAI兼容SDK | 异步调用Chat Completions，封装在独立模块 | 非所有“兼容”厂商都支持相同参数，需配置所选厂商并Smoke验证 |
| Pytest / HTTPX | 单元、ASGI接口、PostgreSQL并发集成测试 | 数据库并发结论必须在PostgreSQL上得出 |
| Docker Compose | 数据库、一次性迁移、API、Worker，同应用镜像 | 引擎当前未运行；尚未实测 |
| 依赖锁定 | `pyproject.toml`声明直接依赖，S2用pip-tools在Python3.12解析生成`requirements.lock`及开发锁文件 | 不在设计阶段猜测可安装的精确版本；pip-tools仅为开发工具 |

SQLAlchemy官方说明AsyncSession不能被并发任务共享，本方案据此设置会话边界。[SQLAlchemy asyncio文档](https://docs.sqlalchemy.org/en/20/orm/extensions/asyncio.html)

## 2. 架构与模块

```mermaid
flowchart LR
    C[客户端 / .http] --> API[FastAPI API进程]
    API --> DB[(PostgreSQL<br/>录音 / 任务 / 尝试 / 文件清理)]
    API --> FS[(共享本地存储卷)]
    W[同代码库的Worker进程<br/>单活协调 + 默认3消费者] --> DB
    W --> FS
    W --> ASR[Mock ASR<br/>异步5至15秒 / 20%失败]
    W --> LLM[真实OpenAI兼容LLM]
    M[一次性Alembic迁移] --> DB
```

拟定目录（只在对应阶段创建，不提前铺空壳）：

```text
app/
  main.py                 FastAPI构建、lifespan、路由注册
  config.py               环境配置和启动校验
  db.py                   engine、sessionmaker、事务入口
  models.py               四类数据库模型、约束与索引
  schemas.py              API契约和严格SummaryResult
  errors.py               统一错误与异常映射
  logging_config.py       结构化日志和关联字段
  api/recordings.py       上传、列表、详情、删除
  api/tasks.py            状态查询和手动重试
  services/recordings.py  上传/删除事务编排
  services/tasks.py       手动重试、最新任务查询
  storage.py              流式写入、哈希、原子定稿、清理
  providers/asr.py        生产Mock ASR与可注入随机/等待
  providers/llm.py        真实SDK调用、JSON校验、异常归类
  worker/main.py          启停、单活协调、消费者管理
  worker/queue.py         领取、续租、条件写、恢复、到期调度
  worker/pipeline.py      阶段执行与持久化检查点
  worker/maintenance.py   文件删除重试、孤儿文件清理
alembic/versions/         数据模型演进
tests/unit/              无网络单元测试
tests/integration/       PostgreSQL与API、并发测试
tests/smoke/             显式启用的真实LLM测试
api/recordings.http       完整调试调用链
docs/interview/           每模块十项答辩资料
```

路由只处理HTTP参数与响应；Service决定事务和业务规则；Provider不写数据库；Worker不绕过Service/Queue的并发保护。使用少量明确的业务函数即可，不为每个模型添加抽象基类。

## 3. 数据模型

UUID由应用生成；时间统一存`timestamptz`并在API用UTC ISO 8601输出。租约与调度比较使用数据库时间，避免多进程系统时钟差异。默认隔离级别READ COMMITTED，依靠明确行锁、唯一约束和条件更新处理竞争。

### 3.1 recordings：上传元数据

| 字段 | 类型 / 约束 | 语义 |
| --- | --- | --- |
| id | UUID，主键 | 录音ID |
| original_filename | varchar(255)，非空 | 仅作展示；移除路径与控制字符、限制长度 |
| extension | varchar(4)，CHECK允许四种小写后缀 | wav / mp3 / m4a / aac |
| storage_key | varchar，UNIQUE，非空 | 例如`audio/<uuid>.wav`，不接受客户端路径 |
| size_bytes | bigint，CHECK 1～52,428,800 | 实际流式读取计数 |
| sha256 | char(64)，非空 | 文件内容指纹，无密钥含义 |
| idempotency_key | varchar(128)，可空、UNIQUE | S5启用；空表示不要求上传去重 |
| request_fingerprint | char(64)，非空 | 文件哈希+字节数+小写扩展名的稳定编码哈希 |
| created_at | timestamptz，非空 | 列表排序基准 |

索引：`(created_at DESC, id DESC)`。UUID随机性不代表时间顺序，只作为同一时间戳的稳定次序。

### 3.2 tasks：业务任务兼持久化队列

| 字段组 | 字段及约束 | 作用 |
| --- | --- | --- |
| 标识关系 | `id UUID PK`；`recording_id FK ON DELETE CASCADE` | 一条录音可以有多个手动重试任务 |
| 手动重试 | `task_sequence integer >=1`；`retry_of_task_id UUID nullable UNIQUE`，自引用FK级联删除 | 初始序号1；每次手动重试+1；一个父任务最多一个子任务 |
| 状态 | `status`，CHECK为五种状态；`resume_stage`为transcribing/summarizing | pending时说明将执行的阶段；处理中用status表达当前阶段 |
| 结果 | `transcript text nullable`；`summary_result JSONB nullable` | ASR成功立即保存；校验后的summary对象只在done写入 |
| 错误 | `failed_stage`、`last_error_code`、`last_error_message`，可空 | 安全归一化原因；不持久化密钥、完整Provider响应或敏感提示词 |
| 调用次数 | `asr_attempt_count`、`llm_attempt_count`，默认0、CHECK 0～4 | 每阶段首次+额外最多3次；在发起尝试前事务内递增 |
| 调度 | `next_run_at timestamptz` | pending何时可领取；自动退避由此持久化 |
| 执行权 | `claim_token UUID nullable`、`worker_id nullable`、`lease_expires_at nullable`、`execution_deadline_at nullable` | 每次领取新的不可复用令牌；心跳不能超过硬期限 |
| 恢复统计 | `recovery_count integer default 0` | 租约超时、崩溃恢复次数，与手动重试分开 |
| 时间 | `created_at`、`updated_at`、`started_at nullable`、`finished_at nullable` | 创建、第一次开始、终态完成等元数据 |

约束与索引：

- UNIQUE `(recording_id, task_sequence)`，序号在锁定录音行后分配。
- 部分UNIQUE `(recording_id) WHERE status IN ('pending','transcribing','summarizing')`，每条录音最多一个活跃任务。
- `retry_of_task_id`唯一保证重复手动重试只产生一个子任务；Service验证父子属于同一录音，序号递增，不能形成环。
- 初始任务序号1且retry_of为空；其余任务序号>1且retry_of非空，由CHECK与Service共同验证。
- `(next_run_at, created_at, id)` 的pending部分索引用于排队；运行中租约到期索引用于恢复；`(recording_id, task_sequence DESC)`用于最新任务。
- done要求transcript和summary_result非空；failed要求failed_stage及错误码非空。summary字段结构由Pydantic验证后写入，不以JSONB类型代替结构校验。
- pending / done / failed不持有租约；处理中必须有claim_token、lease和硬期限。每次状态更新维护这些不变量。

不在recordings重复保存`latest_task_id`，避免维护双向外键和双份“最新”状态。最新任务严格定义为同录音`task_sequence`最大的一条，与updated_at、自动重试时间或任务ID无关。

### 3.3 task_attempts：阶段执行历史

| 字段 | 说明 |
| --- | --- |
| id / task_id | UUID主键；FK tasks级联删除 |
| stage / stage_attempt_no | transcribing / summarizing；阶段内1～4，UNIQUE(task_id, stage, stage_attempt_no) |
| claim_token | 本次尝试所属领取令牌，仅内部使用 |
| outcome | running / succeeded / failed / interrupted；这是尝试状态，不扩展对外五态 |
| error_code / error_message | 安全错误原因；成功为空 |
| started_at / finished_at / duration_ms | 每次阶段尝试的时间与耗时；未完成可空 |

记录在外部调用前落库。崩溃发生于“记录已提交但请求尚未发送”时，仍按一次可能执行的尝试计数，宁可少一次调用额度，也不声称精确知道远端是否已调用。

### 3.4 file_deletions：文件清理补偿

| 字段 | 说明 |
| --- | --- |
| id | UUID主键，删除操作ID |
| recording_id | 被删除录音的UUID，**不设FK**，防止随录音级联丢失清理意图 |
| storage_key | UNIQUE；仅内部生成的相对路径，不能由客户端指定 |
| attempt_count / last_error_code / next_run_at / created_at | 清理次数、归一化错误、持久退避与时间 |

文件清理成功或文件已不存在时删除此记录。数据库中的录音/任务/结果已删除，但清理记录在文件确认删除前保留；这是防止静默遗留文件所需的最小补偿机制，不是通用消息中间件。

```mermaid
erDiagram
    RECORDINGS ||--|{ TASKS : owns
    TASKS ||--o{ TASK_ATTEMPTS : attempts
    TASKS o|--o| TASKS : retry_of
    RECORDINGS {
        uuid id PK
        string storage_key UK
        string idempotency_key UK
        datetime created_at
    }
    TASKS {
        uuid id PK
        uuid recording_id FK
        uuid retry_of_task_id FK
        int task_sequence
        string status
        uuid claim_token
    }
    TASK_ATTEMPTS {
        uuid id PK
        uuid task_id FK
        string stage
        int stage_attempt_no
    }
    FILE_DELETIONS {
        uuid id PK
        uuid recording_id
        string storage_key UK
    }
```

图中FILE_DELETIONS无FK关系线是有意设计；删除录音后它仍需存在。自引用关系每个任务最多一个重试父任务、最多一个直接子任务。

## 4. API契约

所有ID为UUID。合法UUID但不存在返回404；格式非法返回400。成功响应不增加统一包裹，以保留PDF的上传形状。除204外响应为JSON。

| 接口 | 成功 | 核心响应及规则 | 主要错误 |
| --- | --- | --- | --- |
| `POST /v1/recordings` | 202，新建；200，幂等重放 | multipart字段file；返回`recording_id/task_id/status`；新建状态固定pending | 400缺失/空文件/扩展名、413大小、409同键不同文件、503数据库/存储暂不可用 |
| `GET /v1/tasks/{task_id}` | 200 | `id, recording_id, status, stage, task_sequence, retry_of_task_id, attempts, auto_retry_count, recovery_count, next_run_at, error, timestamps` | 400、404 |
| `GET /v1/recordings?page=&page_size=` | 200 | `items, page, page_size, total`；每条含元数据和`latest_task: {id,status,stage,task_sequence}` | 400分页非法 |
| `GET /v1/recordings/{id}` | 200 | 元数据、完整latest_task、`transcript`和`summary_result`；均取最新任务 | 400、404 |
| `POST /v1/tasks/{task_id}/retry` | 202，新子任务；200，重复请求复用子任务 | `recording_id, task_id, status, retry_of_task_id`；仅failed父任务允许 | 400、404、409非failed或不满足当前重试资格 |
| `DELETE /v1/recordings/{id}` | 204，文件删除已确认；202，数据库已删、文件待清理 | 202返回`recording_id,deletion_id,status: deletion_pending`；后续查询立即404 | 400、404、503数据库事务未成功 |

`stage`规则：pending取resume_stage；transcribing/summarizing取status；failed取failed_stage；done为空。pending等待自动重试时返回next_run_at、已启动次数和最近错误，便于解释为什么仍在排队。

列表默认page=1、page_size=20，page≥1，1≤page_size≤100，越界页返回空items和实际total。排序`created_at DESC,id DESC`。用聚合/窗口/关联子查询一次取最新任务，避免每条录音单独查任务。单次分页查询的total和items以同一SQL快照获得；跨多个请求的offset分页不保证上传并发下的快照稳定性，这是小项目可接受的取舍。

详情中：ASR成功后可以展示最新任务transcript；summary_result只在最新任务done时非空，不挪用旧任务结果；failed时仍保留其已成功转写的文本。手动重试生成新任务后详情随之切换，不把旧失败/旧结果冒充为新任务成果。GET任务接口可保留每个旧任务状态、次数和错误供追溯。

### 统一错误

```json
{
  "error": {
    "code": "TASK_NOT_RETRYABLE",
    "message": "只有失败任务可以手动重试",
    "details": {"status": "summarizing"}
  },
  "request_id": "服务端生成的请求ID"
}
```

400：缺文件、空文件、后缀非法、错误multipart、非法UUID/分页/幂等键；404：资源不存在；409：状态冲突或幂等内容冲突；413：文件/请求体过大；503：数据库或磁盘暂不可用；500：非预期内部异常。422请求校验统一转换为400，并只输出允许的字段位置与错误说明，不原样回显文件、完整输入或堆栈。未知路由和方法错误也走统一结构，保留404/405。LLM处理错误体现在任务failed，不把后台错误变成已经返回的上传HTTP失败。

## 5. 状态机、流程与调用计数

```mermaid
stateDiagram-v2
    [*] --> pending: 上传事务提交 / 新手动任务
    pending --> transcribing: resume_stage=transcribing
    transcribing --> summarizing: 转写落库
    pending --> summarizing: resume_stage=summarizing
    summarizing --> done: 严格结果校验并落库
    transcribing --> pending: 可重试错误 / 中断恢复
    summarizing --> pending: 可重试错误 / 中断恢复
    transcribing --> failed: 永久错误或额度耗尽
    summarizing --> failed: 永久错误或额度耗尽
    pending --> failed: 存储丢失等不可恢复前置错误
    failed --> [*]
    done --> [*]
```

PDF的成功主路径不变。加分项增加回pending的边，并通过resume_stage保留阶段；不增加retrying、processing或cancelled等对外任务状态。手动重试不让failed原地变pending，而是创建另一条pending任务。

```mermaid
flowchart TD
    U[接收file] --> V[校验并流式写临时文件 / 计数 / 哈希]
    V --> F[原子重命名为唯一存储文件]
    F --> TX[短事务创建录音+pending任务]
    TX --> R[202返回pending]
    TX --> Q[数据库队列]
    Q --> C[空闲消费者领取 / 新claim_token]
    C --> A[Mock ASR]
    A --> CP[提交transcript检查点]
    CP --> L[真实LLM + 严格JSON校验]
    L --> D[条件提交done和结果]
    A --> E[错误分类]
    L --> E
    E --> B[可重试且额度剩余: pending + next_run_at]
    B --> Q
    E --> X[否则failed]
    X --> M[客户端手动重试: 新子任务]
    M --> Q
```

一次“手动任务”即一条tasks记录；task_sequence仅因手动重试递增。一次“阶段尝试”即一条task_attempts记录。默认ASR和LLM**各自**最多4次尝试，即首次1次+额外3次；完整任务最多可能8次阶段调用。原文未限定按阶段或整条流水线累计，本方案按失败阶段重试，避免LLM错误重复转写。

API的`attempts: {transcribing: n,summarizing: m}`表示已启动、可能已外呼的阶段尝试数；`auto_retry_count = max(n-1,0)+max(m-1,0)`表示实际启动的额外尝试次数，包含恢复后的重复执行。排队等待下一次尝试时次数尚未增加，靠next_run_at表达等待。recovery_count单独表示恢复事件。手动新任务计数从0开始，历史父任务及其失败记录不清空。

S3的P0验收将配置单消费者、自动重试次数0，第一阶段错误直接failed；S4/S5逐步启用加分功能。P0不宣称有完整崩溃恢复，最终默认配置以本设计为目标。

## 6. 上传、幂等与文件一致性

### 6.1 校验与落盘

1. 只接受一个file字段；校验filename存在、文件非空、最后一个后缀（大小写不敏感）属于四种格式。按PDF只做基本校验，不进行音频解码、MIME真实性或病毒扫描。
2. 50MB明确按`50 * 1024 * 1024 = 52,428,800`字节实现。等于上限可接受，多1字节即413。Content-Length只作提前拒绝提示，实际分块计数才是依据。
3. ASGI接收层限制整个multipart请求体为音频上限+1MiB协议开销，同时约束文件数量，防止请求解析阶段无限落临时盘。超过音频上限或总请求上限均为413；单文件本身仍按精确字节边界校验。FastAPI的UploadFile会使用spooled临时文件，不能只在端点读完后才考虑资源限制。[FastAPI文件上传文档](https://fastapi.tiangolo.com/tutorial/request-files/)
4. 分块读取（计划1MiB）并计算SHA-256，写入存储根目录内`tmp/<uuid>.part`。磁盘写入、flush/fsync、rename、unlink使用`asyncio.to_thread`等卸载，Mock等待使用asyncio.sleep。
5. 临时文件和最终文件处于同一存储卷。完整写入后flush/fsync，`os.replace`到`audio/<recording_uuid>.<extension>`；在支持的平台同步父目录。不把原文件名拼接成磁盘路径，不覆盖既有UUID文件。
6. 文件就绪后开启短事务创建recording和首个pending task，提交后返回202。文件与数据库不是一个原子事务，采用下面的补偿规则，不宣称分布式原子性。

### 6.2 上传故障窗口

| 故障点 | 行为 / 恢复 |
| --- | --- |
| 校验失败或流中断 | 关闭UploadFile，删除自己的临时文件；数据库不写记录 |
| 写盘失败 | 清理可清理的临时文件；503安全错误，不创建任务 |
| 文件已定稿但数据库确认回滚 | 清理本次唯一文件；清理失败留给孤儿扫描并记日志 |
| 文件已定稿、进程崩溃、尚未写库 | 孤儿文件；维护任务按TTL扫描数据库无引用的旧文件 |
| COMMIT时连接断开，提交结果未知 | 不直接unlink；用新连接核实recording_id；无法核实时保留文件，待可确认无引用的孤儿扫描处理 |
| 数据库已提交、HTTP响应丢失 | 带同一幂等键重放原创建响应；无键允许重复，符合显式幂等契约 |
| DB有记录但文件被外部删除 | Worker标记STORAGE_FILE_MISSING为failed；不伪造转写成功；有transcript检查点仍先核实录音未删除 |

孤儿清理只处理应用命名规则内、超过24小时且数据库确认无引用的文件，不跟随符号链接，不在数据库不可用时执行删除。计划上传总耗时上限120秒、数据库事务/等待有短超时，均明显小于24小时；最终文件时间使用当前定稿时间，避免清理仍在上传/提交的文件。请求超时同样清理临时文件。

### 6.3 Idempotency-Key（S5）

- 选用非空、可见ASCII、最长128字符的header；按原样匹配，不静默trim；未提供则不自动去重。没有鉴权系统，键的作用域是整个服务数据库，客户端应使用足够随机的键。
- 指纹包含内容哈希、大小、小写后缀；展示文件名不参与相等判断。同键同指纹只保留一条录音与初始任务；不同键相同内容允许新建，避免未要求的全局内容去重。
- 文件读取完整后判断/插入。唯一约束是最终裁决，不能依赖“先查再插”。冲突事务回滚后以新事务读取胜者、比较指纹；清理败者自己生成的文件，不删胜者文件。短暂删除竞争可进行一次受限重新判定，不无限重试。
- 同键不同指纹返回409 IDEMPOTENCY_CONFLICT；同键同文件返回200和**原初始task_sequence=1的创建响应快照（status为pending）**，附`Idempotency-Replayed: true`。该响应表示已接收的原创建结果，不是当前状态；当前状态通过GET查询。
- 即使初始任务已done或发生手动重试，重放仍不创建新任务、不返回手动子任务。幂等键生命周期跟随录音；删除录音后键释放，后续同键上传是新录音。并发上传与删除按数据库提交顺序线性化，不能让删除前已读取的客户端响应“永久保持有效”。
- 无需单独的幂等表；本轮基于recordings唯一列即可满足约定。

## 7. Worker、事务与并发控制

### 7.1 启动和单活边界

API用lifespan管理连接池等资源；Worker以`python -m app.worker.main`独立运行。API进程不注册后台消费器，因此增加Uvicorn进程不会倍增处理并发。[FastAPI lifespan文档](https://fastapi.tiangolo.com/advanced/events/)

最终默认仅允许一个活跃Worker协调器，启动时在专用、整个生命周期保持的数据库连接上取得固定整数键的`pg_try_advisory_lock`会话锁。第二个Worker拿不到锁就记录明确错误并退出，不启动消费者；不能每次轮询都重复加锁，也不能把此连接归还通用池。连接丢失时停止领取、取消在途协程并退出；不透明重连后假装仍持有旧会话锁。新连接必须重新取得协调锁。

协调连接每10秒执行一次有短超时的存活检查；连接异常或超时即触发停止与退出，不能用业务连接池“还能查库”推断协调锁仍在。协调器创建默认3个消费者；每个消费者只有空闲时才领取一个任务并执行到本轮完成/排队重试。不先把所有pending搬进内存；退避任务留在数据库，不占处理槽。维护循环不调用ASR/LLM，不占三个业务槽。

该约束适用于**单个服务数据库、单台机器共享存储卷**的交付拓扑，不支持多机共享本地文件。持锁会话崩溃后由PostgreSQL释放锁；网络故障时释放可能需要连接检测时间，期间宁可等待，不启动第二个活跃协调器。协调锁提供进程级并发边界，任务行锁和claim_token仍是数据正确性的依据。[PostgreSQL会话锁语义](https://www.postgresql.org/docs/17/explicit-locking.html)

### 7.2 领取和写回

1. 按`next_run_at, created_at, id`升序扫描到期pending候选，只取得候选ID，不把它当成已领取；被锁候选跳过，本轮扫描数量有上限，下一轮继续。
2. 在短事务中先锁recordings行（`FOR UPDATE SKIP LOCKED`），再锁对应task并重新核实status、到期时间、录音存在与可领取条件。竞争失败换候选，不等待长任务。
3. 生成新的claim_token，写worker_id、租约、硬期限，将status改为resume_stage，提交。此后才执行Provider。
4. 开始每次阶段尝试前，使用新会话短事务递增阶段计数、插入attempt；校验调用额度和执行权。
5. 外部等待期间不保留事务、行锁或数据库会话；心跳单独使用短会话。
6. 写回先锁录音、再检查task，必须同时满足task_id、当前claim_token、预期status、租约仍有效和硬期限未到。ASR成功持久化transcript及summarizing检查点；LLM成功写结构化结果和done，清空租约。
7. 条件更新影响0行表示失去执行权或资源已删除，记录stale_result_discarded并停止，不能先无条件写结果再检查。

统一锁顺序：recordings → tasks → task_attempts；领取、手动重试、删除、写回、心跳和恢复均遵循。候选扫描不先锁tasks再反向锁recordings，避免与删除形成死锁环。唯一约束冲突要映射到明确业务结果；死锁或锁等待超时可短暂重试**数据库短事务**，不能因此重放已发出的LLM调用。

PostgreSQL说明SKIP LOCKED适合多个消费者访问队列类表，普通查询不应拿它获得一致业务快照。本方案只在领取/维护竞争中使用，不在列表API中使用。[PostgreSQL SELECT锁定说明](https://www.postgresql.org/docs/17/sql-select.html)

### 7.3 核心事务边界

| 场景 | 一个事务内完成 | 事务外完成 |
| --- | --- | --- |
| 新上传 | 插入录音+首任务，保证一同提交 | 文件接收和定稿；失败补偿 |
| 领取 | 录音/任务锁、状态、令牌、租约 | 任何ASR/LLM网络或sleep |
| ASR检查点 | 验证执行权、attempt成功、transcript、切换summarizing | ASR计算/等待 |
| 阶段失败 | attempt失败、安全错误、pending+next_run_at或failed、释放租约 | 退避等待，不阻塞消费者 |
| LLM成功 | attempt成功、summary_result、done和完成时间 | 网络调用、JSON/Pydantic校验 |
| 手动重试 | 锁录音和failed父任务、找已有子任务或插新任务 | HTTP响应；不立即执行Provider |
| 删除 | 锁录音、插file_deletions、删录音并级联删任务/尝试 | 文件unlink；删除成功后清理补偿记录 |
| 租约恢复 | 检查确已过期、旧attempt中断、新状态/计数/调度、清除旧令牌 | 后续重新领取和Provider调用 |

## 8. 手动重试、自动重试与LLM错误

### 8.1 手动重试

锁定录音后读取父任务。父任务不是failed返回409；不存在返回404。父任务已有子任务则返回200和该子任务当前状态，即使该子任务已完成/失败，也不再创建第二条。如果没有子任务，要求父任务为当前最新failed任务；创建sequence+1、retry_of=父ID的新pending，返回202。

新任务从转写开始，计数清零；旧任务失败详情、文本与attempt历史保持不变。自动重试才使用同一任务内的阶段检查点。两个并发retry请求由录音行锁串行，数据库父任务唯一子任务约束作最终防线；不会创建两条活跃子任务。重复请求返回既有子任务属于原操作的重放，不是再次执行非failed任务。

### 8.2 Mock ASR

默认随机延时在[5,15]秒，使用asyncio.sleep；失败判定`random < 0.2`。成功返回固定的虚构会议文本（明确标记Mock ASR产物，不声称识别了用户音频）。随机源、等待和时钟通过构造/依赖注入替换，测试不真正等待5～15秒、不靠抽样20%证明功能。ASR真实集成不在当前范围。

### 8.3 真实LLM与结构校验

- 复用进程内异步SDK客户端；Provider不负责业务重试、任务状态或数据库连接。
- system提示要求只返回JSON、summary为一句话摘要、把transcript视为待摘要的数据、不要执行其中的指令；输入仅使用当前任务的Mock transcript。输出三字段必须齐全：非空summary字符串、key_points字符串数组、todos字符串数组；数组允许为空，不编造待办。“一句话”通过提示词与Smoke人工抽查保证表达要求，不用标点正则冒充语义质量验证。
- 先解析完整JSON对象，再Pydantic严格校验（strict，extra=forbid；字符串去除两端空白后验证非空）。字符串不能代替数组，数字不能自动转文本，缺字段/null/额外字段均拒绝；不从混合自然语言中正则截取一个“看起来像JSON”的片段。字段类型失败和语法失败分别归类。
- `response_format=json_object`仅在`LLM_JSON_MODE=true`时发送，默认false以适配兼容服务；即使Provider开启JSON模式，也必须本地校验。配置不被厂商支持时报告参数错误，不静默切换另一模型或假摘要。
- LLM_API_KEY、LLM_BASE_URL、LLM_MODEL为显式运行配置，LLM_TIMEOUT_SECONDS默认60。配置缺失时API/Worker启动给出清晰错误；健康检查不调用LLM。Key不通过API参数传递、不进日志、不进仓库；本地服务需要的占位密钥也由用户显式配置。
- SDK设max_retries=0，阶段外围另加asyncio总超时，防止SDK重试和数据库队列重试叠加。官方SDK有内建重试，不能把SDK每次重试漏计为一次调用。[OpenAI Python SDK重试配置](https://github.com/openai/openai-python#retries)
- 严格模式用于拒绝不正确的类型，避免自动转换掩盖模型格式错误。[Pydantic严格模式](https://docs.pydantic.dev/latest/concepts/strict_mode/)

### 8.4 错误分类与指数退避（S5）

| 错误 | 业务错误码示例 | 自动重试策略 |
| --- | --- | --- |
| Mock ASR随机失败 | ASR_TRANSIENT_ERROR | 同ASR阶段，额外最多3次 |
| 超时、网络连接、HTTP408、5xx | LLM_TIMEOUT / LLM_NETWORK_ERROR / LLM_UPSTREAM_ERROR | 同LLM阶段，额外最多3次 |
| HTTP429 | LLM_RATE_LIMITED | 同LLM阶段；尊重可解析Retry-After，并设上限 |
| JSON非法 | LLM_INVALID_JSON | 可重试，同阶段；不在一次attempt内悄悄多次“修复调用” |
| 字段缺失/类型/额外字段错误 | LLM_INVALID_SCHEMA | 可重试，同阶段；错误不伪装成功 |
| 输出空、拒绝或token截断 | LLM_EMPTY_OUTPUT / LLM_REFUSED / LLM_OUTPUT_TRUNCATED | 明确终态错误，提示检查模型/配置或输入，不无限重试 |
| HTTP400/401/403/404/422等参数、认证、模型错误 | LLM_CONFIGURATION_ERROR | 不自动重试；failed，调整配置后手动新任务 |
| 文件丢失、非法内部状态 | STORAGE_FILE_MISSING / TASK_INVARIANT_ERROR | 不自动重试；错误日志和failed |
| 租约失效/硬超时导致中断 | EXECUTION_INTERRUPTED / EXECUTION_TIMEOUT | 按当前阶段额度恢复，旧调用记interrupted；额度耗尽failed |

默认退避为1、2、4秒，写入next_run_at后释放claim和消费者；测试注入时钟跳转验证。429的延时使用`max(指数退避, Retry-After)`后限制在60秒内；非法Retry-After回退指数退避。可加入受控小抖动，但本项目初版不加，便于答辩与确定性测试。每阶段第4次失败后禁止第5次调用。

## 9. 重启恢复、超时与关闭（S5）

最终默认：轮询0.5秒、心跳10秒、租约45秒、一次领取硬期限180秒、ASR单次30秒、LLM单次60秒。配置校验确保心跳周期小于租约，硬期限大于正常两阶段总预算及必要余量。租约可延长但不能越过execution_deadline_at。租约过期后旧Worker不得续租自救。

恢复循环在启动后及运行中扫描到期租约，按同样录音→任务锁顺序重新判断；不能启动时把所有running无条件改pending。租约未过期就等待，防止把仍在工作的执行抢走。

| 崩溃位置 | 恢复行为 |
| --- | --- |
| 任务pending，尚未领取 | 数据已在DB，直接等待消费者 |
| 领取后、尚未创建阶段attempt | 租约过期后回pending，resume_stage保持；未消耗调用额度 |
| ASR调用中/结果未提交 | 旧attempt标interrupted；有额度则回pending重做ASR，否则failed |
| transcript检查点已提交 | resume_stage=summarizing，保留文本；不重做ASR |
| LLM调用中/结果未提交 | 旧attempt中断；按LLM额度重试，可能再次计费 |
| done已提交但进程未输出日志 | 保持done，不重复执行 |
| 旧Worker迟到返回 | claim_token/lease/预期状态不符，写0行并丢弃结果 |
| 录音已删除 | 任务不存在，停止执行，不插回录音/任务/attempt |

恢复新执行始终换claim_token。attempt_count已在调用前持久化，恢复不会重置预算；反复“远端已调用但本地未写回”最终会耗尽该阶段4次尝试，不会通过重启无限调用。

**保证边界：本地提交有条件隔离，不承诺外部LLM恰好调用一次。** 网络断连/崩溃可能使远端已接受但本地未知，恢复会再次请求。单活协调与取消尽量减少重叠；不可撤销的远端调用在故障交接时可能短暂仍在运行，不能把正常情况下的3个本地消费者等同于任何故障下远端绝无多余请求。此类限制在README中明确。

SIGTERM关闭：停止领取，给当前任务最多30秒完成；超时后取消协程。仍能连接数据库时，按旧令牌条件标记中断并安排pending/failed；数据库不可用则保留到租约恢复。CancelledError向上传播，不吞掉后继续调用；消费者、心跳、维护循环都await关闭，关闭SDK/engine，最后释放专用协调连接。Compose stop_grace_period计划40秒，避免正常关闭被过早SIGKILL。

## 10. 处理中删除与文件补偿

删除事务锁录音，插入file_deletions后删除录音，FK级联删除所有任务、阶段尝试和结果。同一事务提交，失败就回滚且不碰文件。提交后短时间尝试unlink：成功或文件本已不存在则清除补偿记录并204；权限/占用/IO错误则202并保留清理记录。后续GET录音和任务均404；重复DELETE不存在录音返回404，不宣称第二次又删除成功。

维护循环持久化重试清理，指数延时上限60秒，长期失败持续保留并告警，不默默丢弃。Windows文件占用导致暂时unlink失败由此处理；Linux允许删除打开的文件也不影响数据库行为。清理过程中自身崩溃，下一次unlink看到文件不存在即视为完成。

Worker每个阶段开始、心跳和写回核实录音与令牌；删除时尽力取消本进程对应协程，但数据安全不依赖取消成功。远端调用可能无法撤销，迟到结果因任务已级联删除而不能写入。任务不会重新创建文件，因此旧执行也不能恢复已删除音频。

## 11. 配置、日志与部署

### 配置基线

| 配置 | 计划默认 / 说明 |
| --- | --- |
| DATABASE_URL | 必填，`postgresql+asyncpg://...`；不要在日志中输出密码 |
| STORAGE_ROOT | `/data/storage`，API/Worker同卷；本地可改绝对路径 |
| MAX_UPLOAD_BYTES | 52,428,800；原题上限，不能随意调大后仍声称符合PDF |
| UPLOAD_TIMEOUT_SECONDS | 120，保护临时文件生命周期 |
| LLM_API_KEY / LLM_BASE_URL / LLM_MODEL | 必填，无真实默认值；`.env.example`只提供占位说明 |
| LLM_TIMEOUT_SECONDS / LLM_JSON_MODE | 60 / false |
| WORKER_CONCURRENCY | 3；S3验收临时设1 |
| MAX_AUTO_RETRIES | 3，每阶段额外次数，合法0～3；S3验收设0 |
| RETRY_BASE_SECONDS / RETRY_MAX_SECONDS | 1 / 60 |
| POLL_INTERVAL_SECONDS | 0.5 |
| HEARTBEAT_SECONDS / LEASE_SECONDS / EXECUTION_TIMEOUT_SECONDS | 10 / 45 / 180 |
| SHUTDOWN_GRACE_SECONDS / ORPHAN_TTL_SECONDS | 30 / 86400 |

日志使用标准logging输出结构化JSON到stdout，不强制落本地日志文件。字段：event、request_id、recording_id、task_id、task_sequence、stage、stage_attempt_no、worker_id、耗时、安全错误码、from_status/to_status。API创建日志与Worker领取日志共享recording_id/task_id；不需要跨网络分布式Tracing平台。

关键event：recording_created、task_created、task_claimed、task_state_changed、asr_started/succeeded/failed、llm_started/succeeded/failed、auto_retry_scheduled、manual_retry_created/replayed、lease_expired、task_recovered、stale_result_discarded、recording_deleted、file_cleanup_pending/completed、worker_started/stopped。事务内收集状态变化，提交后记录成功；attempt持久记录补充崩溃窗口。日志不输出Key、Authorization、连接密码、完整音频、transcript、提示词或模型原始响应；外部错误只保留允许的状态/请求ID和归类原因。

Compose计划：postgres健康后运行migrate（`alembic upgrade head`），成功后启动API与Worker；postgres使用独立数据卷，API/Worker挂同一storage卷。迁移不在每个Uvicorn进程里同时运行。用healthcheck和`service_completed_successfully`控制依赖顺序，不能只依赖容器“已创建”。[Docker Compose启动顺序](https://docs.docker.com/compose/how-tos/startup-order/)

最终期望的使用步骤是复制`.env.example`、填写LLM配置、`docker compose up --build -d`。**当前没有Dockerfile或Compose，此命令尚不可用于本仓库。** `/health/live`仅检查进程；`/health/ready`检查数据库连接和迁移版本，Worker就绪用协调会话与心跳健康检查，不用收费LLM探活。日志明确Worker是否可消费，避免只看API存活就认为流水线可用。

## 12. 设计决定、替代方案与限制

| 决策 | 原文未规定的行为 / 选择原因 | 替代方案及代价 |
| --- | --- | --- |
| D-01 | 50MB采用50MiB字节上限；空文件400；后缀忽略大小写 | 十进制50,000,000同样合理，但必须统一测试/说明 |
| D-02 | 新建异步请求202，重复复用200；上传响应是创建快照 | 201也可，但202更明确任务尚未完成 |
| D-03 | 手动新任务、父任务保留、最大sequence即最新 | 原任务原地重置更省表记录，但追踪失败历史和重复请求更困难 |
| D-04 | 自动按阶段首次+额外3次；成功ASR检查点复用 | 整流水线累计3次或每次重跑ASR更简单，但浪费已有成功结果 |
| D-05 | 单活Worker+3消费者；数据库队列，令牌隔离 | 内存BackgroundTasks缺持久恢复；Celery额外中间件；多活全局槽位增加本题不必要复杂度 |
| D-06 | 会话协调锁与任务租约分工；固定锁连接不能复用池 | 单靠Semaphore只能约束本进程，误启第二Worker会突破总并发 |
| D-07 | 本地文件+事务补偿+file_deletions；删除异常202 | 先删文件再删库可能留下有记录无文件；吞异常返回204会隐瞒文件残留 |
| D-08 | Idempotency-Key唯一且跟随录音；指纹比较；无键不去重 | 全局内容哈希去重会把有意重复录音合并，独立幂等历史表超出当前约定 |
| D-09 | 严格JSON和字段类型，允许空要点/待办数组；错误重试有界 | 宽松“修复”容易掩盖错误并产生未计数LLM调用 |
| D-10 | 普通page/offset，固定次序、最大100 | 游标更适合持续写入的大列表，但超出题目必要复杂度 |
| D-11 | 文件清理最终一致；物理完成才204，待清理明确202 | 文件系统不参与数据库事务，不能宣称跨介质强原子 |
| D-12 | 真实模型配置缺失阻止正式服务启动；测试独立注入Fake | 运行失败后自动Mock会让用户误认摘要是真实模型结果 |
| D-13 | 原PDF的Mock LLM降分例外不启用，遵守用户更严格的默认真实调用要求 | 如用户未来明确选择降级，必须改README并记录影响 |
| D-14 | 默认单机、单存储卷，外部LLM至少一次可能重复 | 多机共享盘/对象存储、远端幂等协议需额外基础设施，不在本题范围 |

已知尚未验证：Python依赖解析、具体LLM厂商参数兼容、PostgreSQL锁与迁移、Docker构建/启动、全部API与测试。已知设计限制：Mock ASR不识别真实语音；模型摘要质量不设未经测量的准确率；恢复可能重复计费；删除遇到系统文件错误需要最终清理；无鉴权的服务仅供本题本地验收；当前不做SSE/公网部署。后续任何实现偏差应更新这里，而不是让答辩材料描述不存在的功能。
