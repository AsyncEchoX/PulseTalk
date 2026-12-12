# 脉语（PulseTalk）

> **项目类型**：分布式即时通信系统
>
> **英文描述**：PulseTalk - A Distributed Instant Messaging System
>
> **项目介绍**：脉语（PulseTalk）—— 基于 Spring Cloud + Netty 的分布式即时通信系统，提供用户管理、好友关系、会话管理、实时消息通信等功能，并通过消息队列、缓存及分布式通信机制提升系统的处理能力和可扩展性。

本仓库（工程名 `PulseTalk`）是脉语（PulseTalk）的后端，采用 Maven 多模块的 Spring Cloud 微服务架构。配套的 Web 客户端位于同级目录 `PulseTalk-Web`，Windows 本地开发环境的搭建与启动说明见 [README-WINDOWS.md](README-WINDOWS.md)。

---

## 一、技术栈

以下内容均以各模块 `pom.xml` 与源码为准：

| 分类 | 技术 | 用途 |
|---|---|---|
| 语言与框架 | Java 17、Spring Boot 3.5.13 | 各微服务的基础框架 |
| 微服务 | Spring Cloud 2025.0.0、Spring Cloud Alibaba（Nacos Discovery） | 服务注册与发现 |
| 网关 | Spring Cloud Gateway（WebFlux）+ LoadBalancer | 统一入口、路由转发、JWT 鉴权过滤 |
| 服务调用 | OpenFeign、Resilience4j（RedPacketService） | 服务间 HTTP 调用与熔断降级 |
| 持久化 | MySQL 8、MyBatis-Plus 3.5.12 | 业务数据持久化 |
| 缓存 | Redis（Spring Data Redis） | Token、热数据消息、红包状态、分布式调度锁等 |
| 消息队列 | Kafka（Spring Kafka） | 消息推送与持久化的异步解耦、系统通知、红包与好友申请事件 |
| 实时通信 | Netty（WebSocket） | 客户端长连接与实时消息推送 |
| 数据同步 | Canal | 监听 MySQL binlog，把新消息同步进 Redis 热数据 |
| 分布式调度 | ShedLock（Redis Provider） | 集群下定时任务只在一个实例上执行 |
| 鉴权 | JJWT 0.11.5 | Access-Token / Refresh-Token 双 Token |
| 对象存储 | MinIO | 头像、聊天图片上传（预签名 URL） |
| AI 能力 | LangChain4j、DashScope、pgvector、MCP | AI 助手对话、RAG 知识库、会话总结 |
| 监控 | Spring Boot Actuator、Micrometer Prometheus（AiService） | AI 服务指标采集 |
| 工具 | Lombok、Hutool | 通用工具 |
| 部署 | Docker、Docker Compose | 各服务 `Dockerfile` 与 `docker-compose-service.yml` |

> 本项目**未使用** Zookeeper、Redisson。

---

## 二、模块划分

| 模块 | 职责 |
|---|---|
| `Common` | 公共模块：统一响应 `BaseResponse` / `ResultUtils`、错误码、全局异常处理、常量（Kafka Topic、Redis Key 前缀等）、雪花 ID、日志切面 |
| `GateWay` | API 网关：`/api/**` 路由转发；`AuthorizeFilter` 校验 JWT |
| `UserService` | 用户管理、好友关系、好友申请、群聊、会话元信息、Netty 节点分配、文件上传签名 |
| `RealTimeService` | Netty WebSocket 服务：连接鉴权、心跳、消息接收、通过 Kafka 消费并推送消息与系统通知 |
| `OfflineDataService` | 消息持久化、历史消息与离线消息查询、Canal 热数据同步、会话总结 |
| `RedPacketService` | 红包发送、领取、详情查询、过期退款 |
| `AiService` | 脉语 AI 助手：对话、RAG 知识库、会话总结 |

---

## 三、核心业务模块

