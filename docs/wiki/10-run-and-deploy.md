# 10 · 运行与部署

本文说明如何在本地启动完整系统，以及容器化部署要点。

---

## 1. 环境变量

后端所有服务通过环境变量注入配置。模板：[.env.local.example](file:///workspace/PulseTalk/.env.local.example)。

| 变量 | 说明 | 本地默认 |
| --- | --- | --- |
| `LOCAL_SERVICE_IP` | 服务向 Nacos 注册的 IP | `127.0.0.1` |
| `GATEWAY_PORT` | 网关端口 | `10011` |
| `NETTY_PORT` | WebSocket 端口（同时作为 Nacos 注册端口） | `19101` |
| `MYSQL_HOST` / `MYSQL_PORT` | MySQL | `127.0.0.1:3307` |
| `MYSQL_DATABASE` | 库名 | `PulseTalk` |
| `MYSQL_USER` / `MYSQL_PASSWORD` | 账号密码 | `root` / 自定义 |
| `REDIS_HOST` / `REDIS_PORT` | Redis | `127.0.0.1:16379` |
| `REDIS_PASSWORD` | Redis 密码 | 自定义 |
| `NACOS_SERVER_ADDR` | Nacos 地址 | `127.0.0.1:8848` |
| `KAFKA_PORT` / `KAFKA_BOOTSTRAP_SERVERS` | Kafka | `19092` |
| `PGVECTOR_HOST` / `PGVECTOR_PORT` | pgvector | `127.0.0.1:54328` |
| `PGVECTOR_DATABASE` / `PGVECTOR_USER` / `PGVECTOR_PASSWORD` | RAG 库 | `dp` / `root` / 自定义 |
| `MINIO_URL` | MinIO API 地址（必须浏览器可达） | `http://127.0.0.1:19000` |
| `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` | MinIO 凭据 | 自定义 |
| `MINIO_API_PORT` / `MINIO_CONSOLE_PORT` | 控制台端口 | `19000` / `19001` |
| `CANAL_ENABLED` / `CANAL_HOST` / `CANAL_PORT` | Canal | `true` / `127.0.0.1` / `11112` |
| `CANAL_DESTINATION` / `CANAL_USER` / `CANAL_PASSWORD` | Canal 订阅 | `example` / `canal` / `canal` |
| `QWEN_API_KEY` | 通义千问 Key | 必填（否则 AI 不可用） |
| `QWEN_CHAT_MODEL` / `QWEN_BASE_URL` | 模型名/端点 | `qwen4-max` / DashScope 兼容端点 |
| `BIGMODEL_API_KEY` / `BIGMODEL_MCP_ENABLED` | 智谱 MCP | 空 / `false` |
| `RAG_DOCS_PATH` | 知识库目录 | `AiService/src/main/resources/docs` |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` | SMTP | QQ 邮箱 |

> `MINIO_ACCESS_KEY/MINIO_SECRET_KEY` 需要同时被 `docker-compose-local.yml`（创建 MinIO）与后端读取，否则预签名 URL 签名不匹配。

---

## 2. 中间件栈

[docker-compose-local.yml](file:///workspace/PulseTalk/docker-compose-local.yml)，项目名 `pulsetalk-local`：

| 服务 | 镜像 | 宿主端口 | 说明 |
| --- | --- | --- | --- |
| MySQL | `mysql:8.0` | `3307` | `lower-case-table-names=1`、ROW binlog、`server-id=1`；初始化脚本自动建表 |
| Redis | `redis:7.2-alpine` | `16379` | `requirepass` + AOF |
| Nacos | `nacos/nacos-server:v2.3.2` | `8848`/`9848`/`9849` | standalone，关闭鉴权 |
| Kafka | `apache/kafka:3.7.1` | `19092` | KRaft 单节点，自动建 Topic，3 分区 |
| pgvector | `pgvector/pgvector:pg16` | `54328` | 库 `dp` |
| MinIO | `minio/minio:latest` | `19000`/`19001` | 控制台 19001 |
| Canal | `canal/canal-server:v1.1.7` | `11112`→`11111` | 过滤 `pulsetalk\..*` |

启动/停止：

```powershell
# Windows
.\start-infrastructure.ps1
docker compose --env-file .env.local -f docker-compose-local.yml stop
```

```bash
# Linux / macOS
cp .env.local.example .env.local   # 编辑密码
docker compose --env-file .env.local -f docker-compose-local.yml up -d
docker compose --env-file .env.local -f docker-compose-local.yml down
```

首次启动 MySQL 会自动执行 [01-schema.sql](file:///workspace/PulseTalk/docker/mysql/init/01-schema.sql)（建库建表 + AI 用户 + canal 账号）。

> 注意：`01-schema.sql` 建库名为 `PulseTalk`，Compose 中 MySQL 已设置 `lower-case-table-names=1`，因此 Canal 订阅 `pulsetalk.message` 可正常工作。

---

## 3. 启动后端

### 3.1 Windows 一键脚本

[start-backend.ps1](file:///workspace/PulseTalk/start-backend.ps1)：

1. 读取 `.env.local`，设置为当前进程环境变量。
2. 定位 `java`（优先 `JAVA_HOME`）与 `mvn`（优先 `MAVEN_HOME`）。
3. `mvn clean package -DskipTests`（可用 `-SkipBuild` 跳过）。
4. 按依赖顺序启动：

| 顺序 | 服务 | 端口 | JAR |
| --- | --- | --- | --- |
| 1 | UserService | 8104 | `UserService/target/UserService-0.0.1-SNAPSHOT.jar` |
| 2 | AiService | 8105 | `AiService/target/AiService-0.0.1-SNAPSHOT.jar` |
| 3 | OfflineDataService | 8101 | `OfflineDataService/target/...jar` |
| 4 | RealTimeService | 8102 + 19101 | `RealTimeService/target/...jar` |
| 5 | RedPacketService | 8103 | `RedPacketService/target/...jar` |
| 6 | GateWay | 10011 | `GateWay/target/GateWay-0.0.1-SNAPSHOT.jar` |

5. 每个服务等待端口监听（最长 90s）；PID 记录到 `.local-pids.json`；日志写 `logs/{Service}.log` 与 `.err.log`。
6. 启动前会检查端口占用与已有受管进程，避免重复启动。

参数：

```powershell
.\start-backend.ps1                      # 全部服务
.\start-backend.ps1 -Service GateWay     # 只启动网关
.\start-backend.ps1 -SkipBuild           # 不重新编译
.\stop-backend.ps1                       # 停止全部
.\stop-backend.ps1 -IncludeInfra         # 同时停中间件
```

### 3.2 Linux / macOS 手动启动

```bash
cd PulseTalk
set -a; source .env.local; set +a
mvn clean package -DskipTests

java -jar UserService/target/UserService-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
java -jar AiService/target/AiService-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
java -jar OfflineDataService/target/OfflineDataService-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
java -jar RealTimeService/target/RealTimeService-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
java -jar RedPacketService/target/RedPacketService-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
java -jar GateWay/target/GateWay-0.0.1-SNAPSHOT.jar --spring.profiles.active=local &
```

镜像中 JVM 参数参考脚本：`-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -Xms256m -Xmx512m`。

### 3.3 启动顺序与依赖

- 必须先启动 Nacos 与 MySQL/Redis/Kafka，否则服务注册/连接失败。
- `UserService` 先启动，便于其他服务 Feign 调用。
- `GateWay` 最后启动，确保后端路由目标已在 Nacos 注册。
- `OfflineDataService` 的 Canal 客户端在启动时连接 Canal；Canal 需先于该服务就绪（Compose 中已声明依赖 MySQL 健康）。

---

## 4. 启动前端

```bash
cd PulseTalk-Web
npm install
npm run dev        # http://127.0.0.1:5173
```

- `/api` 由 Vite 代理到 `VITE_API_PROXY_TARGET`（默认网关 `10011`）。
- WebSocket 首次连接使用登录返回的 `nettyUri`；失败回退 `VITE_WS_FALLBACK_URL`。
- 生产构建：`npm run build`，产物在 `dist/`，需将 `/api` 反向代理到网关，并保证 WS 可直连 Netty 端口。

演示账号：

| 账号 | 密码 |
| --- | --- |
| `demo1@pulsetalk.local` | `Demo123456` |
| `demo2@pulsetalk.local` | `Demo123456` |
| `demo3@pulsetalk.local` | `Demo123456` |

> sessionStorage 隔离使得同一浏览器两个标签页可分别登录 demo1/demo2。

---

## 5. 容器化部署

[docker-compose-service.yml](file:///workspace/PulseTalk/docker-compose-service.yml)：

| 服务 | 容器名 | 端口 | 内存限制 | 备注 |
| --- | --- | --- | --- | --- |
| AiService | `AiService` | 8105 | 1024M（Xmx768m） | 挂载 `ai_docs:/data/docs`，RAG 文档可写 |
| GateWay | `GateWay` | 10010 | 1024M | prod profile 默认 10010 |
| OfflineDataService | `OfflineDataService` | 8101 | 512M | |
| RealTimeService | `RealTimeService` | 8102 + 9101 | 1024M | Netty 端口需对外 |
| RedPacketService | `RedPacketService` | 8103 | 1024M | |
| UserService | `UserService` | 8104 | 1024M | |

每个模块根目录有对应 `Dockerfile`。

关键点：

1. 服务容器使用 `prod` profile；`prod` 配置中含有**硬编码的外部中间件地址与明文凭据**，部署前必须替换为环境变量或配置中心（见 [11 开发指南](11-dev-guide.md#7-安全与已知风险)）。
2. `extra_hosts: host.docker.internal:host-gateway` 用于访问宿主机中间件；若中间件也在 Docker 网络中，应改用服务名。
3. `RealTimeService` 的 Nacos 注册端口为 `9101`，与容器映射保持一致。
4. MinIO 的 `MINIO_URL` 必须是**客户端浏览器**可访问的地址，不能填容器内网地址，否则预签名 URL 打不开。
5. AI 服务把 `/data/docs` 作为知识库目录；`insert` 接口会写该卷。

---

## 6. 验证清单

启动完成后按顺序检查：

| 检查项 | 方法 | 期望 |
| --- | --- | --- |
| Nacos 注册 | `http://127.0.0.1:8848/nacos` → 服务列表 | 6 个服务全部在线 |
| 网关连通 | `curl http://127.0.0.1:10011/api/user/login/password -X POST -H 'Content-Type: application/json' -d '{"email":"demo1@pulsetalk.local","password":"Demo123456"}'` | `code=200` 且返回双 Token |
| 表结构 | `SHOW TABLES;` | 10 张业务表 |
| Kafka Topic | `kafka-topics.sh --bootstrap-server localhost:19092 --list` | 含 `store-topic`、`push-topic` 等 |
| Canal | `docker logs pulsetalk-canal` | 无持续报错；发消息后 Redis `session:{id}` 有数据 |
| 前端 | 打开 5173 登录 | 能建立 WS（状态 connected） |
| AI | 与「脉语 AI 助手」发消息 | 返回回答（检查 `QWEN_API_KEY`） |
| 红包 | 单聊发红包并领取 | 余额变化、领取记录生成 |

---

## 7. 常见问题

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 服务启动报 `No spring.config.import` / Nacos 连接失败 | Nacos 未就绪或地址错误 | 等 Nacos healthy 后重启服务 |
| 网关 401 循环 | 网关与 UserService 的 Redis DB/密码不一致 | 统一为 DB 2 与相同密码 |
| 登录成功但 WS 立即断开 | Redis 中 Token 已被新登录覆盖；或 Netty 端口不可达 | 重新登录；检查 `NETTY_PORT` 与防火墙 |
| 图片 403/无法显示 | 预签名 URL 基于 `MINIO_URL` 生成，浏览器访问不到 | 将 `MINIO_URL` 改为公网/宿主地址 |
| 历史消息缺最近几条 | Canal 尚未消费到 binlog（正常 1–2 秒延迟） | 前端已对图片做退避重试；刷新即可 |
| 群聊消息只有自己收到 | `push-topic` 消费者组导致消息被其他实例消费 | 多实例部署时每实例使用独立 groupId |
| AI 报 401/超时 | `QWEN_API_KEY` 为空或网络不通 | 配置 Key；检查 110s 超时与网关 60s 响应超时 |
| 红包领取「暂时无法领取」 | Redis 无痕迹但 DB 未领完（异常路径） | 检查 Redis 是否被清空/DB 与 Redis 不一致 |
| MySQL 初始化脚本未执行 | 数据卷已存在 | `docker compose down -v` 后重新启动（会清空数据） |
