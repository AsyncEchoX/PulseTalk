# 05 · RedPacketService

红包服务负责「发红包、抢红包、查详情、24 小时过期退款」。核心目标是在高并发下**不超发、不重复领取、不丢钱**。

- 路径：[PulseTalk/RedPacketService](file:///workspace/PulseTalk/RedPacketService)
- 端口：`8103`
- 依赖：MyBatis-Plus、Redis（DB 0）、Kafka、ShedLock、OpenFeign、Hutool

---

## 1. 分层结构

```text
controller/RedPacketController          HTTP 接口
service/impl/RedPacketServiceImpl       发送/领取/详情/过期/事件处理
service/impl/RedPacketValidationServiceImpl  发送前权限校验（Feign）
util/RedPacketAlgorithm                 普通/拼手气金额分配
config/RedisConfig                      Lua 脚本 Bean + ShedLock LockProvider
config/KafkaConfig                      Topic 声明
constant/RedisKeyConstant               5 类 Redis Key
constant/RedPacketConstant              状态/类型/时间/金额常量
constant/ReceiveResultConstant          Lua 返回码
scheduler/ExpirationDispatcher          每秒扫描 ZSet
consumer/DelayTaskEnqueuer              创建事件 → ZSet
consumer/ExpirationTaskExecutor         过期事件 → 退款
consumer/RedPacketConsumer              领取/领完事件 → 落库
annotation + aspect/PreventDuplicateSubmit(Aspect)  防重复提交
client/UserServiceClient(+-Factory)     UserService Feign
```

---

## 2. HTTP 接口

[RedPacketController.java](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/controller/RedPacketController.java#L31-L115)，基础路径 `/api/chat/redPacket`：

| 方法 | 路径 | 入参 | 出参 | 说明 |
| --- | --- | --- | --- | --- |
| POST | `/send` | `RedPacketSendRequest{sessionId,sessionType,senderId,receiverId,body}` | `RedPacketSendVO{redPacketId,messageId}` | 发红包；`@PreventDuplicateSubmit(expireSeconds=3)` |
| POST | `/receive` | `RedPacketReceiveRequest{userId,redPacketId}` | `ReceiveResultVO{status,amount,message}` | 抢红包 |
| GET | `/` | `redPacketId,pageNum=1,pageSize=10` | `RedPacketDetailVO` | 红包详情 + 领取记录分页 |
| GET | `/basic` | `redPacketId` | `RedPacketBasicVO` | 基本信息（不含记录） |

`RedPacketBody`：`redPacketType`（0 普通 / 1 拼手气）、`totalAmount`（元，`BigDecimal`）、`totalCount`、`redPacketWrapperText`。

`ReceiveResultVO.status`：`0 未领完`、`1 已领完`、`2 已过期`、`-1 不存在`，与红包表状态一致。

---

## 3. 发红包流程

[sendRedPacket](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java#L107-L150)，`@Transactional`：

```mermaid
flowchart TB
    A["1. 参数校验 validateSendRequest"] --> B["2. 权限校验 validateSendPermission<br/>（返回群成员快照）"]
    B --> C["3. 扣发送者余额<br/>UPDATE ... WHERE balance >= amount"]
    C --> D["4. 创建 red_packet 记录（雪花 ID）"]
    D --> E["5. 记录 balance_log(类型=发送, 负数)"]
    E --> F["6. 预分配金额 + 初始化 Redis"]
    F --> G["7. 发送红包消息<br/>store-topic + push-topic"]
    G --> H["8. 投递 redpacket-creation-topic"]
    H --> I["9. 返回 redPacketId + messageId"]
```

### 3.1 余额扣减

```java
UPDATE user_balance
SET balance = balance - #{amount}
WHERE user_id = ? AND balance >= #{amount}
```

单条 UPDATE 原子完成「校验 + 扣减」，返回 0 行即余额不足。

### 3.2 Redis 初始化顺序（刻意设计）

[initRedPacketCache](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java#L223-L259)：

```text
grant  →  allow  →  pool
权限     成员快照   金额
```

注释说明：让「权限」永远比「钱」先落地，避免出现「有钱可抢、无权可判」的缝隙。三者 TTL 均为 25 小时（比 24 小时过期多 1 小时余量）。

| Key | 结构 | 内容 |
| --- | --- | --- |
| `redpacket:{id}:grant` | Hash | `sessionType`、`senderId`；单聊额外 `receiverId` |
| `redpacket:{id}:allow` | Set | 群聊「发红包那一刻」的成员快照，写入后不更新 |
| `redpacket:{id}:pool` | List | 预分配好的金额列表（分），`LPOP` 即领取 |
| `redpacket:{id}:records` | Hash | `userId → amount`，领取记录 |
| `redpacket:{id}:state` | String | 终态墓碑：`1` 已领完 / `2` 已过期 |
| `redpacket-expire-zset` | ZSet | member=`redPacketId`，score=过期时间戳 |

### 3.3 发送消息

`sendRedPacketMessage` 构造 `MessageRequest{type=3, sessionType, body:{redPacketId, redPacketWrapperText}}`：

- `store-topic`：由 `OfflineDataService` 落库（红包消息 content 存整个 body JSON）。
- `push-topic`：由 `RealTimeService` 推送给会话成员。

---

## 4. 抢红包：Lua 原子脚本

[RedisConfig.receiveRedPacketScript](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/config/RedisConfig.java#L47-L133)，KEYS 顺序固定：

```text
KEYS[1] pool   KEYS[2] records   KEYS[3] state   KEYS[4] grant   KEYS[5] allow
ARGV[1] userId
```

脚本逻辑：

```mermaid
flowchart TB
    A["0. HMGET grant<br/>sessionType/senderId/receiverId"] --> B{"sessionType"}
    B -->|"0 单聊"| C{"userId == receiverId ?"}
    C -->|否，且是 sender| R1["return {-4,1}<br/>发送者不可自领"]
    C -->|否，非指定收款人| R2["return {-4,2}<br/>非指定收款人"]
    C -->|是| D
    B -->|"1 群聊"| E{"SISMEMBER allow userId?"}
    E -->|否| R3["return {-4,3}<br/>不在会话成员快照"]
    E -->|是| D
    B -->|"nil（grant 已过期）"| D
    D{"1. HEXISTS records userId?"} -->|是| F{"state 存在?"}
    F -->|是| R4["return {-1, state}"]
    F -->|否| G{"pool 存在?"}
    G -->|是| R5["return {-1, 0}"]
    G -->|否| R6["return {-1, 1}"]
    D -->|否| H["2. LPOP pool"]
    H -->|nil| I{"state 存在?"}
    I -->|是| R7["return {-2, state}"]
    I -->|否| J{"records 存在?"}
    J -->|是| R8["return {-2, 1}"]
    J -->|否| R9["return {-3}"]
    H -->|"amount"| K["3. HSET records userId amount<br/>EXPIRE records 25h NX"]
    K --> L{"4. LLEN pool == 0 ?"}
    L -->|是| M["5. return {amount, 1}"]
    L -->|否| N["5. return {amount, 0}"]
```

返回码对照（[ReceiveResultConstant](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/constant/ReceiveResultConstant.java#L15-L55)）：

| 码 | 含义 | 第二元素 |
| --- | --- | --- |
| `-4` | 无权领取 | 拒绝原因 `1` 发送者自领 / `2` 非收款人 / `3` 不在会话 |
| `-1` | 已领取过 | 红包当前状态（0/1/2） |
| `-2` | 已领完/已过期 | 终态值（1/2） |
| `-3` | Redis 无痕迹 | —（需查库确认真实状态） |
| `>=0` | 领取成功 | 金额（分），第二元素 `completed` |

### 4.1 脚本设计要点

- **墓碑优先**：终态（`state`）先于金额池消失写入，因此「池空 + 无碑」才能唯一判定「刚被抢完」。
- **零 SQL 拒绝**：无权限/已领取/终态分支完全在 Redis 内返回，可承受高频恶意请求。
- **兜底 TTL**：`records` 在 `HSET` 后 `EXPIRE NX` 25 小时，防止异常路径下记录永不过期。

### 4.2 领取后的异步处理

[receiveRedPacket](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java#L458-L565)：

1. 执行 Lua。
2. `-4` → `ValidationError` 业务异常。
3. `-1` → 返回已领取金额与实时状态。
4. `-2` → 直接返回终态文案（「红包已过期」/「红包已被领完」）。
5. `-3` → 查 `red_packet` 表，返回真实状态或「红包不存在」。
6. 成功 → 返回金额，并投递：
   - `topic-redpacket-receive`（`RedPacketReceiveEvent{userId,redPacketId,receivedAmount,receiveTime}`）
   - 若 `completed=1` → `topic-redpacket-completed`（`{redPacketId}`）

> 注意：HTTP 响应先返回，余额入账由 Kafka 消费者异步完成（最终一致）。

---

## 5. Kafka 事件与消费者

| Topic | 生产者 | 消费者组 | 消费逻辑 |
| --- | --- | --- | --- |
| `redpacket-creation-topic` | 发红包 | `delay-task-enqueuer-group` | `DelayTaskEnqueuer` → `ZADD redpacket-expire-zset <create+24h> <id>` |
| `topic-redpacket-receive` | 领取成功 | `redpacket-receive-handler-group` | [handleRedPacketReceive](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java#L583-L615)：查重 → 插入 `red_packet_receive` → 加余额 → 记 `balance_log(类型=领取)` |
| `topic-redpacket-completed` | 最后一个领取 | `redpacket-completed-handler-group` | [handleRedPacketCompleted](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java#L620-L653)：CAS `0→1`，立墓碑、删池、records 转 TTL、移出过期队列 |
| `redpacket-expiration-topic` | 过期调度器 | `expiration-task-executor-group` | `handleRedPacketExpiration`：CAS `0→2`、立墓碑、结算剩余退款 |

`KafkaConfig` 为每个 Topic 声明 `NewTopic`（默认 3 分区、1 副本，可在配置覆盖）。

### 5.1 终态 CAS 与幂等

```java
UPDATE red_packet SET status = 1
WHERE red_packet_id = ? AND status = 0
```

- 影响 0 行：若当前状态已是 1，说明是重复投递，继续补做 Redis 清理；若是 2（已过期），直接让位返回。
- 领取记录：先 `selectCount(red_packet_id, receiver_id)` 查重，再插入；DB 另有 `uk_packet_receiver` 唯一键兜底。

---

## 6. 过期退款（时间轮）

```mermaid
sequenceDiagram
    participant S as 定时器
    participant R as Redis
    participant K as Kafka
    participant C as ExpirationTaskExecutor
    participant DB as MySQL
    S->>R: 每秒 EVAL scanExpiredRedPackets
    R-->>S: 到期红包 ID 列表（原子 ZRANGEBYSCORE + ZREM）
    S->>K: redpacket-expiration-topic
    K->>C: 消费
    C->>DB: CAS status 0→2
    C->>R: SET state=2（先立碑）
    C->>R: Lua 结算剩余金额并销毁池
    C->>DB: 退回 sender 余额 + balance_log
```

[ExpirationDispatcher](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/scheduler/ExpirationDispatcher.java#L55-L130) 参数（可在 `redpacket.expire.*` 覆盖）：

| 配置 | 默认 | 说明 |
| --- | --- | --- |
| `fixedRate` | 1000ms | 每秒扫描 |
| `batchSize` | 500 | 每批最多取多少到期红包 |
| `maxBatchesPerTick` | 5 | 单轮最多批次数 |
| `timeBudgetMs` | 400 | 单轮时间预算，防止阻塞调度线程 |
| ShedLock | `lockAtMostFor=800ms`、`lockAtLeastFor=200ms` | 多实例只允许一个执行 |

扫描 Lua：`ZRANGEBYSCORE -inf now LIMIT 0 maxCount`，再逐条 `ZREM`，返回 ID 列表（不会重复派发）。

退款注意点：

- 只退「未领取」的剩余金额；已领取部分不追回。
- 退款通过 `user_balance` 原子自增，并记 `balance_log(TYPE_REFUND)`。
- 若红包已过期但仍有并发领取请求：Lua 看到 `state=2` 返回 `-2`，不会弹钱。

---

## 7. 金额算法

[RedPacketAlgorithm.java](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/util/RedPacketAlgorithm.java#L23-L110)

### 7.1 普通红包（均分）

```text
avg = total / count
remainder = total % count
前 remainder 个红包各 +1 分
```

先保证 `total >= count * 1分`，否则抛异常。

### 7.2 拼手气（线段切割法）

1. 每个红包先预留 1 分：`remain = total - count`。
2. 若 `remain < count`（会导致死循环），退化为均分。
3. 在 `[0, remain]` 生成 `count-1` 个随机切割点（`TreeSet` 去重，最多重试至凑够）。
4. 相邻切割点差值 + 1 分 = 每个红包金额。
5. `Collections.shuffle` 打乱顺序。

特点：金额总和严格等于 `total`，最小 1 分，分布近似均匀（切割法天然避免「先抢占优」过强）。

---

## 8. 发送前校验

[RedPacketValidationServiceImpl](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketValidationServiceImpl.java#L47-L247)，开关 `redpacket.validation.enabled`（默认 true）。

| 会话类型 | 校验项 |
| --- | --- |
| 通用 | 发送者存在且状态正常（非封禁/注销） |
| 单聊 | 只能发**普通红包**；接收者状态正常；好友关系有效（复用 `/api/internal/validation/single-message`） |
| 群聊 | 发送者是群成员；群成员列表非空；`totalCount <= 群成员数`；返回成员快照用于 `allow` |

Feign 失败统一抛 `SERVICE_UNAVAILABLE`，属于「快速失败」策略（宁可拒发，不可错发）。

---

## 9. 防重复提交

- 注解：[PreventDuplicateSubmit](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/annotation/PreventDuplicateSubmit.java#L8-L23)（`prefix`、`expireSeconds`）。
- 切面：[PreventDuplicateSubmitAspect](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/aspect/PreventDuplicateSubmitAspect.java#L21-L67)。
- Key：`prefix + 方法名 + hash(参数)`，`setIfAbsent` 原子占位；业务抛异常时删除 Key，允许用户重试。
- 发送红包默认 3 秒内同参数只允许一次。

---

## 10. 数据模型

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| `red_packet` | `red_packet_id`、`sender_id`、`session_id`、`session_type`、`red_packet_type`、`total_amount`（分）、`total_count`、`status(0/1/2)`、`red_packet_wrapper_text` | 红包主表 |
| `red_packet_receive` | `red_packet_receive_id`、`red_packet_id`、`receiver_id`、`amount`（分）、`received_at`；唯一键 `(red_packet_id, receiver_id)` | 领取记录 |
| `user_balance` | `user_id`、`balance`（分） | 余额 |
| `balance_log` | `balance_log_id`、`user_id`、`amount`、`type(发送/领取/退款)`、`related_id` | 余额流水 |

**金额单位统一为「分」**，仅在 VO 层转元（`divide(100, 2, HALF_UP)`）。

---

## 11. 配置

[application-local.yml](file:///workspace/PulseTalk/RedPacketService/src/main/resources/application-local.yml)：

- Redis `database: 0`（与其它服务 DB 2 隔离）。
- Kafka `bootstrap-servers: 19092`。
- MySQL `PulseTalk` 库。
- Nacos 注册。

---

## 12. 注意事项与风险

1. **DB 与 Redis 非同一事务**：`@Transactional` 只覆盖 MySQL；若 Redis 初始化失败，事务回滚会退钱，但 `push-topic` 可能已发出「幽灵红包」。
2. **领取成功但异步入账失败**：消费者异常会导致用户「抢到了但余额没加」，需要人工对账（`red_packet_receive` 与 `balance_log`）。
3. **普通红包最小 1 分**：`totalCount` 过大（如 1000 人 10 元）时金额分布退化。
4. **`grant` 过期后不做权限校验**：24 小时后 grant TTL 先于 pool（25h）消失？实际 grant 与 pool 同为 25h，但 `state` 仍在，领取会返回 `-2`；若 Redis 被清空则返回 `-3` 查库。
5. **群成员快照不更新**：发红包后进群的人不能领，退群的人仍可领（符合微信规则，但需产品确认）。
6. **`addBalance` 使用字符串拼接 SQL**（`"balance = balance + " + amount`），`amount` 为 `Long` 所以安全；若改为外部输入需参数化。
7. **详情接口 N+1 风险**：领取记录分页 + 批量用户信息已做批量查询，但 `sumAmountFromDB` 每次聚合，红包领取量极大时需加缓存。
