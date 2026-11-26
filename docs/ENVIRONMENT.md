# 初始环境检查

检查日期：2026-11-26，用户时区 Asia/Shanghai。此记录描述检查时的事实，不能代替后续运行验收。

## 工作区与输入文件

| 项目 | 实际观察 |
| --- | --- |
| 工作目录 | `C:\Users\22621\Documents\ChatGPT\项目` |
| 初始内容 | 仅 `.git/`，没有业务文件、PDF 或已有提交 |
| Git 初始状态 | `No commits yet on master`，工作树没有用户改动 |
| 仓库范围 | Git 顶层目录就是当前工作目录 |
| 项目指令 | 检查当前目录及父级的 `AGENTS.md`，未找到；当前目录没有其他项目指令文件 |
| 原始 PDF | `E:\22621\xwechat_files\wxid_ny47hbx0rtdu22_0436\msg\file\2026-11\后端实习生笔试项目.pdf` |
| PDF 大小与页数 | 158,825 字节，3 页 |
| PDF SHA-256 | `fe142a057b079a241a370dab299a3a99cda3355ea8ef54ec0df09515babd4c4c` |
| 阅读方法 | PyMuPDF 提取全部 3 页文本，Poppler 渲染 3 张页面图片并逐页检查；中间文件位于被 Git 忽略的 `tmp/pdfs/` |

未移动或修改外部原始 PDF；未复制其进入版本库。当前机器上安装了什么，不代表项目已锁定相应依赖。

## 开发工具

| 检查 | 实际结果 | 对下一阶段的影响 |
| --- | --- | --- |
| `python --version` | Python 3.12.2 | 满足推荐主版本；下一阶段建立独立虚拟环境 |
| `git --version` | Git 2.48.1.windows.1 | 可进行真实本地阶段提交；已有 Git 作者配置 |
| `docker --version` | Docker 29.8.2 | 客户端存在 |
| `docker compose version` | Docker Compose v5.5.1 | Compose 命令存在 |
| `docker info` | 无法连接 `dockerDesktopLinuxEngine` 命名管道，服务端版本为空 | 引擎当前未运行，不能声称容器或数据库验收通过 |
| `psql` | 未在 PATH 中找到 | 未确认本地数据库服务；优先计划用 Compose 提供 PostgreSQL |
| `uv` | 未找到 | 使用标准 `venv` 和 `pip` 即可，不引入必需的新工具 |
| Python 包探测 | PyMuPDF、pytest 可导入；FastAPI、SQLAlchemy、Alembic、OpenAI SDK、asyncpg 不在当前解释器中 | 未安装项目依赖；不能执行业务测试 |
| PDF 工具 | 系统 `pdftoppm` 可用；`pypdf`、`pdfplumber`、`pdftotext` 不可用 | 使用已安装的 PyMuPDF 提取、Poppler 渲染，不修改全局环境 |

## 外部条件与执行边界

1. 下一阶段可以独立完成项目骨架、依赖清单、迁移和 Mock 测试；不需要先取得真实 LLM 密钥。
2. 数据库集成测试与 Compose 验收需要 Docker 引擎或可连接的 PostgreSQL。当前未尝试启动 Docker Desktop 或修改系统服务。
3. 真实 LLM Smoke Test 需要用户自行在本地 `.env` 配置 `LLM_API_KEY`、`LLM_BASE_URL`、`LLM_MODEL`；不要求把密钥发到聊天中。尚未读取其他项目的密钥，也未执行任何真实模型请求。
4. 未安装业务依赖、未调用收费 API、未创建远程仓库、未推送远程。
5. PDF 规定“收到题目后 4 个自然日内提交”，但实际收题时间未确认。文件时间戳和当前分析日期不能作为收题时间或承诺截止日期。
