# 01 · 整体架构

本文从系统边界、服务拓扑、请求链路、通信机制与依赖关系五个维度描述 PulseTalk 的整体设计。

---

## 1. 系统上下文

PulseTalk 是一个前后端分离的即时通信系统：

- **客户端**：`PulseTalk-Web`（Vue 3 SPA），浏览器内同时使用 HTTP 与 WebSocket。
- **接入层**：
  - `GateWay`：所有 `/api/**` HTTP 请求的统一入口，负责 JWT 鉴权、跨域与路由。
  - `RealTimeService` 内嵌 Netty：WebSocket 长连接入口（`/ws/netty`），不走网关。
- **业务服务**：`UserService`、`OfflineDataService`、`RedPacketService`、`AiService`，通过 Nacos 注册发现，网关按路径负载均衡转发。
- **基础设施**：MySQL（业务数据）、Redis（Token/缓存/热消息/红包状态）、Kafka（消息与事件总线）、MinIO（头像与图片）、pgvector（RAG 向量库）、Canal（binlog 同步）。

```mermaid
flowchart LR
    U["浏览器"] -->|"HTTP"| GW["GateWay"]
    U -->|"WebSocket"| RT["RealTimeService"]
    GW --> US["UserService"]
    GW --> OD["OfflineDataService"]
    GW --> RP["RedPacketService"]
    GW --> AI["AiService"]
    RT --> US
    RT --> AI
    OD --> US
    OD --> AI
    RP --> US
```

---

## 2. 部署视图

### 2.1 本地开发（local profile）

| 组件 | 地址 | 说明 |
| --- | --- | --- |
| GateWay | `http://127.0.0.1:10011` | `GATEWAY_PORT` 可覆盖，避开默认 10010 |
| UserService | `http://127.0.0.1:8104` | |
| AiService | `http://127.0.0.1:8105` | 暴露 `/actuator/health`、`/actuator/prometheus` |
| OfflineDataService | `http://127.0.0.1:8101` | |
| RealTimeService | HTTP `8102` + Netty WS `19101` | 向 Nacos 注册端口为 `19101`，前端据此拼接 WS 地址 |
| RedPacketService | `http://127.0.0.1:8103` | |
| 前端 | `http://127.0.0.1:5173` | Vite 将 `/api` 代理到 `10011` |

