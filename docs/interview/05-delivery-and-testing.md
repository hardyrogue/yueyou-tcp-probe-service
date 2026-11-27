# 模块05：可复现交付与验证

## 1. 解决的问题

让接收仓库的人按README即可构建、启动和验证，且测试不是只证明Mock行为；给答辩提供可追溯证据。

## 2. 执行流程

Maven verify先执行Surefire单元/进程内集成测试，打包Boot Jar，再由Failsafe启动独立Jar进程，发送真实HTTP、连接本地ServerSocket、验证429和重启；Docker多阶段构建也执行verify，运行镜像只留JRE和Jar。

## 3. 真实文件与函数

`DeliveryAcceptanceIT.packagedServiceSupportsRealTcpRateLimitAndPersistentRestart`、`invalidConfigurationFailsTheActualExecutable`；`TcpProbeApplication.main`两个工具模式；`LocalTools.demoServer/healthy`；Dockerfile、docker-compose.yml、api/probes.http和scripts/smoke.ps1。

## 4. 关键步骤解析

Jar测试使用临时DB_FILE和动态本地端口，避免改用户数据；真实HTTP拿到task_id后轮询。把恢复检查点预置到测试数据库后，新的真实Jar进程必须完成Socket测量。Compose演示目标与服务同一镜像，参数--demo-tcp在创建Spring上下文前分支，不打开数据库；健康检查模式也不竞争H2文件。

TcpProbeApplication.main的实际健康检查分支：

```java
if (args.length==2 && args[0].equals("--check-health")) {
    System.exit(LocalTools.healthy(args[1])?0:1); return;
}
```

1. 检查发生在SpringApplication.run前，因此健康探针不是“再启动一个服务”。
2. LocalTools用JDK HttpClient访问既有/health，并设置连接/请求超时。
3. 正常返回0，失败返回1，让Docker记录真实healthy/unhealthy状态。
4. demo分支同样绕过Spring，仅监听TCP；两种工具都不会与主服务竞争H2文件。

## 5. 基础知识

Spring Boot Jar包含BOOT-INF依赖，不能当普通类目录随意执行；入口工具模式可复用打包。容器localhost是自己，Compose目标应使用服务名。镜像构建验证和实际容器API访问是不同证据，均需如实记录。

## 6. 选择原因

H2让本地无需数据库安装，Maven Wrapper固定构建工具；Docker运行层用JRE及普通用户，不携带编译缓存。独立回环测试不依赖公网DNS和不可控黑洞IP，便于稳定重跑。

## 7. 替代方案

仅MockMvc无法证明最终Jar可执行；依赖公共网站的Smoke不稳定；把宿主机生成Jar直接复制进镜像会使“只装Docker一键启动”依赖预先本地编译。本项目镜像从源码构建。

## 8. 异常问题

子进程设置就绪/测量/退出等待期限，finally清理自己的进程；H2数据只在临时目录/命名卷内。非法配置必须使真实可执行Jar失败，而不是启动后隐式降级。镜像拉取依赖外网，失败不能记为启动成功。

## 9. 面试问题

问：测试通过数等于需求数量吗？答：不等，参数化用例会展开成多项，原文需求和验收规格另有追踪矩阵。问：为何还保留失败记录？答：真实开发中测试发现过H2延迟刷盘问题；如实说明修复比伪造全绿历史更有解释力。

## 10. 深入追问

问：怎么证明恢复不是返回假结果？答：文件/强杀测试的假测量器只验证恢复调度；DeliveryAcceptanceIT则用独立真实Jar连接本地ServerSocket，两个证据明确区分。问：是否已经公开部署？答：当前只做本地交付与验证，未获授权不推送或创建公开仓库。
