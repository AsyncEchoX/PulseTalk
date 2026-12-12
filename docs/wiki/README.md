# 脉语 PulseTalk · Code Wiki

> 面向开发者的代码知识库：说明 PulseTalk 的整体架构、模块职责、关键类与函数、依赖关系、数据模型、通信协议与运行方式。

PulseTalk（脉语）是一套可本地完整运行的分布式即时通信（IM）系统，由 **Spring Cloud 微服务后端** 与 **Vue 3 前端** 组成，覆盖账号鉴权、好友体系、实时消息、离线消息同步、群聊、红包、AI 助手与媒体消息等能力。

---

## 1. 技术栈

| 层次 | 技术 |
| --- | --- |
| 后端语言/框架 | Java 17、Spring Boot 3.5.13、Spring Cloud 2025.0.0、Spring Cloud Alibaba Nacos |
| Web 网关 | Spring Cloud Gateway（WebFlux，响应式） |
| 实时通道 | Netty 4.2（WebSocket，`/ws/netty`） |
| 持久层 | MyBatis-Plus 3.5.12、MySQL 8 |
| 缓存 | Redis 7（String / Hash / Set / ZSet + Lua 脚本） |
| 消息队列 | Kafka 3.7（KRaft 单节点） |
| 数据同步 | Canal 1.1.7（订阅 MySQL binlog → Redis 热数据） |
| 对象存储 | MinIO（私有桶 + 预签名 URL） |
| AI | LangChain4j 1.1.0、通义千问（DashScope OpenAI 兼容接口）、pgvector、MCP |
| 前端 | Vue 3.5、TypeScript 5.7、Vite 6、Pinia、Vue Router 4、Element Plus、SCSS、axios、json-bigint |
| 构建 | Maven 多模块；Vite；Docker / Docker Compose |

---

## 2. 系统架构

```mermaid
flowchart TB
    subgraph Client["客户端"]
        WEB["PulseTalk-Web<br/>Vue 3 + TS + Vite"]
    end

    subgraph Edge["接入层"]
        GW["GateWay :10011(local)/10010(prod)<br/>JWT 鉴权 + 路由 + CORS"]
        WS["RealTimeService Netty :19101(local)/9101<br/>WebSocket /ws/netty"]
    end

    subgraph Services["业务微服务（Nacos 注册）"]
        US["UserService :8104<br/>用户/好友/会话/群聊/媒体签名"]
        OD["OfflineDataService :8101<br/>消息落库/历史/离线/Canal"]
        RP["RedPacketService :8103<br/>红包收发/过期退款"]
        AI["AiService :8105<br/>AI 对话/RAG/工具调用"]
    end

    subgraph Infra["中间件"]
        MYSQL[("MySQL 8")]
        REDIS[("Redis 7")]
        KAFKA[("Kafka 3.7")]
        NACOS[("Nacos")]
        MINIO[("MinIO")]
        PGV[("pgvector")]
        CANAL["Canal"]
    end

    WEB -->|"HTTP /api/**"| GW
    WEB -->|"WebSocket"| WS
    GW --> US
    GW --> OD
    GW --> RP
    GW --> AI
    WS -->|"Feign"| US
    WS -->|"Feign"| AI
    OD -->|"Feign"| US
    OD -->|"Feign"| AI
    RP -->|"Feign"| US
    US --> MYSQL
    US --> REDIS
    US --> KAFKA
    US --> MINIO
    OD --> MYSQL
    OD --> REDIS
    OD --> KAFKA
    OD --> CANAL
    CANAL --> MYSQL
    CANAL --> REDIS
    RP --> MYSQL
    RP --> REDIS
    RP --> KAFKA
    AI --> PGV
    AI --> REDIS
    AI --> MYSQL
    US -.注册/发现.-> NACOS
    WS -.注册/发现.-> NACOS
```

---

## 3. 模块与端口

| 模块 | 本地端口 | 职责 | 详细文档 |
| --- | --- | --- | --- |
| `Common` | — | 公共返回体、错误码、JWT、雪花 ID、DTO、常量、AOP、MyBatis 配置 | [02](02-common-gateway.md) |
| `GateWay` | `10011`（local） / `10010`（prod） | 统一鉴权、路由转发、CORS | [02](02-common-gateway.md) |
| `UserService` | `8104` | 注册登录、JWT 双 Token、好友申请/关系、会话、群聊、MinIO 预签名、内部校验 | [03](03-userservice.md) |
| `RealTimeService` | `8102` + Netty `19101`（local）/`9101` | WebSocket 连接管理、消息收发、实时推送、AI 消息转接 | [04](04-realtime-offline.md) |
| `OfflineDataService` | `8101` | 消息落库、历史/离线消息分页、Canal binlog → Redis | [04](04-realtime-offline.md) |
| `RedPacketService` | `8103` | 红包发送/领取/过期退款（Redis Lua + Kafka） | [05](05-redpacket.md) |
| `AiService` | `8105` | AI 对话（同步/流式）、RAG、工具调用、会话摘要 | [06](06-aiservice.md) |
| `PulseTalk-Web` | `5173` | 前端单页应用 | [07](07-frontend.md) |

---

## 4. 关键设计亮点

