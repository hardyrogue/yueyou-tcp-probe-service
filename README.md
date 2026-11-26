# 录音转写与智能摘要服务

项目目标：上传录音后异步完成 Mock ASR 转写和真实 LLM 结构化摘要，提供查询、失败重试与删除 API。

**当前是需求分析与架构设计阶段，尚未编写业务代码；不能启动服务。** 本文中的后续目录和启动约定均为计划，不代表功能已经实现或验证。

- [需求、原文核对与追踪矩阵](docs/REQUIREMENTS.md)
- [架构、数据表、API、状态机与设计取舍](docs/DESIGN.md)
- [开发阶段与验收门槛](docs/DEVELOPMENT_PLAN.md)
- [确定性测试与验收矩阵](docs/TEST_PLAN.md)
- [设计阶段答辩学习资料](docs/interview/00-requirements-and-design.md)
- [初始环境检查](docs/ENVIRONMENT.md)
- [真实验证记录](docs/VALIDATION_LOG.md)

技术路线：Python 3.12、FastAPI、PostgreSQL、SQLAlchemy 2.0、Alembic、asyncio 数据库任务队列、OpenAI 兼容 SDK、Pytest + HTTPX、Docker Compose、本地磁盘存储。

优先交付 PDF 中的全部 P0 功能，再实现用户指定的五项加分功能。暂不开发前端、用户系统、SSE 或公网部署。真实 LLM 仅在测试中替换为确定性测试桩；运行时默认使用真实服务，不在失败时返回假摘要。

后续阶段会补充可实际执行的一键启动与本地运行步骤、完整 API 调试文件和真实验证记录。当前缺少运行依赖、可连接的 PostgreSQL、已启动的 Docker 引擎以及项目级 LLM 配置。尚未运行数据库迁移、业务测试或真实 LLM Smoke Test。

仓库仅进行本地阶段提交；远程推送和创建公开仓库需要用户明确授权。
