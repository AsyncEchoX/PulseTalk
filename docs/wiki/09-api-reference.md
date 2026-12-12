# 09 · 接口参考

本文列出系统对外 HTTP 接口、WebSocket 协议与服务间内部接口。

---

## 1. 通用约定

### 1.1 统一响应

```json
{
  "code": 200,
  "data": {},
  "message": "ok"
}
```

- `code=200` 为成功；前端拦截器自动脱壳返回 `data`。
- 失败时 `data` 为 `null`，`message` 为可展示文案。
- 少数接口直接返回 `String` / `List` / `Map`（如 `/api/ai/chat`、`/api/message/summary`），不做统一包装。

### 1.2 鉴权头

| Header | 说明 |
| --- | --- |
| `Access-Token` | 访问令牌（30 分钟） |
| `Refresh-Token` | 刷新令牌（7 天） |

- 网关白名单：`/api/user/register`、`/api/user/login/password`、`/api/user/refresh`。
- `40103` 表示 Access Token 过期但 Refresh Token 有效，前端会自动刷新并重放请求。
- `UserIdentityFilter` 会校验路径/查询/Body 中的 `userId`、`senderId`、`creatorId`、`inviterId` 与 Token 主体一致，否则返回 HTTP 403 + `40300`。

### 1.3 大整数

所有雪花 ID 均为 19 位 Long，前端以**字符串**处理，避免精度丢失。

---

## 2. 用户与鉴权（UserService，经网关）

基础路径 `/api/user`。

### POST `/api/user/register`

```json
{ "email": "a@b.com", "password": "Demo123456", "confirmPassword": "Demo123456", "nickname": "小明" }
```

返回 `LoginAndRegisterResponse`：

```json
{
  "userId": 1234567890123456789,
  "email": "a@b.com",
  "nickname": "小明",
  "avatar": "http://minio/pulsetalk/...",
  "gender": 2,
  "description": null,
  "accessToken": "eyJ...",
  "refreshToken": "eyJ...",
  "nettyUri": "127.0.0.1:19101/ws/netty",
  "offlineTime": null
}
```

### POST `/api/user/login/password`

```json
{ "email": "a@b.com", "password": "Demo123456" }
```

返回同上。`offlineTime` 非空时，前端应立即调用离线消息接口。

### GET `/api/user/logout`

Header 携带 `Access-Token`；返回 `true`。删除 Redis 中双 Token。

### POST `/api/user/refresh`

Header 携带 `Refresh-Token`；返回：

```json
{ "accessToken": "eyJ...", "refreshToken": "eyJ..." }
```

### GET `/api/user/refresh/uri?userId=`

返回新的 `nettyUri`（用于重连时重新定位节点）。

### GET `/api/user/uploadUrl?fileName=`

返回：

```json
{ "uploadUrl": "http://minio/...?X-Amz-Signature=...", "downloadUrl": "http://minio/pulsetalk/xxx" }
```

前端用 `PUT` 直传 `uploadUrl`。

### POST `/api/user/media/read-url`

Header `Access-Token`，Body：

```json
{ "reference": "http://minio/pulsetalk/chat_1_...png", "sessionId": 123, "messageId": 456 }
```

返回：

```json
{ "url": "http://minio/...signature...", "expiresInSeconds": 300 }
```

### POST `/api/user/update/avatar`

```json
{ "userId": 123, "uri": "http://minio/pulsetalk/123_...png" }
```

### GET `/api/user/get/nickname?sessionId=`

返回 `{"111111111":"脉语AI助手","123":"小明"}`。

---

## 3. 会话与群聊（UserService）

### GET `/api/user/get/sessions?userId=`

返回该用户加入的全部 `sessionId` 数组（字符串）。

### GET `/api/user/get/receivers?sessionId=`

返回会话成员 `userId` 数组。

### POST `/api/group`

```json
{ "creatorId": 123, "memberIds": [456, 789] }
```

返回：

```json
{
  "creatorId": "123",
  "sessionId": "999",
  "sessionName": "小明、小红",
  "sessionType": 1,
  "avatar": "http://...",
  "failedMemberIds": []
}
```

### POST `/api/group/invite`

```json
{ "sessionId": 999, "inviterId": 123, "inviteeIds": [111, 222] }
```

返回 `{ "successIds": [...], "failedIds": [...] }`。仅群主/管理员可邀请。

---

## 4. 联系人（UserService）

基础路径 `/api/contact`，路径中的 `{userId}` 必须与 Token 主体一致。

