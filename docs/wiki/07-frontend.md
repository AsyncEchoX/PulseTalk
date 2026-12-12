# 07 · 前端 PulseTalk-Web

Vue 3 + TypeScript 单页应用，负责登录注册、会话列表、聊天窗口、联系人/好友申请、群聊创建、红包交互与 AI 会话。

- 路径：[PulseTalk-Web](file:///workspace/PulseTalk-Web)
- 技术栈：Vue 3.5（`<script setup>` + Composition API）、TypeScript 5.7、Vite 6、Pinia 2.3、Vue Router 4.5、Element Plus 2.9、axios、json-bigint、SCSS
- 开发端口：`5173`；`/api` 代理到 `http://127.0.0.1:10011`

---

## 1. 工程结构与运行

```text
PulseTalk-Web/
├── index.html
├── vite.config.ts              # @ → src，5173，/api 代理
├── tsconfig*.json
├── .env.development            # VITE_API_PROXY_TARGET / VITE_WS_FALLBACK_URL
├── docs/                       # API-MAPPING.md、WEBSOCKET-PROTOCOL.md、IM前端源码深度讲解.md
└── src/
    ├── main.ts                 # 注册 Pinia / Router / Element Plus
    ├── App.vue
    ├── router/index.ts
    ├── layouts/MainLayout.vue
    ├── views/{Login,Chat,Contact,FriendApply,Settings}/index.vue
    ├── components/
    │   ├── chat/               # SessionList、ChatWindow、MessageInput、MessageBubble、
    │   │                       # RedPacketDialog、RedPacketDetailDialog、CreateGroupDialog、ChatAvatar
    │   ├── contact/AddFriendDialog.vue
    │   └── MediaAvatar.vue
    ├── stores/{user,chat,friend,websocket}.ts
    ├── api/{index,user,session,message,friend,applyFriend,group,redPacket,ai}.ts
    ├── composables/{useWebSocket,useMessage,useMediaUrl}.ts
    ├── utils/{request,auth,json,format}.ts
    ├── config/demoAccounts.ts  # 演示账号、AI_ASSISTANT_ID
    ├── types/{common,user,message,session,friend,redPacket,ai}.ts
    └── assets/styles/
```

| 命令 | 作用 |
| --- | --- |
| `npm install` | 安装依赖 |
| `npm run dev` | 启动开发服务器（5173） |
| `npm run build` | `vue-tsc -b && vite build` 类型检查 + 构建 |
| `npm run preview` | 预览构建产物 |

环境变量：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `VITE_API_BASE_URL` | 空 | 为空时走 Vite 代理；部署时可填网关绝对地址 |
| `VITE_API_PROXY_TARGET` | `http://127.0.0.1:10011` | 开发代理目标（网关） |
| `VITE_WS_FALLBACK_URL` | `ws://127.0.0.1:19101/ws/netty` | 拿不到 `nettyUri` 时的兜底 WS 地址 |

---

## 2. 启动与路由

[main.ts](file:///workspace/PulseTalk-Web/src/main.ts#L10-L20)：`createApp(App)` → `use(createPinia())` → `use(router)` → `use(ElementPlus)` → `mount('#app')`。

[router/index.ts](file:///workspace/PulseTalk-Web/src/router/index.ts#L4-L69)：

| 路径 | 组件 | 说明 |
| --- | --- | --- |
| `/login` | `views/Login` | 登录/注册（`requiresAuth: false`） |
| `/` | `layouts/MainLayout` | 主框架，重定向 `/chat` |
| `/chat` | `views/Chat` | 消息 |
| `/contact` | `views/Contact` | 联系人 |
| `/apply` | `views/FriendApply` | 好友申请 |
| `/settings` | `views/Settings` | 设置 |
| `/:pathMatch(.*)*` | — | 重定向 `/chat` |

守卫：

- 设置 `document.title`。
- `authed = Boolean(getAccessToken() && getStoredUser()?.userId)`。
- 未登录访问受保护页 → `/login`；已登录访问 `/login` → `/chat`。

`MainLayout.vue`：左侧导航 + 顶部状态（WebSocket 连接状态）+ `<router-view>`；挂载时通过 `useWebSocket().setup(nettyUri)` 建立连接，卸载时 `disconnect()`。

---

## 3. 状态管理

### 3.1 user store

[stores/user.ts](file:///workspace/PulseTalk-Web/src/stores/user.ts#L27-L149)

| 成员 | 说明 |
| --- | --- |
| `userInfo` | `LoginAndRegisterResponse`（含 `userId/accessToken/refreshToken/nettyUri/offlineTime/nickname/avatar`） |
| `accessToken` / `refreshToken` | 与 sessionStorage 同步 |
| `isLoggedIn` / `userId` | 计算属性 |
| `login(payload)` / `register(payload)` | 成功后写 store + sessionStorage |
| `logout(notifyServer = true)` | 先尝试服务端登出，失败也清本地 |
| `refreshProfile()` | 用 `getFriendDetail(自己, 自己)` 拉最新资料 |
| `changeAvatar(file)` | 取预签名 URL → `PUT` MinIO → 调 `/update/avatar` |
| `getLatestNettyUri()` | `/api/user/refresh/uri` 重新计算 WS 地址（重连前调用） |
| `syncTokenFromStorage()` | 刷新 Token 后同步到 ref |

### 3.2 chat store（核心）

[stores/chat.ts](file:///workspace/PulseTalk-Web/src/stores/chat.ts)

| state | 说明 |
| --- | --- |
| `sessions` | `ChatSession[]`，按最近消息排序 |
| `activeSessionId` | 当前会话 |
| `messagesMap` | `sessionId → ChatMessage[]` |
| `hasMoreMap` | 是否还有更多历史 |
| `imageRequests` | AI 会话图片请求 → `clientMessageId` 关联，用于把 AI 回复挂到对应图片 |
| `loadingSessions/loadingMessages/loadingMore` | 加载态 |

| 方法 | 说明 |
| --- | --- |
| `initSessions()` | 并行拉好友列表 + 会话 ID，构建单聊/群聊/AI 会话；补最新一条消息；按 `offlineTime` 拉离线消息并累加未读 |
| `selectSession(id)` | 清未读、拉首页历史（`beforeTime = now + 60s`） |
| `loadMoreHistory(id)` | 用当前最早消息的 `(timestamp, messageId)` 作双游标 |
| `sendChatMessage(session, type, content, replyId, caption)` | 生成 `clientMessageId` → 乐观插入 `sending` → WS 发送 |
| `retryMessage(msg)` | 失败消息重发（`rawPayload`） |
| `sendImageMessage(session, file, caption)` | 预签名上传 → 以 URL 作为图片消息 content |
| `sendRedPacketMessage(session, body)` | 调红包 HTTP 接口（AI 会话禁止） |
| `summarizeSession(id, hours)` | 调 `/api/message/summary` |
| `handleIncomingChatMessage(raw)` | 归一化、去重、替换乐观消息、更新会话预览与未读 |
| `handleIncomingSystemNotification(notice)` | 101 新申请 / 102 新会话 / 103 新群聊 / 104 踢人 |
| `reset()` | 登出清理 |

**消息归一化** [normalizeMessage](file:///workspace/PulseTalk-Web/src/stores/chat.ts#L75-L94)：

- `timestamp` 由 `parseTimestamp` 解析（兼容毫秒字符串、`yyyy-MM-dd HH:mm:ss`、ISO）。
- `localKey = messageId || clientMessageId`。
- AI 消息 `senderId === AI_ASSISTANT_ID` 时补 AI 昵称/头像。

**排序** [compareMessages](file:///workspace/PulseTalk-Web/src/stores/chat.ts#L95-L138)：

1. 优先 `timestamp`；
2. 同毫秒用 Snowflake `messageId` 字符串比较（长度不同先比长度）；
3. 无 `messageId` 的乐观消息用 `clientMessageId` 时间戳；
4. 最后保证稳定顺序。

**去重** [upsertMessageIntoList](file:///workspace/PulseTalk-Web/src/stores/chat.ts#L153-L179)：

- 有 `messageId`：按 `messageId` 命中。
- 无 `messageId`：按 `clientMessageId + senderId` 命中（用于服务端回推替换本地乐观消息）。
- AI 回复特殊处理：若 `clientMessageId` 命中某条图片请求，则挂到该请求下并结束「分析中」状态。

### 3.3 friend store

[stores/friend.ts](file:///workspace/PulseTalk-Web/src/stores/friend.ts)

| 方法 | 说明 |
| --- | --- |
| `fetchFriends(key)` | 分页拉好友（内部按页循环直到取完） |
| `fetchFriendDetail(id)` | 好友详情（含 sessionId、关系状态） |
| `searchUserByKeyword(kw)` | 手机号/邮箱搜索 |
| `applyFriend(id, msg)` | 发送好友申请 |
| `fetchApplications()` / `fetchUnreadCount()` | 申请列表 / 未读数 |
| `handleApplication(id, status)` | 通过/拒绝/已读 |
| `removeFriend` / `toggleBlockFriend` | 删除 / 拉黑切换 |
| `createGroupSession(memberIds)` | 建群 |

### 3.4 websocket store

见下一节。

---

## 4. 请求层

[utils/request.ts](file:///workspace/PulseTalk-Web/src/utils/request.ts)

### 4.1 axios 实例

- `baseURL = VITE_API_BASE_URL || ''`，`timeout = 30s`。
- `transformResponse`：对 JSON 文本调用 `parseBigIntJson`（`json-bigint`，`storeAsString: true`），把 19 位雪花 ID 转为字符串，**避免 JS Number 精度丢失**。

### 4.2 请求拦截器

- 自动注入 `Access-Token`、`Refresh-Token` 两个请求头。

### 4.3 响应拦截器

```mermaid
flowchart TB
    A["HTTP 响应"] --> B{"业务 code == 200?"}
    B -->|是| C["直接返回 data（脱壳）"]
    B -->|40100/40104| D["清登录态 → /login"]
    B -->|其他| E["ElMessage.error + reject"]
    A --> F{"HTTP 401 且 code==40103?"}
    F -->|是| G{"已有刷新在途?"}
    G -->|是| H["进入 pendingQueue 等待新 Token 后重放"]
    G -->|否| I["doRefreshToken → processQueue → 重放原请求"]
    I -->|失败| J["清登录态 → /login"]
    F -->|否| K["401 → 跳登录；其他 → 提示错误"]
```

- **并发刷新去重**：`isRefreshing` + `pendingQueue`，避免 N 个 401 触发 N 次刷新。
- **只重试一次**：`originalConfig._retry` 标记。
- 刷新请求本身用裸 `axios.post`（不走拦截器），避免递归。

### 4.4 Auth 存储

[utils/auth.ts](file:///workspace/PulseTalk-Web/src/utils/auth.ts#L1-L44)：使用 **sessionStorage**（`pulsetalk_access_token` / `pulsetalk_refresh_token` / `pulsetalk_user_info`）。

设计意图（注释）：标签页级隔离，同一浏览器两个标签页可分别登录 demo1/demo2 做双人互聊测试。

### 4.5 API 映射

| 文件 | 函数 → 后端路径 |
| --- | --- |
| `api/user.ts` | `loginByPassword` → `POST /api/user/login/password`；`registerByEmail` → `POST /api/user/register`；`logoutApi` → `GET /api/user/logout`；`refreshTokenApi` → `POST /api/user/refresh`；`refreshNettyUri` → `GET /api/user/refresh/uri`；`getUploadUrl` → `GET /api/user/uploadUrl`；`getMediaReadUrl` → `POST /api/user/media/read-url`；`updateAvatar` → `POST /api/user/update/avatar` |
| `api/session.ts` | `getUserSessionIds` → `GET /api/user/get/sessions`；`getSessionReceivers` → `GET /api/user/get/receivers`；`getSessionNicknames` → `GET /api/user/get/nickname` |
| `api/message.ts` | `getOfflineMessages` → `POST /api/message/offline`；`getHistoryMessages` → `POST /api/message/history`；`getSessionSummary` → `POST /api/message/summary` |
| `api/friend.ts` | `searchUser`、`getFriendList`、`getFriendDetail`、`deleteFriend`、`blockFriend`、`unblockFriend` → `/api/contact/**` |
| `api/applyFriend.ts` | `sendFriendRequest`、`getApplyList`、`getUnreadApplyCount`、`modifyApplicationStatus` → `/api/contact/**` |
| `api/group.ts` | `createGroup` → `POST /api/group`；`inviteGroup` → `POST /api/group/invite` |
| `api/redPacket.ts` | `sendRedPacket`、`receiveRedPacket`、`getRedPacketDetail` → `/api/chat/redPacket/**` |
| `api/ai.ts` | `sendAiChat` → `POST /api/ai/chat`（前端主链路实际走 WS，AI 会话由 RealTimeService 转发） |

---

## 5. WebSocket 层

### 5.1 websocket store

[stores/websocket.ts](file:///workspace/PulseTalk-Web/src/stores/websocket.ts)

| 能力 | 实现 |
| --- | --- |
| URL 构建 | `buildWsUrl(uri)`：已带 `ws://`/`wss://` 直接用；否则按页面协议补 `ws(s)://`；无 `nettyUri` 用 `VITE_WS_FALLBACK_URL` |
| 连接 | `new WebSocket(url, ['pulsetalk', 'auth.' + accessToken])` |
| 心跳 | 每 25s 发送 `"ping"`，服务端回 `"pong"`（`pong` 不派发） |
| 重连 | 指数退避 `min(2000 * 2^(n-1), 30000)`；重连前调用 `getLatestNettyUri()` 重新定位 Netty 节点 |
| 状态 | `disconnected / connecting / connected / reconnecting` |
| 消息分发 | `type ∈ {101,102,103,104}` → 通知监听器；其余 → 聊天监听器 |
| 订阅 | `onChatMessage` / `onSystemNotification` 返回取消函数 |
| 发送 | `sendJson(payload)`：未连接返回 `false`（由调用方标记失败） |

解析使用 `parseBigIntJson`，因此 WS 中的雪花 ID 也是字符串。

### 5.2 全局订阅

[composables/useWebSocket.ts](file:///workspace/PulseTalk-Web/src/composables/useWebSocket.ts#L11-L50)：

- `setup(nettyUri)`：先解绑旧监听，再注册 chat/notification 两个监听并 `connect`。
- 模块级 `stopChatSub/stopNoticeSub` 保证「全局只注册一次」，避免重复渲染时重复入队。

### 5.3 消息组件

| Composable | 作用 |
| --- | --- |
| `useMessage()` | 暴露当前会话/消息/加载态 + `sendText/sendEmoji/sendImage/sendRedPacket/retry/loadMore` |
| `useMediaUrl(ref, scope)` | 私有桶图片：判断是否 `.../pulsetalk/` 引用 → 调 `/media/read-url` 换签名 URL；支持过期刷新与一次错误重试；对「WS 先到、落库未完成」的情况做 `0/150/400/1000ms` 退避重试 |

---

## 6. 视图与组件

| 文件 | 职责 |
| --- | --- |
| `views/Login/index.vue` | 登录/注册切换、表单校验、演示账号快捷填充；成功后 `chatStore.initSessions()` 并建立 WS |
| `views/Chat/index.vue` | 会话列表 + 聊天窗口双栏；移动端用 `show-detail` 切换；承载加好友/建群弹窗 |
| `views/Contact/index.vue` | 好友列表、搜索、好友详情、删除/拉黑、发起会话 |
| `views/FriendApply/index.vue` | 好友申请列表、通过/拒绝/标记已读 |
| `views/Settings/index.vue` | 个人资料、头像上传、退出登录 |
| `layouts/MainLayout.vue` | 侧边导航、连接状态、`useWebSocket` 生命周期 |
| `components/chat/SessionList.vue` | 会话搜索、未读徽标、右键/下拉菜单（加好友、建群）；`emits: select/addFriend/createGroup` |
| `components/chat/ChatWindow.vue` | 头部（名称/成员数/摘要按钮）、消息滚动加载、输入区、红包弹窗；`emits: back` |
| `components/chat/MessageInput.vue` | 文本/表情/图片/红包入口；图片预览、拖拽上传、AI 图片提问；`props: isAiSession/wsConnected/uploadingImage/analyzing/sendImage`；`emits: sendText/openRedPacket` |
| `components/chat/MessageBubble.vue` | 文本/表情/图片/红包气泡、引用回复、发送状态与重试；`props: message/isSelf/compact/showTimeDivider/showSenderName/senderName/senderAvatar`；`emits: retry/openRedPacket` |
| `components/chat/RedPacketDialog.vue` | 发红包表单（群聊可选类型/个数，单聊固定普通红包；金额 0.01–200 元） |
| `components/chat/RedPacketDetailDialog.vue` | 打开即尝试领取 → 展示详情（领取记录、金额、状态） |
| `components/chat/CreateGroupDialog.vue` | 选择好友建群；`emits: created` |
| `components/chat/ChatAvatar.vue` | 头像/群头像/AI 标识占位 |
| `components/contact/AddFriendDialog.vue` | 搜索用户 + 发送申请 |
| `components/MediaAvatar.vue` | 私有图片头像：内部使用 `useMediaUrl` 换签名 URL |

---

## 7. 类型

| 文件 | 关键类型 |
| --- | --- |
| `types/message.ts` | `MessageType` 枚举（0/1/2/3、101-104）、`MessageBody`、`MessageRequestPayload`、`MessageResponse`、`ChatMessage`（含 `localKey/timestamp/sendStatus/rawPayload`）、`SystemNotificationMessage` |
| `types/session.ts` | `SessionType`（0 单聊/1 群聊/2 机器人）、`ChatSession` |
| `types/common.ts` | `BaseResponse`、`PageResponse`、`API_SUCCESS_CODE=200`、`ERROR_CODE_NOT_LOGIN=40100`、`ERROR_CODE_TOKEN_EXPIRED=40103`、`ERROR_CODE_TOKEN_INVALID=40104` |
| `types/user.ts` | `LoginAndRegisterResponse`、`TokenResponse`、`UploadUrlResponse` |
| `types/friend.ts` / `redPacket.ts` / `ai.ts` | 业务 DTO/VO |

`config/demoAccounts.ts` 定义演示账号与 `AI_ASSISTANT_ID`（与后端 `CommonConstant.AI_ID = 111111111` 对齐）。

---

## 8. 样式与交互约定

- SCSS 变量集中在 `assets/styles/variables.scss`，组件通过 `@use '@/assets/styles/variables.scss' as *;` 使用。
- 响应式：`split-page` 双栏在移动端折叠，通过 `show-detail` 类切换列表/详情。
- 时间展示：`formatShortTime`（当天 `HH:mm`、昨天、月-日、年-月-日）、`formatDividerTime`；相邻消息间隔 ≥5 分钟插入时间分隔。

---

## 9. 注意事项与风险

1. **Token 刷新与 WS 不一致**：HTTP 刷新只更新 sessionStorage，已建立的 WebSocket 仍使用旧 Token；Token 过期后 WS 不会主动重连（服务端 10 分钟读空闲才会断开）。建议在 `setTokens` 后触发 WS 重连。
2. **`userInfo` 是响应式对象但直接写 sessionStorage**，多标签页修改不会同步（sessionStorage 本就是标签页隔离，符合设计）。
3. **`getLatestNettyUri` 失败时回退旧 URI**，若 Netty 节点下线会持续重连失败，需要用户手动刷新页面。
4. **消息顺序依赖客户端时间与 `messageId`**：若服务端时间与客户端时间偏差大，乐观消息可能短暂排错位置，收到回推后纠正。
5. **图片上传直连 MinIO**：预签名 URL 的 Host 必须能被浏览器访问；容器部署时 `MINIO_URL` 需配置为公网/宿主可访问地址。
6. **`initSessions` 对每个会话各发一次 `history?limit=1`**：会话多时请求量较大，可合并为批量接口。
7. **`json-bigint` 把大整数转字符串**：所有 ID 在类型上都是 `string`，与后端 `Long` 交互时勿做数值运算。
8. **无 WebSocket 消息 ACK**：`sendJson` 成功仅代表写入内核缓冲区，服务端 Kafka 投递失败时前端仍显示 `sent`。
