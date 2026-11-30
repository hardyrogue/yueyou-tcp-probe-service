# 作业交付说明

本次交付对应《悦游-试题.pdf》的“简易 TCP 连接探测服务”，采用 Java 17 实现。功能为 HTTP 提交单目标/批量任务、后台 TCP 连接探测、持久化结果查询及简单限流。完整需求、启动方法和已知限制见根目录 README.md。

## GitHub 仓库

仓库链接：[hardyrogue/yueyou-tcp-probe-service](https://github.com/hardyrogue/yueyou-tcp-probe-service)。用户已授权创建、推送并改为公开，默认分支为 `codex/tcp-probe-service`，保留完整分阶段提交历史。

无需登录即可获取源码：

```bash
git clone https://github.com/hardyrogue/yueyou-tcp-probe-service.git
cd yueyou-tcp-probe-service
```

Git 仓库提供源码和构建文件；下文的预构建 JAR、Git bundle 及校验清单是压缩包附件，不进入源码仓库。

## 压缩包内容

解压后进入 `tcp-probe-service/`。源码和构建文件直接位于该目录，另附以下交付产物：

| 路径 | 内容 |
| --- | --- |
| `README.md` | 项目介绍、Docker/本地启动、API、配置和限制 |
| `src/`、`pom.xml`、`mvnw*`、`.mvn/` | 完整 Java 源码、测试、迁移 SQL 和 Maven Wrapper |
| `Dockerfile`、`docker-compose.yml`、`.env.example` | 容器构建、运行和配置示例 |
| `api/probes.http`、`scripts/smoke.ps1` | API 调试文件和真实 HTTP/TCP 验证脚本 |
| `docs/` | 需求、设计、测试记录、开发计划和答辩学习资料 |
| `runtime/tcp-probe-service.jar` | 本次验证后的可执行 JAR；需要 Java 17，不需要另装 Maven |
| `history/tcp-probe-service.bundle` | 完整分阶段 Git 提交历史；不包含本机 Git 配置和凭据 |
| `verification/TEST_RESULTS.md` | 本次实际测试统计、源码提交 ID、JAR 校验值和解压运行验证记录 |
| `SHA256SUMS.txt` | 包内文件的 SHA-256 校验清单；清单自身不参与计算 |

压缩包不包含 `.env`、本机 Maven 缓存、IDE 配置、数据库、运行日志、上传文件和虚拟环境。运行不需要 API Key。JAR 已包含运行依赖；从源码构建或首次 Docker 构建仍需要下载相应依赖/镜像。

## 直接运行随包 JAR

在解压后的 `tcp-probe-service/` 中，用 Java 17 执行：

```bash
java -jar runtime/tcp-probe-service.jar
```

另一个终端启动可连接的本地演示目标：

```bash
java -jar runtime/tcp-probe-service.jar --demo-tcp 9001
```

再打开第三个 PowerShell 终端，在同一目录执行：

```powershell
.\scripts\smoke.ps1 -BaseUrl http://localhost:8080 -TargetHost localhost -TargetPort 9001
```

脚本检查健康状态、提交任务并轮询，成功时输出 `Smoke passed`。这是一项后端作业，浏览器访问 `http://localhost:8080/health` 会看到 JSON 响应。手动调试可使用 `api/probes.http`，本地 JAR 模式须把 `targetHost` 改为 `localhost`。

如果 8080 已被占用，可用 `java -jar runtime/tcp-probe-service.jar --server.port=18080`，同时把验证脚本的 BaseUrl 改为 `http://localhost:18080`。Windows 如未配置 Java PATH，可用 `& "$env:JAVA_HOME\bin\java.exe"` 替换命令中的 `java`。

## 从源码或 Docker 运行

源码测试与打包：Windows 执行 `.\mvnw.cmd verify`，Linux/macOS 执行 `./mvnw verify`。如果解压工具未保留权限，先执行 `chmod +x mvnw`。完整测试包含启动独立 Java 进程和本地 HTTP/TCP 监听，需要允许本地回环网络。

容器运行：

```bash
docker compose --profile demo up --build -d
```

容器演示目标使用 `tcp-demo:9001`，验证脚本传入 `-TargetHost tcp-demo`。Compose 从源码构建并执行测试，不使用 `runtime/` 中的预构建 JAR。

## 恢复 Git 历史

在解压后的项目根目录执行，生成一个包含提交历史的新目录：

```bash
git clone history/tcp-probe-service.bundle ../tcp-probe-service-git
git -C ../tcp-probe-service-git fsck --full
git -C ../tcp-probe-service-git log --oneline
```

源码分支为 `codex/tcp-probe-service`。历史保留原始录音题分析和后续更换试题的真实过程，当前交付功能以 TCP 探测题为准。恢复后的源码仓库不包含额外随包的 `runtime/`、`history/` 和 `verification/` 产物。

## 提交边界

原题要求提交 Git 仓库链接，可直接提交本文中的公开 GitHub 地址，并按需附上作业压缩包。阅卷者无需单独授权即可查看和克隆。仓库在最初创建时为私有，后已按用户明确要求改为公开；较早压缩包中的私有说明仅代表打包当时状态，最新源码与交付说明以仓库为准。完整运行和验证方法见 README.md。