| 方法 | 路径 | 参数 | 返回 |
| --- | --- | --- | --- |
| GET | `/{userId}/user/search` | `keyword`（手机号或邮箱） | `FriendDetailVO` |
| GET | `/{userId}/friend` | `pageNum`、`pageSize`、`key`（可选） | `PageResponse<FriendDTO>` |
| GET | `/{userId}/friend/{friendId}` | — | `FriendDetailVO` |
| POST | `/{userId}/friend/{receiverId}` | Body `{ "msg": "你好" }` | `Boolean` |
| DELETE | `/{userId}/friend/{friendId}` | — | `Boolean` |
| POST | `/{userId}/block/{friendId}` | — | `Boolean` |
| DELETE | `/{userId}/block/{friendId}` | — | `Boolean` |
| GET | `/{userId}/apply` | `pageNum`、`pageSize` | `PageResponse<ApplyFriendDTO>` |
| GET | `/{userId}/applyCount` | — | `{ "count": 3 }` |
| POST | `/{userId}/application/{status}` | Body `{ "receiveuserIds": ["456"] }`；`status`：1 通过 / 2 拒绝 / 3 已读 | 通过时返回 `{sessionId,...}`，否则 `null` |

`FriendDetailVO`：

```json
{
  "userId": "456",
  "nickname": "小红",
  "avatar": "http://...",
  "email": "x@y.com",
  "phone": null,
  "signature": "hi",
  "gender": 2,
  "sessionId": "999",
  "status": 0
}
```

`status`：-1 非好友 / 0 好友 / 1 拉黑 / 2 删除。

---

## 5. 消息（OfflineDataService）

基础路径 `/api/message`。

### POST `/api/message/offline`

```json
{ "userId": 123, "offlineTime": 1735689600000 }
```

返回按会话分组：

```json
{
  "999": [ { "messageId": "...", "senderId": "...", "type": 0, "body": { "content": "hi" }, "createdTime": "2026-01-01 10:00:00" } ]
}
```

### POST `/api/message/history`

```json
{ "sessionId": 999, "beforeTime": 1767225600000, "beforeMessageId": 123, "limit": 20 }
```

返回 `MessageResponse[]`，按时间倒序（新的在前）。首次加载通常传 `beforeTime = now + 60000`。

- `beforeMessageId` 可空；为空时按 `created_time < beforeTime` 严格小于。
- 同秒多条消息会通过 `(created_time, message_id)` 双游标继续翻页。

`MessageResponse`：

```json
{
  "sessionId": "999",
  "senderId": "123",
  "messageId": "1767225599999999999",
  "clientMessageId": "msg-1767225599000-ab12",
  "type": 0,
  "sessionType": 0,
  "createdTime": "2026-01-01 10:00:00",
  "nickname": "小明",
  "avatar": "http://...",
  "role": 2,
  "body": { "content": "你好", "caption": null, "replyId": null }
}
```

### POST `/api/message/summary`

```json
{ "sessionId": 999, "hours": 24, "senderId": 123 }
```

返回 AI 生成的摘要字符串（非 `BaseResponse` 包装时为 `BaseResponse<String>`）。

---

## 6. 红包（RedPacketService）

基础路径 `/api/chat/redPacket`。

### POST `/send`

```json
{
  "sessionId": 999,
  "receiverId": 456,
  "senderId": 123,
  "type": 3,
  "sessionType": 0,
  "body": {
    "redPacketType": 0,
    "totalAmount": 10.00,
    "totalCount": 1,
    "redPacketWrapperText": "恭喜发财"
  },
  "clientMessageId": "rp-1767225599000-ab12"
}
```

返回：

```json
{ "redPacketId": "111", "messageId": "222" }
```

限制：单聊仅普通红包且必须传 `receiverId`（后端未强制 `totalCount=1`，前端固定 1 个）；群聊数量 ≤ 成员数；金额 0.01–200 元；3 秒内同参数防重。

### POST `/receive`

```json
{ "userId": 456, "redPacketId": 111 }
```

返回：

```json
{ "status": 0, "amount": 5.23, "message": "恭喜您，领取成功" }
```

`status`：0 未领完 / 1 已领完 / 2 已过期 / -1 不存在。

### GET `/?redPacketId=&pageNum=1&pageSize=10`

返回 `RedPacketDetailVO`：红包基本信息 + `receiveRecords[]`（领取人昵称/头像/金额/时间）+ `receivedCount`/`receivedAmount`。

### GET `/basic?redPacketId=`

返回 `RedPacketBasicVO`（不含领取记录）。

---

## 7. AI（AiService）

基础路径 `/api/ai`。

### POST `/chat`

```json
{ "sessionId": 999, "userId": 123, "prompt": "你好", "image": null }
```

返回纯文本字符串。

### POST `/streamChat`

同入参，返回 `text/event-stream`（`Flux<String>`）。

### POST `/insert`

```json
{ "question": "如何发红包？", "answer": "在输入框点击红包按钮...", "sourceName": "PulseTalk.md" }
```

