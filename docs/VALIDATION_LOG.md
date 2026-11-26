# 验证记录

只记录实际执行。业务验收尚未开始；本文不能替代测试输出。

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
