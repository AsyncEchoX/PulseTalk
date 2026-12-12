# 04 · RealTimeService 与 OfflineDataService

这两个服务共同构成消息链路的两端：

- `RealTimeService`：WebSocket 接入 + 实时推送（Netty，无 Spring MVC）。
- `OfflineDataService`：消息落库、历史/离线查询、Canal 冷热同步。

---

# 一、RealTimeService

- 路径：[PulseTalk/RealTimeService](file:///workspace/PulseTalk/RealTimeService)
- HTTP 端口 `8102`；Netty 端口 `netty.port = ${NETTY_PORT:19101}`（`application.yml` 默认 `9101`）。
- Nacos 注册端口被显式设为 `${NETTY_PORT:19101}`，使 `DiscoveryClient` 返回的是 WebSocket 端口。
- 依赖：`netty-all`、`spring-kafka`、OpenFeign、LoadBalancer、MyBatis-Plus、MinIO、MySQL、Redis。

## 1. 包结构

| 包 | 类 | 职责 |
| --- | --- | --- |
| `websocket` | `NettyService` | 启动 Netty ServerBootstrap，装配 Pipeline |
| | `WebSocketAuthHeader` | 握手阶段解析并校验 Token，绑定用户与 Channel |
| | `WebSocketHandel` | 业务帧处理、心跳、消息投递 Kafka、断连清理 |
| | `ChannelManager` | 在线用户 ↔ Channel 双向映射 |
| `consumer` | `ConsumerMessageService` | 消费 `push-topic`，按会话类型推送 |
| | `SystemNotificationConsumer` | 消费系统通知 Topic 并推送 |
| | `AiImageReader` | 为 AI 读取 MinIO 私有图片（含成员与命名校验） |
| `client` | `UserServiceClient`、`AiServiceClient` | Feign 远程调用 |
| `utils` | `SnowflakeDynamicUtil` | 动态 workerId 的雪花 ID |
| `constant` | `WebSocketConstant` | `"ping"` / `"pong"` |

## 2. Netty 启动与 Pipeline

[NettyService.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/NettyService.java#L28-L76)

```java
bossGroup   = new NioEventLoopGroup(1);
workerGroup = new NioEventLoopGroup(NettyRuntime.availableProcessors() * 2);

pipeline.addLast(new IdleStateHandler(600000, 0, 0));              // 读空闲 10 分钟
pipeline.addLast(new HttpServerCodec());                          // HTTP 编解码
pipeline.addLast(new HttpObjectAggregator(65536));                // 聚合 FullHttpRequest
pipeline.addLast(new WebSocketAuthHeader(stringRedisTemplate));   // 鉴权 + 绑定
pipeline.addLast(new WebSocketServerProtocolHandler("/ws/netty", "pulsetalk", true));
pipeline.addLast(new WebSocketHandel(kafkaTemplate, stringRedisTemplate));
```

- `@PostConstruct start()` → `run()` → `bind(port).sync()`；`@PreDestroy` 优雅关闭两个 EventLoopGroup。
- 子协议固定为 `pulsetalk`；`true` 表示允许扩展。
- **注意**：代码中读空闲为 `600000ms`（10 分钟），而 README 描述为 60s；前端心跳间隔 25s，因此实际不会触发超时。

## 3. 握手鉴权

[WebSocketAuthHeader.channelRead](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketAuthHeader.java#L26-L77)

```mermaid
flowchart TB
    A["FullHttpRequest"] --> B{"Authorization 头?"}
    B -->|无| C["解析 Sec-WebSocket-Protocol<br/>找 auth.<token>"]
    C --> D["将子协议重写为 pulsetalk<br/>（移除 token）"]
    B -->|有| E
    D --> E["JwtUtil.parse(token)"]
    E -->|失败/空| X["ctx.close()"]
    E --> F["subject = userId"]
    F --> G{"Redis access:token:{uid} == token?"}
    G -->|否| X
    G -->|是| H["ChannelManager 双向绑定<br/>addUserChannel / addChannelUser"]
    H --> I["fireChannelRead 继续握手"]
```

设计要点：

- 浏览器 WebSocket API 无法自定义 Header，因此前端把 Token 放在子协议里（`auth.<JWT>`），服务端解析后立即还原为 `pulsetalk`，保证握手协商合法。
- Token 必须是 Redis 中**当前**的 Access Token，与 HTTP 侧一致，支持「重新登录即踢线」。
- 鉴权失败直接关闭连接，不返回业务错误。

## 4. 消息处理

[WebSocketHandel](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketHandel.java#L34-L119)

| 方法 | 说明 |
| --- | --- |
| `channelRead0` | `"ping"` → 回 `"pong"`；否则交给 `sendMessageKafka` |
| `sendMessageKafka` | 从 Channel 反查 `userId` 覆盖 `senderId`；生成雪花 `messageId`、`createdTime`；分别投递 `store-topic` 与 `push-topic`（key=sessionId） |
| `userEventTriggered` | `READER_IDLE` → 清理 Channel 并关闭 |
| `exceptionCaught` | 清理 Channel 并关闭 |
| `channelInactive` / `handlerRemoved` | `clearChannel`：条件删除映射；若确认该用户已无连接，写 `user:offline:{userId}` |
| `channelActive` / `handlerAdded` | 生命周期日志 |

安全点：**发送者 ID 以已鉴权 Channel 为准**，客户端传入的 `senderId` 会被覆盖，防止冒名发送。

投递语义：

- 两个 `KafkaTemplate.send` 都是异步回调记录日志，**没有本地重试/补偿**；失败仅打印到控制台（`System.err`）。
- 两条消息没有事务绑定，可能出现「推送成功但落库失败」或反之。

## 5. ChannelManager

[ChannelManager.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/ChannelManager.java#L7-L46)

```java
private static final ConcurrentHashMap<String, Channel> USER_CHANNEL_MAP;
private static final ConcurrentHashMap<Channel, String> CHANNEL_USER_MAP;
```

| 方法 | 语义 |
| --- | --- |
| `addUserChannel(userId, ch)` / `addChannelUser(userId, ch)` | 建立双向映射（后登录设备覆盖前者） |
| `removeChannelUser(ch)` / `removeUserChannel(userId)` | 无条件移除 |
| `removeUserChannel(userId, ch)` | **条件移除**：仅当当前映射仍是该 Channel 才删除，避免旧连接断开误删新连接 |
| `getChannelByUserId(userId)` / `getUserIdByChannel(ch)` | 查询 |

注意：映射是 **JVM 本地内存**，因此用户只能收到连接所在节点推送的消息；跨节点路由依赖「每个实例都消费 `push-topic`」。

## 6. 推送消费者

### 6.1 ConsumerMessageService

[ConsumerMessageService.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/ConsumerMessageService.java#L49-L159)

```java
@KafkaListener(topics = "push-topic", groupId = "pulse-talk-push-group-0")
public void consume(String message)
```

按 `sessionType` 分发：

| 分支 | 方法 | 逻辑 |
| --- | --- | --- |
| `0` 单聊 | `signalMessage` | 推送给 `senderId` 与 `receiverId`（发送方多端回显） |
| `1` 群聊 | `groupMessage` | `userServiceClient.getUserIdBySessionId(sessionId)` 拉全部成员，逐一推送（含发送者） |
| `2` AI | `aiSignalMessage` | 调用 `askAssistant` → `AiServiceClient.chat`，以 `AI_ID=111111111` 构造回复，推送并写 `store-topic` 落库 |

`askAssistant` 细节：

- 图片消息：`AiImageReader.read` 从 MinIO 读取（≤10MB），`prompt = caption`。
- 文本消息：`prompt = content`。
- 任何异常都返回用户可读的兜底文案（不抛出）。
- 图片失败文案：「图片读取失败，请确认图片不超过 10 MB…」

`pushMessageToUser`：查 Channel → `writeAndFlush(TextWebSocketFrame(JSON))`；找不到 Channel 仅打日志（即离线，靠前端登录时拉离线消息补齐）。

`createMessageResponse`：`createdTime` 由毫秒时间戳格式化为 `yyyy-MM-dd HH:mm:ss`。

### 6.2 SystemNotificationConsumer

[SystemNotificationConsumer.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/SystemNotificationConsumer.java#L72-L121)

- 消费 `system-notification-topic`（group `system-notification-consumer-group`，`concurrency=3`）。
- 解析 `receiverId` → 找 Channel → 原样推送完整通知 JSON → 再投递 `store-notification-topic` 持久化。
- **风险**：代码未判空 `channel`，用户离线时 `channel.writeAndFlush` 抛 NPE，被外层 catch 吞掉，导致「持久化」步骤不会执行——离线用户的系统通知实际会丢失（好友申请/新会话提示不在线时看不到）。

### 6.3 AiImageReader

[AiImageReader.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/AiImageReader.java#L30-L70)

双重保护：

1. 命名校验：引用必须以 `${MINIO_URL}/pulsetalk/chat_{senderId}_` 开头，且对象名匹配 `chat_\d+_\d+_...`。
2. 权限校验：SQL 校验 `user_session(status=0) + session(status=0,type=2)`，即发送者确实在该 AI 会话中。
3. 大小限制：最多读取 10MB + 1 字节，越界即拒绝。

## 7. 雪花 ID

[SnowflakeDynamicUtil.java](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/utils/SnowflakeDynamicUtil.java#L19-L42)

- 实例字段注入 `snowflake.workerId` / `snowflake.datacenterId`（默认 0/0），`@PostConstruct` 再初始化静态 `Snowflake`。
- 注释明确说明：避免 `static` 字段上 `@Value` 不生效，导致多实例都退化为 `(0,0)` 产生 ID 冲突。
- 本地 `application.yml` 配置为 `workerId=1`、`datacenterId=1`；多节点部署必须为每个实例分配不同值。

## 8. 配置

[application-local.yml](file:///workspace/PulseTalk/RealTimeService/src/main/resources/application-local.yml)：

- MySQL / Redis（DB 2）/ Kafka（`acks=all`、`retries=3`，消费者 `earliest` + 自动提交）。
- `spring.cloud.nacos.discovery.ip = LOCAL_SERVICE_IP`，`port = NETTY_PORT`。
- `netty.port = NETTY_PORT`。

---

# 二、OfflineDataService

- 路径：[PulseTalk/OfflineDataService](file:///workspace/PulseTalk/OfflineDataService)
- 端口：`8101`
- 依赖：MyBatis-Plus、Redis、Kafka、Canal Client 1.1.7、OpenFeign、MinIO（图片读取解析）。

## 1. 接口

[MessageController.java](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/controller/MessageController.java#L19-L51)，基础路径 `/api/message`：

| 方法 | 路径 | 入参 | 出参 |
| --- | --- | --- | --- |
| POST | `/offline` | `OfflineMessageRequest{userId,offlineTime}` | `Map<sessionId, List<MessageResponse>>` |
| POST | `/history` | `HistoryMessageRequest{sessionId,beforeTime,beforeMessageId,limit}` | `List<MessageResponse>`（按时间倒序） |
| POST | `/summary` | `SessionSummaryRequest{sessionId,hours}` | `String`（AI 摘要） |

> 离线接口由前端登录后调用；`offlineTime` 来自登录响应中 Redis 记录的离线时间。

## 2. 消息落库

[ConsumerOfflineService](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/consumer/ConsumerOfflineService.java#L17-L24)：

```java
@KafkaListener(topics = "store-topic", groupId = "pulse-talk-store-group")
public void consume(String message) {
    messageService.saveMessageToMySQL(JSONUtil.toBean(message, MessageRequest.class));
}
```

[saveMessageToMySQL](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java#L50-L66)：

| 消息类型 | `content` 存储格式 |
| --- | --- |
| 文本/表情 | 原始文本 |
| 图片（`type=1`） | `ImageMessageStorage.encode(body)`：纯 URL 或 `{"content":...,"caption":...}` |
| 红包（`type=3`） | 整个 `MessageBody` JSON（含 `redPacketId`、`redPacketWrapperText`） |

- `replyId` 单独取 body。
- 主键为雪花 `messageId`，重复消费会主键冲突 → 由消费者异常处理（默认日志），天然幂等。

## 3. 离线消息（冷热合并）

[getOfflineMessages](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java#L81-L111)：

```mermaid
flowchart TB
    A["userId + offlineTime"] --> B["Feign: GET /api/user/get/sessions"]
    B --> C["遍历 sessionId"]
    C --> D["hotBoundary = now - 7天"]
    D --> E["Redis ZSet session:{id}<br/>score > max(offlineTime, hotBoundary)"]
    D --> F["MySQL created_time > offlineTime<br/>且 <= hotBoundary"]
    E --> G["合并 → 按时间+消息ID排序"]
    F --> G
    G --> H["Map<sessionId, messages>"]
```

- 热区（最近 7 天）从 Redis 读，冷区从 MySQL 读。
- 排序：`OFFLINE_ORDER` = 时间升序 + `messageId` 升序（同毫秒按 ID 稳定排序）。
- 空结果的会话不放入 Map。

## 4. 历史消息分页（双游标）

[getHistoryMessages](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java#L208-L228)

```java
Comparator<MessageResponse> HISTORY_ORDER =
    comparingLong(historyTimestamp).thenComparing(messageId).reversed();
```

游标：`(beforeTime, beforeMessageId)`，向上翻页。

```mermaid
flowchart TB
    A["beforeTime > hotBoundary ?"] -->|是| B["Redis reverseRangeByScoreWithScores<br/>(hotBoundary+1, beforeTime-1)"]
    A -->|否| C["仅 MySQL"]
    B --> D["候选 Map<messageId, msg>"]
    C --> D
    D --> E{"size < limit?"}
    E -->|是| F["MySQL 同游标查询<br/>lt(created_time) OR (= AND message_id < )"]
    F --> G["putIfAbsent 去重"]
    E -->|否| H["排序 + limit"]
    G --> H
```

关键实现细节：

1. **同分数边界**：ZSet 同分成员按 JSON 字典序排列，不能直接截断。代码先取页尾最小 score，把 `> boundaryScore` 的全部加入，再用 `rangeByScore(boundaryScore, boundaryScore)` 取同分成员，最终按消息 ID 排序截断。
2. **回源兜底**：Redis 可能尚未消费到最新 binlog，只要候选不足 `limit` 就查 MySQL，用 `putIfAbsent` 去重。
3. **时间格式兼容**：`createdTime` 可能是毫秒数字符串或 `yyyy-MM-dd HH:mm:ss`（Canal 来源），`historyTimestamp` 做了分支解析。
4. **MySQL 条件**：`created_time < t OR (created_time = t AND message_id < id)`，按 `created_time DESC, message_id DESC` 排序。

## 5. Canal → Redis

[CanalClient.java](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/client/CanalClient.java#L35-L296)，实现 `CommandLineRunner`，启动即进入循环。

| 项 | 值 |
| --- | --- |
| 订阅表 | `pulsetalk.message`（仅 INSERT） |
| 批次 | `getWithoutAck(1000)`，处理完 `ack(batchId)` |
| 重试 | 最多 5 次，指数退避 1s → 60s |
| 心跳 | 30s 一次；5s 检查空闲 |
| 异常 | `rollback(batchId)` 后重连 |
| Redis Key | `session:{sessionId}`（`CommonConstant.SESSION_KEY_REDIS`） |
| ZSet score | `created_time`（Asia/Shanghai）毫秒 |
| 清理 | 同管道 `removeRangeByScore(0, now-7天)` |

写入失败会抛出 `RuntimeException`，让外层 `rollback` 并重试，避免「吞异常导致位点推进、热数据永久丢失」。

## 6. 会话摘要

`POST /api/message/summary` → `historyChatLog(sessionId, hours)`：

1. 按小时窗口读取该会话消息（同样冷热合并）。
2. 拼成聊天记录文本，调用 `AiServiceClient.summary`（`GET /api/ai/summary?chatLog=...&sessionId=...`）。
3. 返回 AI 摘要字符串。

## 7. 配置

[application-local.yml](file:///workspace/PulseTalk/OfflineDataService/src/main/resources/application-local.yml)：

- MySQL / Redis（DB 2）/ Kafka。
- `canal.enabled/destination/username/password/filter/client.*`。
- `spring.cloud.nacos.discovery`。

---

# 三、完整链路回顾

```mermaid
sequenceDiagram
    autonumber
    participant A as 发送方前端
    participant N1 as Netty 节点A
    participant K as Kafka
    participant O as OfflineDataService
    participant DB as MySQL
    participant CA as Canal
    participant R as Redis
    participant N2 as Netty 节点B
    participant B as 接收方前端
    A->>N1: send(MessageRequest)
    N1->>N1: 覆盖 senderId，生成 messageId
    N1->>K: store-topic
    N1->>K: push-topic(key=sessionId)
    K->>O: consume store-topic
    O->>DB: INSERT message
    DB-->>CA: binlog INSERT
    CA->>R: ZADD session:{id} + 清理 7 天前
    K->>N1: consume push-topic(所有实例)
    K->>N2: consume push-topic(所有实例)
    N2->>B: writeAndFlush(MessageResponse)
    N1->>A: writeAndFlush(回显)
```

---

# 四、风险与注意事项

1. **系统通知离线丢失**：`SystemNotificationConsumer` 未判空 Channel（见 6.2）。
2. **Kafka 生产者失败无补偿**：`WebSocketHandel` 仅打印日志，消息可能既未落库也未推送。
3. **push-topic 广播语义**：所有 RealTimeService 实例使用同一 groupId 时，实际是「集群内单实例消费」，可能导致消息被非目标节点消费、在线用户收不到。多实例部署需改为每实例独立 groupId（或用 Redis 路由）。
4. **JVM 本地 Channel 映射**：不支持跨节点直接推送。
5. **系统通知持久化后无读取接口**：`store-notification-topic` 有生产者，但未发现消费者/查询接口，通知历史暂不可查。
6. **Canal 全量过滤使用 `.*\\..*`**，代码内再按 `MONITOR_TABLES` 过滤，Canal 侧流量偏大。
7. **历史消息时间精度**：Redis score 与 MySQL `created_time`（秒级）混用，排序时以 `messageId` 兜底，但仍可能出现跨来源同秒顺序差异。
