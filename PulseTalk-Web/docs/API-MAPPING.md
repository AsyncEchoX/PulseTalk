# 前后端 API 接口对照与兼容说明文档

所有 HTTP 请求均统一经由 `GateWay`（开发期通过 Vite `/api` 代理转发），请求封装位于 `src/utils/request.ts`，接口模块化定义在 `src/api/` 目录中。

## 一、统一响应与鉴权规则

- **统一响应结构 (`BaseResponse<T>`)**：
  - `code: 200` 表示成功，响应拦截器直接解包返回 `data`。
  - `code: 40100` / `40104` 表示未登录或 Token 无效，清理本地登录态并跳转 `/login`。
  - HTTP `401` 且 `code: 40103` 表示 Access-Token 过期但 Refresh-Token 有效，拦截器自动调用 `POST /api/user/refresh` 刷新双 Token 并重放原请求。
- **64 位雪花 ID 处理**：所有 `Long` 字段均通过 `json-bigint`（`storeAsString: true`）转为 `string`，避免 JavaScript `Number` 精度丢失。

---

## 二、真实接口映射表

| 模块 | 前端方法 (`src/api/`) | HTTP 方法与路径 | 请求参数 | 响应数据类型 | 后端归属 |
|---|---|---|---|---|---|
| 用户认证 | `loginByPassword` | `POST /api/user/login/password` | `{ email, password }` | `LoginAndRegisterResponse` | `UserService` |
| 用户认证 | `registerByEmail` | `POST /api/user/register` | `{ email, password, confirmPassword, nickname }` | `LoginAndRegisterResponse` | `UserService` |
| 用户认证 | `logoutApi` | `GET /api/user/logout` | Header `Access-Token` | `boolean` | `UserService` |
| 用户认证 | `refreshTokenApi` | `POST /api/user/refresh` | Header `Refresh-Token` | `TokenResponse` | `UserService` |
| 用户路由 | `refreshNettyUri` | `GET /api/user/refresh/uri` | `?userId=...` | `string` | `UserService` |
| 文件/头像 | `getUploadUrl` | `GET /api/user/uploadUrl` | `?fileName=...` | `UploadUrlResponse` | `UserService` |
| 文件/头像 | `updateAvatar` | `POST /api/user/update/avatar` | `{ uri, userId }` | `boolean` | `UserService` |
| 会话元信息 | `getUserSessionIds` | `GET /api/user/get/sessions` | `?userId=...` | `string[]` | `UserService` |
| 会话元信息 | `getSessionReceivers` | `GET /api/user/get/receivers` | `?sessionId=...` | `string[]` | `UserService` |
| 会话元信息 | `getSessionNicknames` | `GET /api/user/get/nickname` | `?sessionId=...` | `Record<string, string>` | `UserService` |
| 联系人 | `searchUser` | `GET /api/contact/{userId}/user/search` | `?keyword=...` | `FriendDetailVO` | `UserService` |
| 联系人 | `getFriendList` | `GET /api/contact/{userId}/friend` | `?pageNum=1&pageSize=100&key=` | `PageResponse<FriendDTO>` | `UserService` |
| 联系人 | `getFriendDetail` | `GET /api/contact/{userId}/friend/{friendId}` | 路径参数 | `FriendDetailVO` | `UserService` |
| 联系人 | `deleteFriend` | `DELETE /api/contact/{userId}/friend/{friendId}` | 路径参数 | `boolean` | `UserService` |
| 联系人 | `blockFriend` | `POST /api/contact/{userId}/block/{friendId}` | 路径参数 | `boolean` | `UserService` |
| 联系人 | `unblockFriend` | `DELETE /api/contact/{userId}/block/{friendId}` | 路径参数 | `boolean` | `UserService` |
| 好友申请 | `sendFriendRequest` | `POST /api/contact/{userId}/friend/{receiverId}` | `{ msg }` | `boolean` | `UserService` |
| 好友申请 | `getApplyList` | `GET /api/contact/{userId}/apply` | `?pageNum=1&pageSize=50` | `PageResponse<ApplyFriendDTO>` | `UserService` |
| 好友申请 | `getUnreadApplyCount` | `GET /api/contact/{userId}/applyCount` | 路径参数 | `{ count: number }` | `UserService` |
| 好友申请 | `modifyApplicationStatus` | `POST /api/contact/{userId}/application/{status}` | `{ receiveuserIds: string[] }` | `ModifyFriendApplicationResponse \| boolean` | `UserService` |
| 群聊 | `createGroup` | `POST /api/group` | `{ creatorId, memberIds }` | `CreateGroupResponse` | `UserService` |
| 群聊 | `inviteGroup` | `POST /api/group/invite` | `{ sessionId, inviterId, inviteeIds }` | `InviteGroupResponse` | `UserService` |
| 历史/离线消息 | `getOfflineMessages` | `POST /api/message/offline` | `{ userId, offlineTime }` | `Record<string, MessageResponse[]>` | `OfflineDataService` |
| 历史/离线消息 | `getHistoryMessages` | `POST /api/message/history` | `{ sessionId, beforeTime, limit }` | `MessageResponse[]` | `OfflineDataService` |
| 会话总结 | `getSessionSummary` | `POST /api/message/summary` | `{ hours, sessionId, senderId }` | `string` | `OfflineDataService` |
| 红包 | `sendRedPacket` | `POST /api/chat/redPacket/send` | `RedPacketSendRequest` | `RedPacketSendVO` | `RedPacketService` |
| 红包 | `receiveRedPacket` | `POST /api/chat/redPacket/receive` | `{ userId, redPacketId }` | `ReceiveResultVO` | `RedPacketService` |
| 红包 | `getRedPacketDetail` | `GET /api/chat/redPacket/` | `?redPacketId=...&pageNum=1&pageSize=20` | `RedPacketDetailVO` | `RedPacketService` |
| AI 助手 | `sendAiChat` | `POST /api/ai/chat` | `{ sessionId, userId, prompt }` | `string` | `AiService` |

---

## 三、后端接口缺失及前端真实组装策略说明

1. **无独立会话列表聚合接口**：前端调用 `getFriendList` 获取单聊好友会话，再结合 `getUserSessionIds`、`getSessionReceivers`、`getSessionNicknames` 区分出 AI 会话（含 `111111111`）和群聊会话，并并行请求 `getHistoryMessages(limit=1)` 填充真实最新消息摘要。
2. **无独立修改昵称/个性签名接口**：`UserController` 仅暴露 `/api/user/update/avatar`，故设置页实现了真实头像上传与更换，未虚构昵称或签名修改接口。
3. **无单独查询余额接口**：`RedPacketService` 未暴露个人余额查询接口，用户注册时后端默认初始化 `100000` 分（1000 元）。
4. **短信与邮箱验证码接口已按需求移除**：已移除 `UserController` 中的 `/sendCaptcha`、`/login/code` 与阿里云短信依赖，并开放 `POST /api/user/register` 无验证码注册。
