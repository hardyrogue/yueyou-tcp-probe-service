# 简易 TCP 连接探测服务

需求依据已于2026-11-27切换为《悦游-试题.pdf》：HTTP接收探测任务，后台执行TCP连接探测，支持批量、简单限流，并可查询结果。

当前开发到N1初始化：应用、配置、H2/Flyway和健康检查已建立，TCP核心与业务API正在按阶段开发。实际状态和验证结果以开发计划及验证日志为准。

- [需求、原文与验收追踪](docs/REQUIREMENTS.md)
- [架构、API、数据模型和设计取舍](docs/DESIGN.md)
- [阶段计划与交付门槛](docs/DEVELOPMENT_PLAN.md)
- [30项确定性测试规格](docs/TEST_PLAN.md)
- [需求变更及旧方案失效范围](docs/REQUIREMENTS_CHANGE.md)
- [设计模块答辩资料](docs/interview/00-requirements-and-design.md)
- [环境检查](docs/ENVIRONMENT.md)与[真实验证记录](docs/VALIDATION_LOG.md)

按用户最新要求使用Java。拟采用Java17、Spring Boot3.5、Spring JDBC、H2文件数据库和Flyway；使用JDK Socket自行实现TCP连接探测。默认单JVM、固定10个后台消费者，配合按目标数扣费的全局令牌桶和持久队列积压上限。JUnit5、Spring Boot Test、Mockito和本地ServerSocket提供确定性验证。

选择H2是为了拉取后不依赖外部数据库即可启动；JDBC显式SQL和固定工作线程便于答辩。Maven管理构建，提供Maven Wrapper；保留Dockerfile和Compose及详细本地步骤。具体依赖版本在初始化阶段解析并固定，主线仅使用Java。

旧录音/ASR/LLM业务及其接口不再实施，也不再需要LLM Key。原来两个提交保留用于真实追踪需求更换，不代表本项目做过录音或TCP业务实现。测试、迁移、Compose和真实TCP端到端流程均尚未执行。

后续每个模块补充真实代码、自动化测试和答辩资料；远程推送、创建公开仓库仍需用户明确授权。
