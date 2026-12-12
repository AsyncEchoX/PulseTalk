# 08 · 数据模型

本文汇总系统使用的持久化结构：MySQL 表、Redis Key、Kafka Topic、pgvector 表以及关键枚举。

---

## 1. MySQL 表

初始化脚本：[docker/mysql/init/01-schema.sql](file:///workspace/PulseTalk/docker/mysql/init/01-schema.sql)（库名 `PulseTalk`）。

> 注意：脚本创建库 `PulseTalk`（大小写），而 Canal 客户端订阅 `pulsetalk.message`。在 Linux 上 MySQL 表名大小写敏感时需确认 `lower_case_table_names` 配置，否则 Canal 收不到事件。

### 1.1 ER 关系

```mermaid
erDiagram
    USER ||--o{ FRIEND : "user_id"
    USER ||--o{ APPLY_FRIEND : "sender/receiver"
    USER ||--o{ USER_SESSION : "user_id"
    USER ||--o| USER_BALANCE : "1:1"
    USER ||--o{ BALANCE_LOG : "user_id"
    SESSION ||--o{ USER_SESSION : "session_id"
    SESSION ||--o{ MESSAGE : "session_id"
    USER ||--o{ MESSAGE : "sender_id"
    RED_PACKET ||--o{ RED_PACKET_RECEIVE : "red_packet_id"
    USER ||--o{ RED_PACKET : "sender_id"
    USER ||--o{ RED_PACKET_RECEIVE : "receiver_id"
```

### 1.2 表清单

| # | 表 | 主键 | 关键索引 | 所属模块 |
| --- | --- | --- | --- | --- |
| 1 | `user` | `user_id` | `uk_email`、`idx_phone` | UserService |
| 2 | `friend` | `(user_id, friend_id)` | `idx_friend_status(user_id,status)` | UserService |
| 3 | `apply_friend` | `apply_friend_id` | `idx_sender_receiver`、`idx_receiver_status` | UserService |
| 4 | `session` | `session_id` | — | UserService |
| 5 | `user_session` | `(user_id, session_id)` | `idx_session_id` | UserService |
| 6 | `message` | `message_id` | `idx_session_time(session_id,created_time)` | OfflineDataService |
| 7 | `user_balance` | `user_id` | — | RedPacketService / UserService |
| 8 | `balance_log` | `balance_log_id` | `idx_user_id`、`idx_related_id` | RedPacketService |
| 9 | `red_packet` | `red_packet_id` | `idx_session_id`、`idx_sender_id` | RedPacketService |
| 10 | `red_packet_receive` | `red_packet_receive_id` | `uk_packet_receiver(red_packet_id,receiver_id)` | RedPacketService |

### 1.3 字段说明

**user**

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `user_id` | BIGINT | 雪花 ID |
| `phone` | VARCHAR(32) | 可空，索引 |
| `email` | VARCHAR(128) | 唯一，登录账号 |
| `password` | VARCHAR(128) | `MD5(salt + raw)`，salt=`goat` |
| `nickname` | VARCHAR(64) | |
| `avatar` | VARCHAR(512) | MinIO 公网 URL |
| `gender` | TINYINT | 0 女 / 1 男 / 2 未知 |
| `description` | VARCHAR(255) | 个性签名 |
| `state` | TINYINT | 0 正常 / 1 封禁 / 2 注销 |
| `role` | TINYINT | 0 普通 / 1 管理员 / 2 超管 |
| `is_delete` | TINYINT | 逻辑删除 |

**friend**

| 字段 | 说明 |
| --- | --- |
| `status` | 0 好友 / 1 拉黑 / 2 删除（`-1` 仅用于 Redis 缓存「非好友」标记） |

好友关系是**双向两行**：`A→B` 与 `B→A` 分别维护状态，因此「我拉黑你」不影响「你仍把我当好友」的视角（发送消息时反向校验会拦截）。

**apply_friend**

| `status` | 含义 |
| --- | --- |
| 0 | 未读 |
| 1 | 已通过 |
| 2 | 已拒绝 |
| 3 | 已读 |
| 4 | 已过期（24h） |

**session**

| `type` | 含义 |
| --- | --- |
| 0 | 单聊 |
| 1 | 群聊 |
| 2 | AI（机器人） |

`status`：0 正常 / 1 删除。

**user_session**

`role`：0 群主 / 1 管理员 / 2 普通成员；`status`：0 正常 / 1 删除。

**message**

| 字段 | 说明 |
| --- | --- |
| `message_id` | 雪花 ID，主键（消息幂等键） |
| `type` | 0 文本 / 1 图片 / 2 表情 / 3 红包 |
| `content` | 文本原文；图片为 URL 或 `{content,caption}`；红包为完整 `MessageBody` JSON |
| `reply_id` | 引用消息 ID |
| `session_type` | 0 单聊 / 1 群聊 / 2 AI |

**user_balance / balance_log**

- 金额单位统一为**分**（BIGINT）。
- `balance_log.type`：0 发送红包（负）/ 1 领取红包（正）/ 2 红包退回（正）。

**red_packet**

| `status` | 含义 |
| --- | --- |
| 0 | 未领完 |
| 1 | 已领完 |
| 2 | 已过期 |

`red_packet_type`：0 普通 / 1 拼手气；`session_type`：仅 0/1。

**red_packet_receive**

- 唯一键 `uk_packet_receiver` 是「重复领取」的最终兜底。
- `amount` 单位分。

### 1.4 预置数据

- AI 助手用户：`user_id = 111111111`，邮箱 `ai@pulsetalk.local`，角色 1。
- Canal 账号：`canal/canal`，权限 `SELECT, REPLICATION SLAVE, REPLICATION CLIENT`。

---

## 2. Redis Key

| Key | 结构 | TTL | 写入方 | 读取方 |
| --- | --- | --- | --- | --- |
| `access:token:{userId}` | String(JWT) | 30 分钟 | UserService 登录/刷新 | GateWay、RealTimeService、MediaReadService |
| `refresh:token:{userId}` | String(JWT) | 7 天 | UserService 登录/刷新 | GateWay |
| `user:offline:{userId}` | String(毫秒时间戳) | 无显式 TTL | RealTimeService 断连 | UserService 登录时 `getAndDelete` |
| `session:{sessionId}` | ZSet（member=MessageResponse JSON，score=created_time 毫秒） | 元素按 7 天清理 | Canal | OfflineDataService |
| `msg:validate:friend:status:{userId}:{friendId}` | String `0/1/2/-1` | 5 分钟 | UserService 校验/关系变更 | UserService 内部校验 |
| `friend-request-expire-zset` | ZSet（member=applyFriendId，score=过期时间） | — | UserService 创建事件消费者 | 过期调度器 |
| `redpacket:{id}:pool` | List（金额，分） | 25 小时 | 发红包 | 领取 Lua |
| `redpacket:{id}:records` | Hash（userId→amount） | 25 小时 | 领取 Lua | 领取/详情 |
| `redpacket:{id}:state` | String `1/2` | 25 小时 | 领完/过期处理 | 领取 Lua |
| `redpacket:{id}:grant` | Hash（sessionType/senderId/receiverId） | 25 小时 | 发红包 | 领取 Lua |
| `redpacket:{id}:allow` | Set（群成员 ID 快照） | 25 小时 | 发红包 | 领取 Lua |
| `redpacket-expire-zset` | ZSet（member=redPacketId，score=过期时间） | — | DelayTaskEnqueuer | 过期调度器 |
| LangChain4j 聊天记忆 Key | 由 `RedisChatMemoryStore` 生成 | 3600s（`spring.data.redis.ttl`） | AiService | AiService |
| ShedLock 锁 Key | `job-lock:*` | 按注解 | ShedLock | ShedLock |

Redis DB 分配：

| 使用方 | DB |
| --- | --- |
| GateWay / UserService / RealTimeService / OfflineDataService | `2` |
| RedPacketService | `0` |
| AiService | `0`（未显式配置 database） |

> 网关与业务服务必须使用同一个 DB，否则 Token 校验失败。红包服务独立 DB 是有意的隔离。

---

## 3. Kafka Topic 清单

| Topic | 生产者 | 消费者（group） | 消息体 | 说明 |
| --- | --- | --- | --- | --- |
| `store-topic` | RealTimeService（WS 收到消息、AI 回复） | OfflineDataService（`pulse-talk-store-group`） | `MessageRequest` JSON | 落库 |
| `push-topic` | RealTimeService | RealTimeService（`pulse-talk-push-group-0`） | `MessageRequest` JSON，key=sessionId | 实时推送 |
| `system-notification-topic` | UserService（好友申请/新会话/新群） | RealTimeService（`system-notification-consumer-group`） | 通知 JSON | WS 推送系统通知 |
| `store-notification-topic` | RealTimeService | 暂无消费者 | 通知 JSON | 预留持久化 |
| `friend-request-creation-topic` | UserService | UserService（`friend-request-enqueuer-group`） | `{applyFriendId, expireTime}` | 注册 24h 过期任务 |
| `friend-request-expiration-topic` | UserService 调度器 | UserService（`friend-request-executor-group`） | `{applyFriendId,...}` | 申请过期 |
| `redpacket-creation-topic` | RedPacketService | RedPacketService（`delay-task-enqueuer-group`） | `{redPacketId, createTime}` | 注册 24h 过期任务 |
| `topic-redpacket-receive` | RedPacketService | RedPacketService（`redpacket-receive-handler-group`） | `{userId, redPacketId, receivedAmount, receiveTime}` | 落领取记录 + 加余额 |
| `topic-redpacket-completed` | RedPacketService | RedPacketService（`redpacket-completed-handler-group`） | `{redPacketId}` | 终态清理 |
| `redpacket-expiration-topic` | RedPacketService 调度器 | RedPacketService（`expiration-task-executor-group`） | `redPacketId` | 过期退款 |

Topic 参数：红包相关由 `KafkaConfig` 声明，默认 **3 分区、1 副本**。

> 业务消息体统一为 JSON 字符串（StringSerializer/Deserializer）。

---

## 4. 对象存储（MinIO）

| 项 | 值 |
| --- | --- |
| Bucket | `pulsetalk`（私有） |
| 头像对象名 | `{userId}_{timestamp}_{原文件名}` |
| 聊天图片对象名 | `chat_{senderId}_{timestamp}_{原文件名}` |
| 上传 URL 有效期 | 3000 秒（`PICTURE_EXPIRE_TIME`） |
| 读 URL 有效期 | 默认 300 秒（`minio.read-url-expiry-seconds`） |
| 公网前缀 | `{MINIO_URL}/pulsetalk/` |

读取鉴权规则见 [03 · 媒体上传与读取](03-userservice.md#38-媒体上传与读取)。

---

## 5. pgvector

| 项 | 值 |
| --- | --- |
| 表 | `dp_embedding`（`pgvector.table`） |
| 维度 | 1024（`text-embedding-v4`） |
| 建表 | `createTable=true`，`dropTableFirst=false` |
| 片段切分 | 300 字符 / 重叠 100 |
| 检索 | Top5，相似度阈值 0.75 |

初始化脚本：[docker/pgvector/init/01-init.sql](file:///workspace/PulseTalk/docker/pgvector/init/01-init.sql)。

---

## 6. 枚举与常量

### 6.1 消息类型（`MessageTypeConstant`）

| 值 | 常量 | 含义 |
| --- | --- | --- |
| 0 | `TEXT_MESSAGE` | 文本 |
| 1 | `IMAGE_MESSAGE` | 图片 |
| 2 | `EMOJI_MESSAGE` | 表情 |
| 3 | `RED_PACKET_MESSAGE` | 红包 |
| 101 | `TYPE_SYSTEM_NEW_APPLY` | 新好友申请 |
| 102 | `TYPE_SYSTEM_NEW_SESSION` | 新会话 |
| 103 | `TYPE_SYSTEM_NEW_GROUP_SESSION` | 新群聊 |
| 104 | `TYPE_SYSTEM_GROUP_KICK` | 群踢人（预留） |

### 6.2 会话类型（`SessionTypeConstant`）

| 值 | 含义 |
| --- | --- |
| 0 | 单聊 |
| 1 | 群聊 |
| 2 | 机器人（AI） |

### 6.3 用户与好友状态

| 枚举 | 值 |
| --- | --- |
| 用户 `state` | 0 正常 / 1 封禁 / 2 注销 |
| `FriendStatusEnum` | -1 非好友（仅缓存）/ 0 好友 / 1 拉黑 / 2 删除 |
| `UserSessionStatusEnum` | 0 正常 / 1 删除 |

### 6.4 红包

| 常量 | 值 |
| --- | --- |
| 状态 | 0 未领完 / 1 已领完 / 2 已过期 / -1 不存在 |
| 类型 | 0 普通 / 1 拼手气 |
| 过期 | 24 小时；Redis 缓存 25 小时 |
| 单红包上限 | 200 元 |
| 群红包数量 | ≤ 群成员数（≤500 快照） |

### 6.5 错误码速查

| 码 | 含义 |
| --- | --- |
| 200 | 成功 |
| 40003 | 敏感词 |
| 40100 | 未登录 |
| 40103 | Token 已过期（触发刷新） |
| 40104 | Token 无效 |
| 40300 | 禁止访问：用户身份不匹配 |
| 50000 | 系统内部异常 |
| 50001 | 操作失败 |
| 50003 | 参数校验失败 |
| 50005 | 账号已在其他地方登录 |
| 70001 | 用户已存在 |
| 70002 | 用户不存在 |
| 70005 | 登录失败 |
| 70006 | 两次密码不一致 |
| 90000 | 单聊消息必须指定接收者 |
| 90001 | 群聊消息不需要指定接收者 |
| 90003 | 无效 token |
| 91001 | 消息校验失败 |
| 91002 | 对方不是您的好友 |
| 91003 | 您已被对方拉黑 |
| 91004 | 好友关系已删除 |
| 91005 | 您不是该群成员 |
| 91006/91007 | 发送者/接收者账号异常 |
| 91008 | 服务暂时不可用 |
| 92001 | 红包数量超过群成员数 |
| 92002 | 单聊只能发送普通红包 |
| 92003 | 不能领取自己发出的红包 |