1. **JWT 双 Token + Redis 一致性校验**：Access Token 30 分钟、Refresh Token 7 天；网关同时校验 JWT 签名与 Redis 中保存的 token 值，支持单设备登录与撤销。
2. **消息「存推分离」**：WebSocket 收到消息后同时写入 `store-topic`（落库）与 `push-topic`（推送），Kafka 解耦存储与实时通道。
3. **冷热数据合并**：MySQL 存全量；Canal 订阅 `message` 表 INSERT，将最近 7 天消息写入 Redis ZSet；历史/离线查询按真实时间戳合并、去重、排序。
4. **双游标分页**：历史消息使用 `(beforeTime, beforeMessageId)`，解决同秒多消息漏页/重复问题。
5. **红包资金安全**：Redis Lua 原子完成「权限校验 + 幂等 + 弹金额 + 记录」，时间轮（ZSet + 定时扫描 + Kafka）实现 24 小时过期退款，数据库唯一键兜底。
6. **身份防越权**：网关统一鉴权 + `UserIdentityFilter` 校验 body/path 中声明的 `userId/senderId/creatorId/inviterId` 与 Token 主体一致。
7. **大整数精度**：前端用 `json-bigint(storeAsString: true)` 将雪花 ID 解析为字符串，避免 JS Number 精度丢失。
8. **媒体安全**：MinIO 私有桶，短时预签名 URL；读取时校验会话成员与消息引用，防止越权取图。

---

## 5. 文档导航

| 文档 | 内容 |
| --- | --- |
| [01 整体架构](01-architecture.md) | 服务拓扑、请求链路、通信机制、跨服务依赖、技术决策 |
| [02 Common 与 GateWay](02-common-gateway.md) | 公共基础设施与网关鉴权/路由 |
| [03 UserService](03-userservice.md) | 用户、好友、会话、群聊、媒体、内部校验、负载均衡 |
| [04 RealTimeService 与 OfflineDataService](04-realtime-offline.md) | Netty WebSocket 全链路与消息存储/分页/Canal |
| [05 RedPacketService](05-redpacket.md) | 红包算法、Lua 领取、Kafka 事件、过期退款 |
| [06 AiService](06-aiservice.md) | AI 对话、RAG、记忆、工具、监控 |
| [07 前端 PulseTalk-Web](07-frontend.md) | 路由、状态管理、请求层、WebSocket、组件 |
| [08 数据模型](08-data-model.md) | MySQL 表、Redis Key、Kafka Topic、枚举与状态码 |
| [09 接口参考](09-api-reference.md) | HTTP API、WebSocket 协议、内部 Feign 接口 |
| [10 运行与部署](10-run-and-deploy.md) | 环境变量、中间件、启动脚本、测试、Docker |
| [11 开发指南](11-dev-guide.md) | 扩展步骤、编码约定、已知风险与改进点 |

---

## 6. 目录结构

```text
/workspace
├── README.md                     # 项目总览
├── docs/
│   ├── screenshots/              # 界面截图
│   └── wiki/                     # 本 Code Wiki
├── PulseTalk/                    # 后端 Maven 多模块工程
│   ├── pom.xml                   # 父 POM（Java 17 + Spring Boot 3.5）
│   ├── Common/                   # 公共模块
│   ├── GateWay/                  # API 网关
│   ├── UserService/              # 用户服务
│   ├── RealTimeService/          # 实时消息服务
│   ├── OfflineDataService/       # 离线数据服务
│   ├── RedPacketService/         # 红包服务
│   ├── AiService/                # AI 服务
│   ├── docker/                   # MySQL/pgvector 初始化脚本
│   ├── docker-compose-local.yml  # 本地中间件栈
│   ├── docker-compose-service.yml# 服务容器编排
│   ├── .env.local.example        # 环境变量模板
│   ├── start-infrastructure.ps1  # 启动中间件
│   ├── start-backend.ps1         # 编译并启动后端
│   └── stop-backend.ps1          # 停止后端
└── PulseTalk-Web/                # 前端工程
    ├── src/                      # 源码
    ├── docs/                     # 前端专项文档（源码讲解、API 映射、WS 协议）
    ├── vite.config.ts
    └── package.json
```

---

## 7. 快速开始（TL;DR）

```powershell
# 1. 准备环境变量
cd PulseTalk
cp .env.local.example .env.local   # 填入 MySQL/Redis/PG 密码、QWEN_API_KEY 等

# 2. 启动中间件（MySQL 3307 / Redis 16379 / Nacos 8848 / Kafka 19092 / MinIO 19000 / Canal 11112 / pgvector 54328）
.\start-infrastructure.ps1

# 3. 编译并启动 6 个微服务（网关 http://127.0.0.1:10011）
.\start-backend.ps1

# 4. 启动前端（http://127.0.0.1:5173）
cd ..\PulseTalk-Web
npm install
npm run dev
```

演示账号：`demo1@pulsetalk.local` / `Demo123456`（另有 demo2、demo3）。详细步骤见 [10 运行与部署](10-run-and-deploy.md)。

> 说明：本仓库的启动脚本为 Windows PowerShell 脚本；在 Linux/macOS 上可按脚本中的顺序手动执行 `mvn clean package -DskipTests` 与 `java -jar ... --spring.profiles.active=local`。
