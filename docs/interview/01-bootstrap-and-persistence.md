# 模块01：Java初始化、配置与迁移

## 1. 解决的问题

建立可重复构建的Java17应用，避免使用全局临时依赖或手工建表；让配置错误和迁移失败在服务启动时暴露。

## 2. 执行流程

Maven解析pom固定父版本与BOM，编译Java；SpringApplication绑定校验配置、创建Hikari数据源并执行Flyway。N1提交时只有数据库健康查询；现有实现还检查Worker就绪，完整探测链路见模块03，不能只凭进程存活判断可用。

## 3. 真实源码

- `pom.xml`：Spring Boot3.5.16、Java17、JDBC/H2/Flyway及测试依赖。
- `TcpProbeApplication.main`：应用入口及配置扫描。
- `ProbeProperties.isConsistent`：跨字段边界。
- `ApplicationConfig.strictJson`：snake_case与严格反序列化。
- `HealthController.health`：数据库探活。
- `db/migration/V1__create_probe_tables.sql`：父子表、外键、唯一位置、状态约束。

## 4. 核心步骤解析

`@EnableConfigurationProperties`注册不可变record配置；单字段Bean Validation之后，isConsistent检查默认超时不超过最大值、桶容量不小于最大批量、积压不小于批量等关系。SQL将任务终态与finished_at绑定，将目标completed与outcome/耗时绑定；跨行的父子完成关系仍需后续Service事务保证。

实际配置校验的核心：

```java
return defaultTimeoutMs <= maxTimeoutMs && perAddressTimeoutMs <= maxTimeoutMs
        && rateCapacity >= maxBatchSize && maxOutstandingTargets >= maxBatchSize
        && Double.isFinite(rateRefillPerSecond);
```

1. 字段上的@Min/@Max先约束单值，但不能表达两个值的关系。
2. 如果容量小于合法批量，某些合法请求永远不能获得足够令牌，因此要在启动时拒绝。
3. double的无穷大/NaN不能作为有效补充速率，额外检查有限值。
4. SQL状态CHECK只保护单行；完成时的跨行统计必须在Repository事务里完成。把这两层混为一谈会遗漏并发问题。

## 5. 基础知识

Boot BOM管理依赖版本，避免每个库单独猜版本；Flyway保留迁移校验和与执行历史；数据库CHECK管单行、FK管关系、UNIQUE管重复位置；它们都不能替代HTTP校验或跨行汇总逻辑。

## 6. 选择原因

Java17本机可用，Boot3.5.16已从Maven Central确认发布。JdbcTemplate让SQL与事务显式可见，H2文件模式降低启动门槛。第三方HTTP和数据库库不属于题目禁止的现成探测组件。

## 7. 替代方案

JPA减少部分SQL但增加本题不需要的持久化上下文知识；PostgreSQL适合多实例但增加安装依赖；纯内存Map简单但重启即丢数据。当前不为未来需求预建这些能力。

## 8. 异常与并发

迁移失败时Spring启动失败，不能启动一个缺表服务；单H2文件不能供两个JVM同时嵌入打开。后续连接等待在事务外，防止网络超时变成长数据库锁。嵌入数据库操作线程不能被粗暴中断。

## 9. 面试问题

问：为什么已有Bean Validation还写CHECK？答：HTTP之外还有Worker、迁移和人工SQL；数据库约束保护所有写入路径。问：为什么CHECK不直接保证任务完成？答：父任务状态依赖所有子行，普通单行CHECK不能代替完成事务中的汇总。

## 10. 深入追问

问：只验证内存H2够吗？答：不足。BootstrapTest额外用临时文件验证关闭再打开保留数据，后续还需独立JVM验证文件锁和实际应用重启。问：.env会自动加载吗？答：Spring Boot本身不会；Compose加载.env，本地需要显式环境变量或参数。

本阶段实际构建与测试结果见VALIDATION_LOG，不能用本文替代测试报告。