中间件端口见 [10 运行与部署](10-run-and-deploy.md#2-中间件栈)。

### 2.2 容器编排

`PulseTalk/docker-compose-service.yml` 为服务容器编排：容器内使用 `prod` profile（`SPRING_PROFILES_ACTIVE=prod`），并通过 `host.docker.internal:host-gateway` 访问宿主机上的 MySQL/Redis/Nacos/pgvector。各服务 Dockerfile 位于模块根目录。

---

## 3. 核心请求链路

### 3.1 HTTP 请求（以登录为例）

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant G as GateWay
    participant U as UserService
    participant R as Redis
    B->>G: POST /api/user/login/password
    Note over G: 白名单精确匹配，直接放行
    G->>U: lb://UserService
    U->>U: 校验邮箱/密码(MD5+salt)
    U->>R: SET access:token:{uid} / refresh:token:{uid}
    U-->>B: accessToken + refreshToken + nettyUri + offlineTime
```

后续请求携带 `Access-Token` / `Refresh-Token` 头，网关校验通过后转发；服务内 `UserIdentityFilter` 再校验「Token 主体」与请求声明的用户 ID 是否一致。

### 3.2 实时消息链路（单聊）

```mermaid
sequenceDiagram
    participant A as 发送方
    participant N as Netty(RealTimeService)
    participant K as Kafka
    participant O as OfflineDataService
    participant C as Canal
    participant R as Redis
    participant B as 接收方
    A->>N: WS 文本帧 MessageRequest
    N->>N: 鉴权 userId + 生成雪花 messageId
    N->>K: store-topic
    N->>K: push-topic(key=sessionId)
    K->>O: 消费 store-topic
    O->>O: 落库 MySQL(主键去重)
    C->>C: 订阅 message INSERT
    C->>R: ZADD session:{sessionId}
    K->>N: 消费 push-topic
    N->>B: ChannelManager 找到 Channel 推送
    N->>A: 同时回推给发送方
```

关键点：

- **存储只发生一次**：`store-topic` 由 `OfflineDataService` 唯一消费组消费，避免多实例重复入库；消息主键 `messageId` 本身提供幂等。
- **推送按会话类型分发**：单聊推送给发送者与接收者；群聊从 `UserService` 拉取成员列表逐一推送；AI 会话调用 `AiService` 生成回复后推送并落库。
- **离线判定**：推送时 `ChannelManager` 查不到 Channel 即视为离线；连接断开时把离线时间写入 Redis `user:offline:{userId}`，下次登录返回给前端拉取离线消息。

### 3.3 历史消息与冷热数据

```mermaid
flowchart TB
    Q["查询历史消息<br/>(sessionId, beforeTime, beforeMessageId, limit)"] --> H{"beforeTime 是否在<br/>最近 7 天?"}
    H -->|是| R["Redis ZSet<br/>session:{sessionId}"]
    H -->|否| M["MySQL message 表"]
    R --> C["按消息ID去重合并"]
    M --> C
    C --> S["按真实时间戳排序 + 消息ID兜底"]
    S --> L["截断 limit"]
```

- Redis 热数据：`session:{sessionId}` ZSet，score 为 `created_time` 毫秒时间戳，保留 7 天。
- MySQL 冷数据：`message` 表全量。
- 历史分页 SQL 条件：`created_time < ? OR (created_time = ? AND message_id < ?)`，保证同秒多条消息不丢不重。

### 3.4 红包链路

```mermaid
sequenceDiagram
    participant S as 发送方
    participant RP as RedPacketService
    participant R as Redis
    participant K as Kafka
    participant DB as MySQL
    S->>RP: POST /api/chat/redPacket/send
    RP->>DB: 扣余额 + 红包记录
    RP->>R: 写 grant → allow → pool(预分配金额)
    RP->>K: 红包消息 store-topic + push-topic
    RP->>K: redpacket-creation-topic(注册过期)
    K->>RP: DelayTaskEnqueuer → ZADD redpacket-expire-zset
    Note over RP: 领取时执行 Lua（权限/幂等/取钱/记录）
    RP->>K: topic-redpacket-receive / completed
    K->>RP: 异步落库 + 加余额 + 状态 CAS
    Note over RP: 过期调度器每秒扫描 ZSet → redpacket-expiration-topic → 退款
```

---

## 4. 通信机制

| 机制 | 使用方 | 说明 |
| --- | --- | --- |
| HTTP REST | 前端 → GateWay → 各服务 | 统一 `BaseResponse{code,data,message}` |
| OpenFeign | RealTimeService / OfflineDataService / RedPacketService | 按 Nacos 服务名调用 UserService、AiService |
| WebSocket | 前端 ↔ RealTimeService | 子协议 `pulsetalk` + `auth.<JWT>` 完成握手鉴权 |
| Kafka | 消息/事件总线 | 见 [08 数据模型](08-data-model.md#3-kafka-topic-清单) |
| Redis Pub/Sub | 未使用 | 本项目的跨实例推送依赖 Netty 连接所在节点 + Kafka 广播到所有 RealTimeService 实例 |
| Canal | MySQL binlog → Redis | 只订阅 `pulsetalk.message` 的 INSERT |

> 注意：`push-topic` 的消费者组为 `pulse-talk-push-group-0`，每个 RealTimeService 实例都会收到同一条消息（不同 group 语义取决于部署方式）；因此在多实例部署时，非目标用户所在节点会因找不到 Channel 而跳过。

---

## 5. 跨服务依赖矩阵

| 调用方 | 被调用方 | 用途 | 入口 |
| --- | --- | --- | --- |
| GateWay | 所有服务 | 路由转发 | `application-local.yml` routes |
| RealTimeService | UserService | 群聊成员列表 | `GET /api/user/get/receivers` |
| RealTimeService | AiService | AI 同步对话 | `POST /api/ai/chat` |
| OfflineDataService | UserService | 用户会话列表、会话昵称 | `GET /api/user/get/sessions`、`/get/nickname` |
| OfflineDataService | AiService | 会话摘要 | `GET /api/ai/summary` |
| RedPacketService | UserService | 用户状态、群成员、单聊好友校验、批量用户信息 | `/api/internal/**` |
| 前端 | GateWay | 全部 HTTP | — |
| 前端 | RealTimeService | WebSocket | `/ws/netty` |

---

## 6. 关键技术决策

### 6.1 为什么消息要「存推分离」

- 实时推送要求低延迟，消息持久化要求可靠，两者目标不同。
- 通过 `store-topic` 与 `push-topic` 两个 Topic 解耦：存储失败不影响在线用户收到消息；推送节点宕机不影响落库。
- 代价是前端可能先收到推送、后能查到历史消息（图片签名接口对此做了重试等待）。

### 6.2 为什么用 Canal 同步 Redis

- 离线/历史查询需要「最近 7 天热数据 + 全量冷数据」。
- 由 binlog 驱动写入 Redis，避免应用层双写不一致；Canal 异常时 `CanalClient` 有回滚 + 指数退避重试。

### 6.3 为什么红包用 Redis Lua

- 「查权限 → 判重 → 取金额 → 记录」若分多条命令执行，存在并发超发与重复领取窗口。
- Lua 在 Redis 单线程内原子执行；金额池、领取记录、终态墓碑、授权信息分别用 List/Hash/String/Hash/Set 表达。
- 数据库 `red_packet_receive` 的 `uk_packet_receiver` 唯一键作为最终兜底。

### 6.4 一致性与幂等

| 场景 | 幂等手段 |
| --- | --- |
| 消息落库 | `messageId` 主键（雪花 ID），重复消费直接冲突 |
| 消息展示 | 前端用 `messageId` / `clientMessageId + senderId` 去重 |
| 红包领取 | Lua 中 `HEXISTS records userId` + DB 唯一键 |
| 红包终态 | `UPDATE ... WHERE status = 未领完` CAS |
| 好友申请过期 | 消费者只更新 UNREAD/READ → EXPIRED |
| 定时任务多实例 | ShedLock（Redis 锁） |

---

## 7. Profile 与配置

各服务均有 `application.yml`（基础配置，`spring.profiles.active: prod`）与 `application-{local,dev,prod}.yml`。

本地开发统一使用 `local` profile：

- 数据源、Redis、Kafka、Nacos 地址全部来自环境变量（`.env.local`）。
- 网关端口 `GATEWAY_PORT`、Netty 端口 `NETTY_PORT` 可覆盖。
- AI 相关密钥来自 `QWEN_API_KEY` 等环境变量。

环境变量完整清单见 [10 运行与部署](10-run-and-deploy.md#1-环境变量)。

---

## 8. 阅读建议

- 想理解「一条消息如何从 A 到 B」：先读 [04](04-realtime-offline.md)，再读 [07](07-frontend.md) 的 WebSocket store。
- 想理解鉴权：读 [02](02-common-gateway.md) 的 `AuthorizeFilter` 与 `JwtUtil`。
- 想改业务接口：读 [03](03-userservice.md) / [09](09-api-reference.md)。
- 想改红包：读 [05](05-redpacket.md)，重点看 `RedisConfig` 中的 Lua。
