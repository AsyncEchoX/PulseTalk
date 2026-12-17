# 脉语（PulseTalk）Windows 11 本地开发环境指南

本文档说明如何在 Windows 11 上完整启动、调试与停止 **脉语（PulseTalk）**（工程名 `PulseTalk`）后端微服务系统。项目整体介绍见同目录 [README.md](README.md)。所有适配均通过 `local` Profile、Docker 中间件与 PowerShell 脚本隔离实现，**不修改**原有 `prod` / `dev` 配置及 Linux Dockerfile。

---

## 一、环境要求

- **操作系统**：Windows 11
- **JDK**：JDK 17（脚本优先使用 `$env:JAVA_HOME\bin\java.exe`）
- **Maven**：Maven 3.9+（项目无 Maven Wrapper）
- **Docker Desktop**：用于运行本地隔离中间件栈（MySQL 8、Redis 7、Nacos 2.3.2、Kafka 3.7.1 KRaft、pgvector、MinIO、Canal 1.1.7）

---

## 二、中间件与端口规划（全隔离端口）

为避免与本机已有 `MySQL80(3306)` 或宿主机自动运行的旧 Docker 容器（`6379`/`9000`/`9092`/`11111`/`9101`/`10010`）发生端口冲突，`local` 默认采用以下全隔离端口（数据持久化使用 Docker 命名卷，避免 Windows NTFS 挂载导致 InnoDB redo log 异常）：

| 中间件 / 服务 | 容器 / 进程名 | 本地隔离端口 | 说明 |
|---|---|---|---|
| MySQL 8.0 | `pulsetalk-mysql` | `127.0.0.1:3307` | 已启用小写表名 (`--lower-case-table-names=1`) 与 ROW binlog，自动导入 `01-schema.sql` |
| Redis 7.2 | `pulsetalk-redis` | `127.0.0.1:16379` | `GateWay`/`UserService`/`RealTimeService`/`OfflineDataService` 用 DB 2；`RedPacketService` 与 `AiService` 用 DB 0 |
| Nacos 2.3.2 | `pulsetalk-nacos` | `8848` / `9848` | 单机模式（关闭鉴权），控制台 `http://127.0.0.1:8848/nacos` |
| Kafka 3.7.1 | `pulsetalk-kafka` | `127.0.0.1:19092` | KRaft 单节点（无需 Zookeeper），`advertised.listeners=PLAINTEXT://127.0.0.1:19092` |
| pgvector (PG16) | `pulsetalk-pgvector` | `127.0.0.1:54328` | 数据库 `dp`，表 `dp_embedding`（1024 维） |
| MinIO | `pulsetalk-minio` | `19000` (API) / `19001` (控制台) | 脚本启动后自动创建 `pulsetalk` 存储桶 |
| Canal 1.1.7 | `pulsetalk-canal` | `127.0.0.1:11112` | 监听 `pulsetalk.*` binlog，同步热消息到 Redis |
| GateWay | 本地 Java 进程 | `127.0.0.1:10011` | 默认 `10011`（避开 `10010` 冲突） |
| RealTimeService | 本地 Java 进程 | HTTP `8102` / Netty WS `19101` | Nacos 自动注册端口 `19101` |

> - 如本机未运行占用标准端口的旧容器，可在 `.env.local` 中将 `REDIS_PORT=6379`、`KAFKA_PORT=9092`、`KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:9092`、`MINIO_API_PORT=9000`、`MINIO_CONSOLE_PORT=9001`、`MINIO_URL=http://127.0.0.1:9000`、`CANAL_PORT=11111`、`GATEWAY_PORT=10010`、`NETTY_PORT=9101` 改回标准端口。
> - 如需复用本机 `MySQL80(3306)`：先在本机 MySQL 导入 `docker/mysql/init/01-schema.sql`，然后修改 `.env.local` 中的 `MYSQL_PORT=3306`、`MYSQL_PASSWORD`。

---

## 三、启动前配置（`.env.local`）

项目根目录已提供 `.env.local.example`（模板）和 `.env.local`（已写入 `.gitignore`）：
- 在启动后端的终端中设置 `DASHSCOPE_API_KEY`，即可让 `AiService` 的聊天、看图和向量检索共用百炼密钥。也可以在后端的 `.env.local` 中填写。若要单独指定 PulseTalk 的密钥，可设置 `QWEN_API_KEY`，非空时优先使用。两项均未设置时，服务可以启动，AI 调用和知识库导入会停用。更改后请重启 `AiService`。
- `BIGMODEL_MCP_ENABLED=false`、`BIGMODEL_API_KEY=placeholder-...`：默认关闭智谱 MCP 联网搜索以免缺少 Key 导致 `AiService` 启动失败；如需启用请填入真实 Key 并设为 `true`。
- `MAIL_USERNAME` / `MAIL_PASSWORD`：发送真实邮箱验证码或 AI 邮件工具前，请替换为你的 QQ 邮箱及 SMTP 授权码。

---

## 四、一键启动与停止（PowerShell）

请在项目根目录 `c:\Users\Lenovo\Downloads\AI\PulseTalk` 下打开 PowerShell 执行：

### 1. 启动本地基础设施（Docker Compose）
```powershell
.\start-infrastructure.ps1
```

### 2. 编译并按依赖顺序启动全部 6 个微服务
启动顺序：`UserService (8104)` → `AiService (8105)` → `OfflineDataService (8101)` → `RealTimeService (8102 / WS 19101)` → `RedPacketService (8103)` → `GateWay (10011)`。
```powershell
.\start-backend.ps1
```
若已编译过、直接启动可跳过打包：
```powershell
.\start-backend.ps1 -SkipBuild
```

### 3. 单独启动/调试某一个微服务
```powershell
.\start-backend.ps1 -Service UserService -SkipBuild
```
或在 IntelliJ IDEA 中运行对应 `*Application` 时，添加参数与环境变量：
- Program Arguments: `--spring.profiles.active=local`
- VM Options: `-Dfile.encoding=UTF-8`
- Environment Variables: 加载 `.env.local`（可使用 IDEA EnvFile 插件）。

### 4. 查看日志
```powershell
Get-Content .\logs\RealTimeService.log -Tail 50 -Wait
```

### 5. 停止服务（仅精准终止本次脚本启动的进程，不误杀其他 Java 进程）
```powershell
.\stop-backend.ps1
# 仅停止单个微服务：
.\stop-backend.ps1 -Service GateWay
# 同时停止本项目 Docker 中间件：
.\stop-backend.ps1 -IncludeInfra
```

---

## 五、本地访问地址清单

- **统一网关（HTTP）**：`http://127.0.0.1:10011`
- **WebSocket（Netty 直连）**：`ws://127.0.0.1:19101/ws/netty`（握手需带 Header `Authorization: <accessToken>`）
- **UserService**：`http://127.0.0.1:8104`
- **AiService**：`http://127.0.0.1:8105`（Actuator Health: `http://127.0.0.1:8105/actuator/health`）
- **OfflineDataService**：`http://127.0.0.1:8101`
- **RealTimeService**：HTTP `8102` / Netty WS `19101`
- **RedPacketService**：`http://127.0.0.1:8103`
- **Nacos 控制台**：`http://127.0.0.1:8848/nacos`
- **MinIO 控制台**：`http://127.0.0.1:19001`