1. **用户管理**：邮箱 + 密码注册与登录，双 Token 鉴权（Redis 前缀 `access:token:` / `refresh:token:`），Token 刷新与注销，头像上传。注册时初始化账户余额，并自动创建与 AI 助手的会话。
2. **好友关系**：好友列表、好友详情、用户搜索、删除好友、拉黑与解除拉黑。
3. **好友申请**：发送申请、申请列表、未读数量、同意/拒绝；申请创建与过期通过 Kafka 事件驱动，并由 ShedLock 保护的定时任务处理过期。
4. **会话管理**：单聊、群聊（创建与邀请）、AI 机器人三种会话类型（`SessionTypeConstant`），查询用户会话、会话成员与成员昵称。
5. **实时消息通信**：客户端连接 `RealTimeService` 的 Netty WebSocket（路径 `/ws/netty`），在握手阶段校验 JWT；纯文本 `ping` / `pong` 心跳，并配置 `IdleStateHandler` 空闲检测。
6. **消息持久化**：`OfflineDataService` 消费 Kafka `store-topic`，把消息写入 MySQL。
7. **消息推送**：`RealTimeService` 消费 Kafka `push-topic`，按会话类型把消息推送给单聊双方、群成员或 AI 会话用户；系统通知（好友申请、新会话、群邀请等）走 `system-notification-topic`。
8. **红包业务**：普通红包（均分）与拼手气红包（随机），单聊只能发普通红包；领取通过 Redis Lua 脚本原子执行，过期红包由调度任务和 Kafka 事件退款。
9. **在线状态管理**：每个 Netty 节点用 `ChannelManager` 维护 `userId ↔ Channel` 映射，握手鉴权成功时注册、连接断开时移除；推送时找不到 Channel 即视为离线，客户端重新登录后用 `offlineTime` 拉取离线消息。
10. **分布式通信与消息路由**：`RealTimeService` 注册到 Nacos，`UserService` 通过 `DiscoveryClient` 获取所有 Netty 实例，按用户 ID 做一致性哈希（`ConsistentHash` / `UrlHashLoadBalancer`）选定节点，登录时返回 `nettyUri`。

---

## 四、核心技术亮点

以下每一项都能在源码中找到对应实现：

- **Netty WebSocket 长连接**：`NettyService` 组装 HTTP 编解码、`WebSocketServerProtocolHandler`、`IdleStateHandler` 以及自定义的鉴权与业务处理器（`WebSocketAuthHeader`、`WebSocketHandel`）。
- **一致性哈希分配 Netty 节点**：基于 Nacos 服务发现的实例列表构建哈希环，同一用户稳定落到同一 Netty 节点。
- **推送与持久化职责分离**：`WebSocketHandel` 收到消息后，分别发到 Kafka `push-topic`（实时推送，以 `sessionId` 为 Key 保证同一会话内有序）和 `store-topic`（落库），两条链路互不阻塞。
- **消息冷热数据分离**：Canal 监听 MySQL binlog，把新消息写入 Redis ZSet（Key 前缀 `session:`，score 为消息时间），只保留最近 7 天；查询历史时先查 Redis 热数据，不足部分再查 MySQL 冷数据。
- **红包领取 Redis Lua 原子操作**：`RedisConfig` 中的 Lua 脚本在一次原子执行内完成领取资格校验、防重复领取、红包状态判断与金额出队（`LPOP`）。
- **分布式定时任务互斥**：红包过期与好友申请过期调度使用 `@SchedulerLock`（ShedLock + Redis）。
- **服务间调用与容错**：OpenFeign 调用 `UserService` / `AiService`，RedPacketService 为 `UserServiceClient` 配置了 `fallbackFactory`。
- **雪花 ID**：消息、会话等主键使用雪花算法生成。

---

## 五、消息流转

```mermaid
flowchart LR
    C["客户端"] -- "WebSocket" --> RT["RealTimeService (Netty)"]
    RT -- "push-topic" --> K[("Kafka")]
    RT -- "store-topic" --> K
    K -- "push-topic" --> RT2["RealTimeService 消费者"]
    RT2 -- "WebSocket 推送" --> C2["接收方客户端"]
    K -- "store-topic" --> OD["OfflineDataService"]
    OD --> DB[("MySQL")]
    DB -- "binlog / Canal" --> OD2["CanalClient"]
    OD2 --> R[("Redis 热数据 7 天")]
```

---

## 六、快速开始

- **Windows 本地开发**：按 [README-WINDOWS.md](README-WINDOWS.md) 执行 `start-infrastructure.ps1`（Docker 中间件）与 `start-backend.ps1`（6 个微服务）。
- **容器化部署**：各服务目录下提供 `Dockerfile`，编排文件为 `docker-compose-service.yml`。
- **Web 客户端**：见 `../PulseTalk-Web/README.md`。

---

## 七、说明

- Java 包名与 Maven `groupId` 保留了历史命名 `com.shanyangcode`，修改它会牵动全部源码、Mapper XML 与构建配置，属于独立的重构工作，与业务功能无关。
- 项目品牌已统一更名为「脉语（PulseTalk）」。工程目录名 `PulseTalk` / `PulseTalk-Web`、Maven `artifactId`、数据库名、Docker 容器与网络名、Kafka 消费组、MinIO 桶名、WebSocket 子协议 `pulsetalk` 等属于技术标识符，为兼容性保留，不作为品牌展示。
