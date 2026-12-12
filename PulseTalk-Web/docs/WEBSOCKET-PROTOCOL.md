# WebSocket 实时通信协议对接文档

后端服务：`RealTimeService`（Netty 4.2 + `NioEventLoopGroup`，默认端口 `9101`，本地隔离端口 `19101`，路径 `/ws/netty`）。

---

## 一、连接与浏览器握手鉴权

1. **连接地址获取**：登录成功返回 `LoginAndRegisterResponse.nettyUri`（例如 `127.0.0.1:19101/ws/netty`），前端自动拼接协议前缀 `ws://`（HTTPS 下为 `wss://`）。
2. **鉴权兼容机制**：
   - 浏览器原生 `WebSocket` API 不允许设置自定义 HTTP `Authorization` 请求头。
   - 后端 [WebSocketAuthHeader.java](file:///c:/Users/Lenovo/Downloads/AI/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketAuthHeader.java) 与 [NettyService.java](file:///c:/Users/Lenovo/Downloads/AI/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/NettyService.java) 保留原有 `Authorization` Header 鉴权的同时，支持通过 `Sec-WebSocket-Protocol` 传入子协议：
     ```ts
     new WebSocket(wsUrl, ['pulsetalk', `auth.${accessToken}`])
     ```
   - 服务端解析出 `auth.` 后的 JWT 完成与 Redis `access:token:{userId}` 一致性校验后，将请求头归一化为 `pulsetalk`，响应 `101` 时**仅回显 `Sec-WebSocket-Protocol: pulsetalk`**，不会将 JWT 暴露在 URL 或响应头中。

---

## 二、心跳保活协议

- **客户端发送**：每隔 `25s` 发送纯文本帧 `"ping"`（小写）。
- **服务端响应**：[WebSocketHandel.java](file:///c:/Users/Lenovo/Downloads/AI/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketHandel.java) 收到 `"ping"` 后返回 `"pong"`。
- **读空闲超时**：后端 `IdleStateHandler` 读空闲检查；前端断线后采用指数退避重连（`2s -> 4s -> 8s ...` 最大 `30s`），重连前先请求 `GET /api/user/refresh/uri` 获取最新节点。

---

## 三、消息收发 JSON 格式

### 1. 客户端发送聊天消息 (`MessageRequest`)
```json
{
  "sessionId": "2129794693586882560",
  "receiverId": "2129794696522895360",
  "senderId": "2129794692760604672",
  "type": 0,
  "sessionType": 0,
  "body": {
    "content": "你好！",
    "replyId": null
  },
  "clientMessageId": "msg_1796615210_abc123"
}
```
- `type`：`0` 文本、`1` 图片 URL、`2` 表情、`3` 红包。
- `sessionType`：`0` 单聊（需传 `receiverId`）、`1` 群聊、`2` AI 机器人（`receiverId = "111111111"`）。

### 2. 服务端推送聊天消息 (`MessageResponse`)
```json
{
  "messageId": "2129784861177675776",
  "sessionId": "2129784860406059008",
  "senderId": "2129784857910448128",
  "type": 0,
  "sessionType": 0,
  "createdTime": "2026-12-07 11:47:35",
  "clientMessageId": "cid-1796615210",
  "body": {
    "content": "Hello",
    "replyId": null
  }
}
```
- 前端使用 `messageId` 与 `clientMessageId` 做幂等去重，并将乐观消息状态从 `sending` 更新为 `sent`。

### 3. 服务端推送系统通知 (`SystemNotificationMessage`)
- `type = 101`：收到新的好友申请 -> 刷新未读申请数与申请列表。
- `type = 102`：好友通过后创建新单聊会话 -> 自动插入/更新左侧会话列表并刷新好友列表。
- `type = 103`：群聊邀请通知 -> 自动创建群聊会话条目。