### GET `/summary?historyLog=`

返回摘要文本。

---

## 8. WebSocket 协议

### 8.1 握手

```text
ws://{host}:{nettyPort}/ws/netty
Sec-WebSocket-Protocol: pulsetalk, auth.{accessToken}
```

- 服务端优先读 `Authorization` 头；浏览器场景从 `Sec-WebSocket-Protocol` 中提取 `auth.` 前缀的 Token。
- 校验 JWT + Redis 中当前 Access Token；失败直接关闭连接。
- 鉴权成功后服务端把子协议重写为 `pulsetalk` 完成握手。

### 8.2 心跳

| 方向 | 内容 | 频率 |
| --- | --- | --- |
| 客户端 → 服务端 | 文本帧 `ping` | 25 秒 |
| 服务端 → 客户端 | 文本帧 `pong` | 收到 ping 即回 |
| 服务端空闲检测 | `IdleStateHandler(600000,0,0)` | 600 秒读空闲则断开 |

### 8.3 客户端发送聊天消息

```json
{
  "sessionId": 999,
  "receiverId": 456,
  "senderId": 123,
  "type": 0,
  "sessionType": 0,
  "body": {
    "content": "你好",
    "caption": null,
    "replyId": null
  },
  "clientMessageId": "msg-1767225599000-ab12"
}
```

约定：

- `senderId` 会被服务端以连接身份覆盖。
- `messageId`、`createdTime` 由服务端生成，客户端无需传。
- `receiverId`：单聊/AI 必填；群聊不需要。
- `clientMessageId`：前端本地幂等与乐观消息匹配用。

### 8.4 服务端推送聊天消息

```json
{
  "sessionId": 999,
  "senderId": 456,
  "messageId": "1767225600000000001",
  "clientMessageId": "msg-...",
  "type": 0,
  "sessionType": 0,
  "createdTime": "2026-01-01 10:00:01",
  "nickname": "小红",
  "avatar": "http://...",
  "body": { "content": "你好呀" }
}
```

### 8.5 系统通知

```json
{
  "messageId": "msg_1767225600000_123456789",
  "sessionId": 999,
  "senderId": 0,
  "receiverId": 123,
  "type": 102,
  "sessionType": 0,
  "timestamp": 1767225600000,
  "body": { "sessionName": "小红", "avatar": "http://..." }
}
```

| `type` | 含义 | 前端动作 |
| --- | --- | --- |
| 101 | 新好友申请 | 刷新申请列表/未读数 |
| 102 | 新会话 | 插入会话并切换/提示 |
| 103 | 新群聊 | 插入群会话 |
| 104 | 群踢人 | 移除会话（预留） |

### 8.6 关闭语义

- 客户端登出：`close(1000, 'client logout')`，不再自动重连。
- 异常断开：指数退避重连（2s → 30s），重连前重新获取 `nettyUri`。

---

## 9. 内部服务接口（Feign）

这些接口不应对公网暴露（`/api/internal/**` 在 `UserIdentityFilter` 中放行，依赖网络隔离）。

### 9.1 UserService → 内部

| 方法 | 路径 | 调用方 | 返回 |
| --- | --- | --- | --- |
| GET | `/api/internal/user/status?userId=` | RedPacketService | `{userId,state,stateName}` |
| GET | `/api/internal/group/memberCount?sessionId=` | RedPacketService（现已改用 receivers） | `{sessionId,memberCount}` |
| GET | `/api/internal/group/isMember?userId&sessionId` | RedPacketService | `{isMember,role}` |
| POST | `/api/internal/validation/single-message` | RedPacketService | `{allowed,errorCode,rejectReason}` |
| GET | `/api/internal/users/batch?userIds=` | RedPacketService | `Map<userId,UserInfosResponse>` |

### 9.2 其他 Feign

| 调用方 | 接口 | 说明 |
| --- | --- | --- |
| RealTimeService | `GET /api/user/get/receivers?sessionId=` | 群成员列表 |
| RealTimeService | `POST /api/ai/chat` | AI 同步回答 |
| OfflineDataService | `GET /api/user/get/sessions?userId=` | 用户会话列表 |
| OfflineDataService | `GET /api/user/get/nickname?sessionId=` | 会话昵称映射 |
| OfflineDataService | `GET /api/ai/summary?historyLog=` | 会话摘要 |
| RedPacketService | `GET /api/user/uploadUrl` 等 | 通过 `UserServiceClient` 统一声明 |

---

## 10. 前端调用对照

见 [07 · 前端 API 映射](07-frontend.md#45-api-映射) 与 [PulseTalk-Web/docs/API-MAPPING.md](file:///workspace/PulseTalk-Web/docs/API-MAPPING.md)。
