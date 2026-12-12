# 03 · UserService

`UserService` 负责账号、鉴权 Token、好友关系、会话、群聊、MinIO 媒体签名，并为其他微服务提供内部校验接口；同时负责把用户分配到某个 Netty 节点。

- 模块路径：[PulseTalk/UserService](file:///workspace/PulseTalk/UserService)
- 端口：`8104`
- 启动类：[UserServiceApplication.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/UserServiceApplication.java#L7-L13)（`@EnableScheduling`，扫描 `common` 包）
- 依赖：MyBatis-Plus、Redis、Kafka、MinIO 8.2.1、Spring Mail、ShedLock 4.42、Hutool

---

## 1. 分层结构

```text
controller/     UserController, ContactController, GroupController,
                UserSessionController, InternalValidationController
service/        UserService, ApplyFriendService, FriendService, SessionService,
                GroupService, UserSessionService, NotificationService,
                InternalValidationService, MediaReadService
service/impl/   上述接口实现
mapper/         UserMapper, FriendMapper, ApplyFriendMapper,
                SessionMapper, UserSessionMapper, UserBalanceMapper
model/entity/   User, Friend, ApplyFriend, Session, UserSession, UserBalance
model/dto/      请求 DTO、通知 DTO、事件 DTO
model/vo/       LoginAndRegisterResponse, TokenResponse, FriendDetailVO, UploadUrlResponse
config/         MinioConfig, RedisConfig, ShedLockConfig
consumer/       FriendRequestExpirationEnqueuer, FriendRequestExpirationExecutor
scheduler/      FriendRequestExpirationDispatcher
loadbalancer/   ConsistentHash, UrlHashLoadBalancer, NettyServiceLocator
constants/      UserConstant, KafkaTopicConstant, FriendStatusEnum, ...
utils/          OssUtils, EmailUtil, RandomCodeUtil
```

---

## 2. Controller 与接口

### 2.1 UserController（`/api/user`）

[UserController.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/UserController.java#L33-L101)

| 方法 | 路径 | 入参 | 出参 | 说明 |
| --- | --- | --- | --- | --- |
| POST | `/register` | `UserRegisterRequest{email,password,confirmPassword,nickname}` | `LoginAndRegisterResponse` | 邮箱注册，成功后直接返回 Token |
| POST | `/login/password` | `UserLoginPasswordRequest{email,password}` | `LoginAndRegisterResponse` | 密码登录 |
| GET | `/logout` | Header `Access-Token` | `Boolean` | 删除 Redis 中 Access/Refresh Token |
| POST | `/refresh` | Header `Refresh-Token` | `TokenResponse` | 刷新双 Token |
| GET | `/refresh/uri` | `userId` | `String` | 重新计算该用户应连接的 Netty 地址 |
| GET | `/uploadUrl` | `fileName` | `UploadUrlResponse{uploadUrl,downloadUrl}` | MinIO 预签名上传 URL + 公网下载 URL |
| POST | `/media/read-url` | Header `Access-Token` + `MediaReadRequest{reference,sessionId,messageId}` | `ReadUrl{url,expiresInSeconds}` | 私有媒体签名读取（校验成员/消息引用） |
| POST | `/update/avatar` | `UpdateAvatarRequest{userId,uri}` | `Boolean` | 更新头像 |
| GET | `/get/nickname` | `sessionId` | `Map<Long,String>` | 会话成员 userId → nickname |

> `/media/read-url` 设置了 `CacheControl.noStore()`，避免签名 URL 被缓存。

### 2.2 ContactController（`/api/contact`）

[ContactController.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/ContactController.java#L35-L220)

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/{userId}/user/search?keyword=` | 按手机号/邮箱精确搜索用户 |
| GET | `/{userId}/friend?pageNum&pageSize&key` | 分页好友列表（含会话 ID） |
| POST | `/{userId}/friend/{receiveuserId}` | 发送好友申请（Body `{msg}`） |
| GET | `/{userId}/apply?pageNum&pageSize` | 收到的好友申请分页 |
| GET | `/{userId}/applyCount` | 未读申请数量 `{count}` |
| DELETE | `/{userId}/friend/{receiveuserId}` | 删除好友（双向关系 + 会话） |
| POST | `/{userId}/block/{receiveuserId}` | 拉黑 |
| DELETE | `/{userId}/block/{receiveuserId}` | 取消拉黑 |
| POST | `/{userId}/application/{status}` | 批量修改申请状态：1 通过 / 2 拒绝 / 3 已读 |
| GET | `/{userId}/friend/{friendId}` | 好友详情（含会话 ID、好友状态） |

### 2.3 GroupController（`/api/group`）

[GroupController.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/GroupController.java#L25-L72)

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/group` | 创建群聊（`CreateGroupRequest{creatorId,memberIds}`） |
| POST | `/api/group/invite` | 邀请成员（`InviteGroupRequest{sessionId,inviterId,inviteeIds}`） |

> 注意：`@RequestMapping("api/group")` 缺少前导斜杠，实际解析仍为 `/api/group`，与网关 `/api/group/**` 匹配。

### 2.4 UserSessionController（`/api/user`）

[UserSessionController.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/UserSessionController.java#L13-L36)

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/get/receivers?sessionId=` | 会话内全部成员 ID |
| GET | `/get/sessions?userId=` | 用户加入的全部会话 ID |

### 2.5 InternalValidationController（`/api/internal`）

[InternalValidationController.java](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/InternalValidationController.java#L25-L131)

供其他微服务 Feign 调用（`UserIdentityFilter` 放行 `/api/internal/**`）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/user/status?userId=` | 用户状态 `{userId,state,stateName}` |
| GET | `/group/memberCount?sessionId=` | 群成员数量 |
| GET | `/group/isMember?userId&sessionId` | 群成员资格与角色 |
| POST | `/validation/single-message` | 单聊发送权限（好友/拉黑/删除校验，带 Redis 缓存） |
| GET | `/users/batch?userIds=1,2,3` | 批量用户信息（上限 100） |

---

## 3. 核心流程

### 3.1 注册

[UserServiceImpl.register](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java#L81-L148)

```mermaid
flowchart TB
    A["校验邮箱未被注册"] --> B["校验两次密码一致"]
    B --> C["MD5(salt+password)"]
    C --> D["雪花生成 userId"]
    D --> E["synchronized(email.intern()) 复检"]
    E --> F["插入 user"]
    F --> G["插入 user_balance，初始 100000 分"]
    G --> H["创建 ROBOT 会话(Session type=2)"]
    H --> I["写两条 user_session：本人 + AI 用户 111111111"]
    I --> J["签发双 Token + 计算 nettyUri + 读取并清除离线时间"]
```

要点：

- 初始余额 `100_000L` 分（1000 元），用于红包演示。
- 新用户自动创建与「脉语 AI 助手」的会话。
- 注册即登录，返回 `LoginAndRegisterResponse`（含 `nettyUri`、`offlineTime`）。
- 并发注册同一邮箱：`synchronized (email.intern())` + 锁内复检，避免唯一键异常。

### 3.2 登录与双 Token

[loginPassword](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java#L160-L175) →
[createJwt](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java#L186-L199)

```java
String accessToken  = JwtUtil.generate(userId, 30, TimeUnit.MINUTES);
String refreshToken = JwtUtil.generate(userId, 7, TimeUnit.DAYS);
redis.set("access:token:"  + userId, accessToken, 30, MINUTES);
redis.set("refresh:token:" + userId, refreshToken, 7, DAYS);
```

同时返回：

- `nettyUri`：`NettyServiceLocator.getServiceInstance(userId)` 计算出的 `host:port/ws/netty`；
- `offlineTime`：`user:offline:{userId}` 读取后删除（`getAndDelete`），前端据此拉取离线消息。

### 3.3 刷新与登出

- [refreshToken](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java#L224-L247)：解析 Refresh Token → 与 Redis 值比对（防撤销）→ 重新签发并覆盖 Redis。
- [logout](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java#L216-L221)：删除两个 Redis Key。
- 由于网关校验 Redis 值，**同一账号再次登录会使旧 Token 失效**（`50005 账号已在其他地方登录` 语义由业务自定义）。

### 3.4 好友申请状态机

[ApplyFriendServiceImpl](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/ApplyFriendServiceImpl.java#L75-L249)

状态值（`friend_application.status`）：

| 值 | 枚举 | 含义 |
| --- | --- | --- |
| 0 | `UNREAD` | 未读 |
| 1 | `ACCEPTED` | 已通过 |
| 2 | `REJECTED` | 已拒绝 |
| 3 | `READ` | 已读 |
| 4 | `EXPIRED` | 已过期（24h） |

发送申请：

1. 校验发送者/接收者存在、非同一人、非好友。
2. 无记录 → 插入新申请，异步发 Kafka：
   - `system-notification-topic`：通知接收者（type=101）；
   - `friend-request-creation-topic`：注册 24h 过期任务。
3. 已有记录：
   - 已通过 → 返回「已是好友」；
   - 已读/已拒绝/已过期 → 复用记录，状态回写 `UNREAD`、更新附言，并重新注册过期任务。

过期链路：

```mermaid
flowchart LR
    A["friend-request-creation-topic"] --> B["FriendRequestExpirationEnqueuer<br/>ZADD friend-request-expire-zset"]
    B --> C["FriendRequestExpirationDispatcher<br/>@Scheduled 1s + ShedLock + Lua 扫描"]
    C --> D["friend-request-expiration-topic"]
    D --> E["FriendRequestExpirationExecutor<br/>UNREAD/READ → EXPIRED"]
```

### 3.5 通过申请 → 建立好友与会话

[FriendServiceImpl.addFriend](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/FriendServiceImpl.java#L690-L730)

1. 校验双方用户。
2. 创建**双向** `friend` 记录（`A→B`、`B→A`）。
3. 新建 `session`（type=0 单聊），雪花 ID。
4. 写两条 `user_session`（role=2）。
5. Kafka 通知申请者（type=102 新会话），返回 `ModifyFriendApplicationResponse`（含 sessionId）。

删除好友：删除双向申请记录、双向好友记录、双方共同的单聊会话与 `user_session`，并清除双向好友状态缓存。

### 3.6 群聊

**创建群**（[SessionServiceImpl.createGroup](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/SessionServiceImpl.java#L90-L138)）：

1. 校验创建者状态正常。
2. 过滤掉非创建者好友的成员（记录到 `failedMemberIds`）。
3. 生成群名（成员昵称拼接，最多 16 字符）、默认群头像。
4. 插入 `session`（type=1）。
5. 插入创建者 `user_session`（role=0 群主）与其他成员（role=2）。
6. 给每位成员发 Kafka 通知（type=103）。

**邀请成员**（[GroupServiceImpl.inviteGroup](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/GroupServiceImpl.java#L79-L123)）：

1. 会话必须存在且为群聊。
2. 邀请人必须是群主（role=0）或管理员（role=1）。
3. 被邀请人必须是邀请人好友，且不在群内。
4. 插入 `user_session` 并推送通知，返回成功/失败 ID 列表。

### 3.7 单聊消息权限校验与缓存

[InternalValidationServiceImpl.validateSingleMessage](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/InternalValidationServiceImpl.java#L101-L131)

规则：

- `sender → receiver` 好友记录不存在 → 拒绝（非好友）；
- `sender → receiver` 状态为 `DELETED` → 拒绝（好友已删除）；
- `receiver → sender` 状态为 `BLOCKED` → 拒绝（被对方拉黑）；
- 其余允许。

好友状态缓存：

```text
key   = msg:validate:friend:status:{userId}:{friendId}
value = 0/1/2；非好友为 -1
ttl   = 5 分钟
```

好友关系变更（拉黑/取消拉黑/删除）时，`FriendServiceImpl.evictFriendCache` 会删除双向缓存。

### 3.8 媒体上传与读取

**上传**：`GET /api/user/uploadUrl?fileName=` → `OssUtils.uploadUrl` 生成 MinIO `PUT` 预签名 URL（有效期 `PICTURE_EXPIRE_TIME=3000` 秒），前端直接用 axios `PUT` 到 MinIO，不走网关。

**读取**：[MediaReadService.resolve](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/MediaReadService.java#L37-L51)

1. 校验 `Access-Token` 解析结果与 Redis 当前 token 一致。
2. 从 MinIO 引用解析对象名。
3. `canRead` 校验：
   - 头像：对象名匹配 `数字_数字_...`，且不带 `messageId`，所有登录用户可读；
   - 群/会话图片：当前用户必须是该会话正常成员；
   - 消息图片：比对 `message.message_id + session_id + type=1` 的 `content` 与请求引用一致，防止用会话内消息 ID 取其他对象；
   - 未入库的本地乐观消息：仅允许发送者预览 `chat_{userId}_` 前缀对象。
4. 签发短时 `GET` URL（默认 300 秒，`minio.read-url-expiry-seconds` 可配）。

### 3.9 Netty 节点定位（一致性哈希）

[NettyServiceLocator](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/loadbalancer/NettyServiceLocator.java#L19-L27)：

1. 通过 `DiscoveryClient` 获取 `RealTimeService` 所有实例。
2. `UrlHashLoadBalancer` 用 `ConsistentHash` 按 `userId` 选择实例。
3. 返回 `host:port/ws/netty`。

`ConsistentHash`：每个实例 URL 生成 160 个虚拟节点，FNV-1a 风格哈希，`TreeMap.tailMap` 找顺时针最近节点。这样同一用户稳定落到同一 Netty 节点，连接迁移最少。

---

## 4. 数据实体

| 实体 | 表 | 关键字段 |
| --- | --- | --- |
| `User` | `user` | `user_id`、`email(uk)`、`password`、`nickname`、`avatar`、`state`、`role`、`is_delete` |
| `Friend` | `friend` | 复合主键 `(user_id,friend_id)`、`status` |
| `ApplyFriend` | `apply_friend` | `apply_friend_id`、`sender_id`、`receiver_id`、`message`、`status` |
| `Session` | `session` | `session_id`、`name`、`type(0/1/2)`、`status`、`avatar` |
| `UserSession` | `user_session` | 复合主键 `(user_id,session_id)`、`role(0/1/2)`、`status` |
| `UserBalance` | `user_balance` | `user_id`、`balance`（分） |

字段细节见 [08 数据模型](08-data-model.md#1-mysql-表)。

---

## 5. 配置与依赖

[application-local.yml](file:///workspace/PulseTalk/UserService/src/main/resources/application-local.yml)：

- MySQL、Redis（DB 2，Lettuce 连接池）、Kafka、Nacos；
- `spring.mail`：QQ SMTP（验证码/邮件能力，当前注册流程已不强制验证码）；
- `minio.url/access-key/secret-key`。

[application.yml](file:///workspace/PulseTalk/UserService/src/main/resources/application.yml)：MyBatis-Plus 逻辑删除（`is_delete`）、端口 8104、雪花 `workerId=1`。

---

## 6. 注意事项与风险

1. **密码为无迭代 MD5 + 固定盐**（`UserConstant.PASSWORD_SALT="goat"`），仅适合教学演示；生产应使用 BCrypt/Argon2。
2. **JWT 密钥硬编码**，且 Access Token 无 jti/设备维度，单设备登录完全依赖 Redis 覆盖。
3. **`synchronized(email.intern())`** 只在单实例内有效，多实例并发注册仍需依赖数据库唯一键兜底。
4. **好友列表分页在内存中过滤/切页**（`FriendServiceImpl.getFriends` 先查全量再分页），好友量大时有性能风险。
5. **删除好友会删除单聊会话**，但历史消息仍保留在 `message` 表；是否允许「重新加好友后看历史」需产品确认。
6. **`/api/internal/**` 无鉴权**，依赖网络隔离；公网部署需在网关层屏蔽。
7. **群聊缺乏退群/踢人/解散接口**（`MessageTypeConstant.TYPE_SYSTEM_GROUP_KICK` 已预留但未实现）。
