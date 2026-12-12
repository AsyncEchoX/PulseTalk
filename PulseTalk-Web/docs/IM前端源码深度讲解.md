# 脉语 PulseTalk 前端源码深度讲解

这套教程面向熟悉 Java、Spring Boot、MySQL 和 Redis，正在学习 Vue 3 与 TypeScript 的读者。沿代码跟踪一次登录请求、一条好友申请和一条聊天消息，最后完成独立的功能修改。遇到异常时，先定位它发生在组件、Store、HTTP、WebSocket，还是后端消费与存储。

**阅读方式**。每次打开一到三个文件，先预测执行顺序，再用断点、Network 和 Pinia 面板核对。正文里的项目链路取自当前源码。标为框架能力、静态风险或练习的内容，各自按对应边界理解。

| 学习阶段 | 章节 | 完成标志 |
| --- | --- | --- |
| 启动与状态基础 | 第一至四章 | 能从浏览器入口找到路由组件，解释模板更新、类型边界和刷新后的登录恢复 |
| 状态与通信主线 | 第五至八章 | 能跟完一次登录、一次好友申请、一次历史分页和一次双账号实时发送 |
| 组件与工程 | 第九至十二章 | 能定位一个视图元素对应的组件和样式，独立完成联调与构建 |
| 调试与独立扩展 | 第十三至十四章 | 能区分状态、网络与持久化故障，完成并自测一个小功能 |

## 导读：如何从 Java 后端视角学透这套前端源码

| Java / Spring Boot 概念 | `PulseTalk-Web` 前端对应实现 | 本质差异与注意点 |
|---|---|---|
| `pom.xml` | `package.json` | 定义项目元数据、脚本命令与依赖版本（依赖实际锁死在 `package-lock.json`） |
| Spring IoC 容器启动 (`main`) | `src/main.ts` (`createApp`) | 创建 Vue 根实例，注册 Pinia、Router、Element Plus 并挂载到 `#app` |
| Spring MVC `@Controller` / 拦截链 | `src/router/index.ts`（路由表 + `beforeEach` 守卫） | 前端路由在浏览器内存里切换组件视图，无需每次请求后端返回完整 HTML |
| 服务端全局 `Session` / Redis 缓存 | `src/stores/*.ts`（Pinia Store） | 运行在浏览器单标签页内存中的响应式状态容器。浏览器刷新会重建应用，凭证恢复靠 `sessionStorage` + 重新拉取接口 |
| `RestTemplate` / `OpenFeign` + 拦截器 | `src/utils/request.ts`（Axios 实例 + 拦截器） + `src/api/*.ts` | 浏览器发出的请求受同源策略（CORS）限制；自带基于队列的 401 无感刷新机制 |
| DTO / VO / Enum | `src/types/*.ts`（`interface` / `type` / `enum`） | `interface` 和 `type` 只在静态检查时使用。数字枚举有运行时值。大整数精度由解析代码保证 |
| Netty Channel + `@KafkaListener` | `src/stores/websocket.ts` + `src/composables/useWebSocket.ts` | 浏览器原生 `WebSocket` 不允许自定义 HTTP `Authorization` 头，需通过 `Sec-WebSocket-Protocol` 传 JWT |

---

## 源码扫描总览：目录结构树与核心文件职责矩阵

### 一、工程目录结构树（省略 `node_modules/` 与 `dist/` 的内部文件）

```text
PulseTalk-Web/
├── .env.development              # 本地开发环境变量（Vite 自动读取）
├── .env.development.example      # 环境变量模板（供团队成员复制配置）
├── .gitignore                    # Git 忽略清单
├── index.html                    # 单页应用 (SPA) 唯一 HTML 宿主页
├── package.json                  # npm 依赖与 dev/build/type-check 脚本
├── package-lock.json             # 依赖精确版本锁定文件
├── tsconfig.json                 # TypeScript 根工程引用配置
├── tsconfig.app.json             # 业务代码 TS 编译选项（strict: true, @/* 路径别名）
├── tsconfig.node.json            # Vite 配置文件自身的 TS 检查配置
├── tsconfig.*.tsbuildinfo       # 增量构建信息
├── vite.config.ts                # Vite 开发服务器、@ 别名、SCSS 与 /api 反向代理配置
├── README.md                     # 项目启动与双人联调手册
├── docs/
│   ├── API-MAPPING.md            # HTTP API 接口对照与响应规则文档
│   ├── WEBSOCKET-PROTOCOL.md     # Netty WebSocket 握手、心跳、消息与通知协议文档
│   └── IM前端源码深度讲解.md      # 本文档
└── src/
    ├── main.ts                   # 应用启动入口
    ├── App.vue                   # 根组件（仅承载 <router-view />）
    ├── assets/styles/
    │   ├── variables.scss        # 全局色板 SCSS 变量
    │   └── global.scss           # 全局盒模型、字体与滚动条重置样式
    ├── config/
    │   └── demoAccounts.ts       # 本地预置演示账号配置与 AI_ASSISTANT_ID 常量
    ├── types/                    # TypeScript 数据契约层（对应后端 DTO/VO/Constant）
    │   ├── common.ts             # BaseResponse<T>、PageResponse<T> 与业务状态码常量
    │   ├── user.ts               # 登录、注册、Token、MinIO 上传与头像更新类型
    │   ├── friend.ts             # 好友/申请枚举与 DTO/VO、建群/邀请类型
    │   ├── session.ts            # SessionType 枚举与前端聚合会话模型 ChatSession
    │   ├── message.ts            # MessageType 枚举、聊天消息与系统通知类型
    │   ├── redPacket.ts          # 红包发送、领取与详情类型
    │   ├── ai.ts                 # AI 对话请求类型
    │   └── json-bigint.d.ts      # 第三方库 json-bigint 的 TS 类型声明补充
    ├── utils/                    # 基础工具层
    │   ├── json.ts               # json-bigint 无损解析封装（storeAsString: true）
    │   ├── auth.ts               # 基于 sessionStorage 的 Token 与用户信息存取
    │   ├── format.ts             # 时间解析/格式化、5 分钟时间轴判断、预览文案、clientMessageId 生成
    │   └── request.ts            # Axios 实例、大整数解析、请求加 Token、并发 401 刷新队列
    ├── api/                      # 接口调用层（对应后端 Controller 映射）
    │   ├── index.ts              # 统一导出所有 API 函数
    │   ├── user.ts               # 登录/注册/注销/刷新/MinIO 签名与直传/媒体读 URL/改头像
    │   ├── friend.ts             # 搜索用户/好友列表/详情/删好友/拉黑/解禁
    │   ├── applyFriend.ts        # 发申请/申请列表/未读数/同意拒绝已读
    │   ├── session.ts            # 会话列表 ID、成员 ID、昵称映射查询
    │   ├── message.ts            # 离线消息、历史消息分页、AI 会话总结
    │   ├── group.ts              # 创建群聊、邀请入群
    │   ├── redPacket.ts          # 发红包、抢红包、红包详情
    │   └── ai.ts                 # 同步 AI 对话接口封装（主要对话走 WebSocket）
    ├── router/
    │   └── index.ts              # 路由表、动态页面标题、beforeEach 登录守卫
    ├── stores/                   # Pinia 全局响应式状态层
    │   ├── user.ts               # 用户认证态、个人信息与头像/节点路由操作
    │   ├── friend.ts             # 好友列表、详情与好友申请状态管理
    │   ├── chat.ts               # 会话聚合、多会话消息池、排序去重、系统通知、红包/图片发送
    │   └── websocket.ts          # WebSocket 生命周期、子协议鉴权、心跳、退避重连、事件订阅中心
    ├── composables/              # Vue 3 组合式复用逻辑层
    │   ├── useWebSocket.ts       # 在主布局注册全局唯一 WS 监听并在卸载时清理
    │   ├── useMessage.ts         # 聊天窗口面向消息发送/重试/分页的精简门面
    │   └── useMediaUrl.ts        # 私有 MinIO URL 签名解析、竞态取消、错误重试与过期刷新
    ├── layouts/
    │   └── MainLayout.vue        # 登录后三栏骨架左端：深色导航栏 + WS 状态点 + 全局初始化入口
    ├── views/                    # 路由页面级组件
    │   ├── Login/index.vue       # 登录与无验证码快速注册页 + 演示账号一键切换
    │   ├── Chat/index.vue        # 消息主页面（组合 SessionList + ChatWindow + 弹窗）
    │   ├── Contact/index.vue     # 联系人管理页（列表筛选 + 详情卡片 + 拉黑/删除/发消息）
    │   ├── FriendApply/index.vue # 好友申请列表与同意/拒绝/已读处理页
    │   └── Settings/index.vue    # 个人资料头像修改 + WebSocket 状态诊断与重连页
    └── components/               # 可复用业务组件
        ├── MediaAvatar.vue       # 集成私有 MinIO 签名解析的头像组件
        ├── chat/
        │   ├── SessionList.vue         # 会话列表、搜索过滤与新建入口
        │   ├── ChatWindow.vue          # 聊天主窗口（顶栏、消息视口、AI 总结、分批滚动、弹窗挂载）
        │   ├── MessageBubble.vue       # 单条消息气泡（文本/Emoji/图片/红包/发送状态/重试）
        │   ├── MessageInput.vue        # 输入框（Emoji 选择、图片限制上传、红包按钮、Enter 发送）
        │   ├── RedPacketDialog.vue     # 发红包弹窗（区分单聊普通/群聊拼手气）
        │   ├── RedPacketDetailDialog.vue # 点开红包自动尝试领取 + 展示详情记录
        │   └── CreateGroupDialog.vue   # 勾选好友发起群聊弹窗
        └── contact/
            └── AddFriendDialog.vue     # 搜索用户并发送好友申请弹窗
```

### 二、核心文件职责矩阵

文件路径和调用关系以 src/ 为基准。依赖来自源码中的导入、路由动态加载或模板使用的公共插件。API 文件补充了通过索引文件间接导入的调用者。类型导入属于编译期依赖。

#### 启动与页面

| 文件 | 职责及在 IM 中的作用 | 主要导出 | 调用者 | 依赖 |
| --- | --- | --- | --- | --- |
| [App.vue](../src/App.vue) | 顶层 RouterView，渲染登录页或登录后的布局 | `default SFC` | `main.ts` | `vue-router` |
| [layouts/MainLayout.vue](../src/layouts/MainLayout.vue) | 导航、内层 RouterView、实时连接初始化和退出清理 | `default SFC` | `router/index.ts` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`composables/useWebSocket.ts`、`stores/chat.ts`、`stores/friend.ts`、`stores/user.ts`、`utils/format.ts`、`vue`、`vue-router` |
| [main.ts](../src/main.ts) | 创建 Vue App、注册插件、引入全局样式并挂载页面 | — | `index.html` | `@element-plus/icons-vue`、`element-plus`、`element-plus/dist/index.css`、`pinia`、`App.vue`、`assets/styles/global.scss`、`router/index.ts`、`vue` |
| [router/index.ts](../src/router/index.ts) | 路由表、页面懒加载、标题和登录态重定向 | `default router` | `main.ts`、`utils/request.ts` | `layouts/MainLayout.vue`、`utils/auth.ts`、`views/Chat/index.vue`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Login/index.vue`、`views/Settings/index.vue`、`vue-router` |
| [views/Chat/index.vue](../src/views/Chat/index.vue) | 装配会话列表、聊天窗口、好友与建群弹窗 | `default SFC` | `router/index.ts` | `components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/SessionList.vue`、`components/contact/AddFriendDialog.vue`、`vue` |
| [views/Contact/index.vue](../src/views/Contact/index.vue) | 好友筛选、详情、发消息入口、删除和拉黑 | `default SFC` | `router/index.ts` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`components/chat/CreateGroupDialog.vue`、`components/contact/AddFriendDialog.vue`、`stores/chat.ts`、`stores/friend.ts`、`types/friend.ts`、`utils/format.ts`、`vue`、`vue-router` |
| [views/FriendApply/index.vue](../src/views/FriendApply/index.vue) | 拉取申请与未读数量，处理已读、同意和拒绝 | `default SFC` | `router/index.ts` | `element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`components/contact/AddFriendDialog.vue`、`stores/chat.ts`、`stores/friend.ts`、`types/friend.ts`、`utils/format.ts`、`vue`、`vue-router` |
| [views/Login/index.vue](../src/views/Login/index.vue) | 邮箱登录与注册、表单校验、演示账号填充 | `default SFC` | `router/index.ts` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`config/demoAccounts.ts`、`stores/user.ts`、`utils/format.ts`、`vue`、`vue-router` |
| [views/Settings/index.vue](../src/views/Settings/index.vue) | 个人资料、头像、连接诊断、主动重连和退出 | `default SFC` | `router/index.ts` | `element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`composables/useWebSocket.ts`、`stores/chat.ts`、`stores/friend.ts`、`stores/user.ts`、`stores/websocket.ts`、`utils/format.ts`、`vue`、`vue-router` |

#### 组件

| 文件 | 职责及在 IM 中的作用 | 主要导出 | 调用者 | 依赖 |
| --- | --- | --- | --- | --- |
| [components/MediaAvatar.vue](../src/components/MediaAvatar.vue) | 普通头像、私有媒体解析和默认槽回退 | `default SFC` | `components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/MessageBubble.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/chat/SessionList.vue`、`components/contact/AddFriendDialog.vue`、`layouts/MainLayout.vue`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Settings/index.vue` | `element-plus`、`composables/useMediaUrl.ts` |
| [components/chat/ChatWindow.vue](../src/components/chat/ChatWindow.vue) | 聊天顶栏、消息滚动、输入和红包弹窗协调 | `default SFC` | `views/Chat/index.vue` | `element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`components/chat/MessageBubble.vue`、`components/chat/MessageInput.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/chat/RedPacketDialog.vue`、`composables/useMessage.ts`、`stores/chat.ts`、`stores/user.ts`、`stores/websocket.ts`、`types/redPacket.ts`、`types/session.ts`、`utils/format.ts`、`vue` |
| [components/chat/CreateGroupDialog.vue](../src/components/chat/CreateGroupDialog.vue) | 选择正常好友建群并把新会话写入聊天 Store | `default SFC` | `views/Chat/index.vue`、`views/Contact/index.vue` | `element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`stores/chat.ts`、`stores/friend.ts`、`types/friend.ts`、`types/session.ts`、`utils/format.ts`、`vue` |
| [components/chat/MessageBubble.vue](../src/components/chat/MessageBubble.vue) | 渲染头像、时间、各种消息正文和发送状态 | `default SFC` | `components/chat/ChatWindow.vue` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`composables/useMediaUrl.ts`、`config/demoAccounts.ts`、`types/message.ts`、`utils/format.ts`、`vue` |
| [components/chat/MessageInput.vue](../src/components/chat/MessageInput.vue) | 草稿、Enter 提交、追加表情和选择图片 | `default SFC` | `components/chat/ChatWindow.vue` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`vue` |
| [components/chat/RedPacketDetailDialog.vue](../src/components/chat/RedPacketDetailDialog.vue) | 尝试领取并读取红包详情与领取记录 | `default SFC` | `components/chat/ChatWindow.vue` | `element-plus`、`api/index.ts`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`stores/user.ts`、`types/redPacket.ts`、`utils/format.ts`、`vue` |
| [components/chat/RedPacketDialog.vue](../src/components/chat/RedPacketDialog.vue) | 输入红包参数，父组件通过回调负责提交 | `default SFC` | `components/chat/ChatWindow.vue` | `element-plus`、`types/redPacket.ts`、`types/session.ts`、`vue` |
| [components/chat/SessionList.vue](../src/components/chat/SessionList.vue) | 筛选会话摘要、显示未读及切换会话 | `default SFC` | `views/Chat/index.vue` | `@element-plus/icons-vue`、`element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`stores/chat.ts`、`types/session.ts`、`utils/format.ts`、`vue` |
| [components/contact/AddFriendDialog.vue](../src/components/contact/AddFriendDialog.vue) | 按邮箱或手机号查用户、发送好友申请 | `default SFC` | `views/Chat/index.vue`、`views/Contact/index.vue`、`views/FriendApply/index.vue` | `element-plus`、`assets/styles/variables.scss`、`components/MediaAvatar.vue`、`stores/friend.ts`、`stores/user.ts`、`types/friend.ts`、`utils/format.ts`、`vue` |

#### Store 与组合式函数

| 文件 | 职责及在 IM 中的作用 | 主要导出 | 调用者 | 依赖 |
| --- | --- | --- | --- | --- |
| [composables/useMediaUrl.ts](../src/composables/useMediaUrl.ts) | 解析媒体引用、请求签名并避免旧响应覆盖 | `useMediaUrl` | `components/MediaAvatar.vue`、`components/chat/MessageBubble.vue` | `api/user.ts`、`vue` |
| [composables/useMessage.ts](../src/composables/useMessage.ts) | 封装聊天窗口需要的消息状态、分页和发送动作 | `useMessage` | `components/chat/ChatWindow.vue` | `stores/chat.ts`、`types/message.ts`、`types/session.ts`、`vue` |
| [composables/useWebSocket.ts](../src/composables/useWebSocket.ts) | 维护实时订阅，把两类事件转给聊天 Store | `useWebSocket` | `layouts/MainLayout.vue`、`views/Settings/index.vue` | `stores/chat.ts`、`stores/websocket.ts`、`vue` |
| [stores/chat.ts](../src/stores/chat.ts) | 聚合会话、按会话管理消息、处理游标和实时消息 | `useChatStore` | `components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/SessionList.vue`、`composables/useMessage.ts`、`composables/useWebSocket.ts`、`layouts/MainLayout.vue`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Settings/index.vue` | `pinia`、`api/index.ts`、`config/demoAccounts.ts`、`stores/friend.ts`、`stores/user.ts`、`stores/websocket.ts`、`types/message.ts`、`types/redPacket.ts`、`types/session.ts`、`utils/format.ts`、`vue` |
| [stores/friend.ts](../src/stores/friend.ts) | 共享好友、申请、未读数及对应的 HTTP 动作 | `useFriendStore` | `components/chat/CreateGroupDialog.vue`、`components/contact/AddFriendDialog.vue`、`layouts/MainLayout.vue`、`stores/chat.ts`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Settings/index.vue` | `pinia`、`api/index.ts`、`stores/user.ts`、`types/friend.ts`、`vue` |
| [stores/user.ts](../src/stores/user.ts) | 认证、资料、头像和节点地址的管理 | `useUserStore` | `components/chat/ChatWindow.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/contact/AddFriendDialog.vue`、`layouts/MainLayout.vue`、`stores/chat.ts`、`stores/friend.ts`、`stores/websocket.ts`、`views/Login/index.vue`、`views/Settings/index.vue` | `pinia`、`api/index.ts`、`types/user.ts`、`utils/auth.ts`、`vue` |
| [stores/websocket.ts](../src/stores/websocket.ts) | 浏览器 socket、心跳、退避重连及文本帧分发 | `WsStatus`、`useWebSocketStore` | `components/chat/ChatWindow.vue`、`composables/useWebSocket.ts`、`stores/chat.ts`、`views/Settings/index.vue` | `pinia`、`stores/user.ts`、`types/message.ts`、`utils/auth.ts`、`utils/json.ts`、`vue` |

#### HTTP 接口

| 文件 | 职责及在 IM 中的作用 | 主要导出 | 调用者 | 依赖 |
| --- | --- | --- | --- | --- |
| [api/ai.ts](../src/api/ai.ts) | 同步 AI HTTP 封装，主聊天界面走 WebSocket | `sendAiChat` | `api/index.ts` | `types/ai.ts`、`utils/request.ts` |
| [api/applyFriend.ts](../src/api/applyFriend.ts) | 发送申请、查询申请与未读数、处理状态 | `getApplyList`、`getUnreadApplyCount`、`modifyApplicationStatus`、`sendFriendRequest` | `api/index.ts`、`stores/friend.ts（经 api/index.ts）` | `types/common.ts`、`types/friend.ts`、`utils/request.ts` |
| [api/friend.ts](../src/api/friend.ts) | 搜索用户、好友分页、详情和关系操作 | `blockFriend`、`deleteFriend`、`getFriendDetail`、`getFriendList`、`searchUser`、`unblockFriend` | `api/index.ts`、`stores/friend.ts（经 api/index.ts）`、`stores/user.ts（经 api/index.ts）` | `types/common.ts`、`types/friend.ts`、`utils/request.ts` |
| [api/group.ts](../src/api/group.ts) | 建群与邀请接口，邀请封装尚未接入页面 | `createGroup`、`inviteGroup` | `api/index.ts`、`stores/friend.ts（经 api/index.ts）` | `types/friend.ts`、`utils/request.ts` |
| [api/index.ts](../src/api/index.ts) | 统一重新导出 API 模块 | 重导出 8 个 API 模块 | `components/chat/RedPacketDetailDialog.vue`、`stores/chat.ts`、`stores/friend.ts`、`stores/user.ts` | `api/ai.ts`、`api/applyFriend.ts`、`api/friend.ts`、`api/group.ts`、`api/message.ts`、`api/redPacket.ts`、`api/session.ts`、`api/user.ts` |
| [api/message.ts](../src/api/message.ts) | 离线补拉、历史分页和 AI 会话总结接口 | `getHistoryMessages`、`getOfflineMessages`、`getSessionSummary` | `api/index.ts`、`stores/chat.ts（经 api/index.ts）` | `types/message.ts`、`utils/request.ts` |
| [api/redPacket.ts](../src/api/redPacket.ts) | 发送、领取和查看红包的 HTTP 入口 | `getRedPacketDetail`、`receiveRedPacket`、`sendRedPacket` | `api/index.ts`、`components/chat/RedPacketDetailDialog.vue（经 api/index.ts）`、`stores/chat.ts（经 api/index.ts）` | `types/redPacket.ts`、`utils/request.ts` |
| [api/session.ts](../src/api/session.ts) | 查询会话 ID、成员 ID 和昵称，供前端聚合会话 | `getSessionNicknames`、`getSessionReceivers`、`getUserSessionIds` | `api/index.ts`、`stores/chat.ts（经 api/index.ts）` | `utils/request.ts` |
| [api/user.ts](../src/api/user.ts) | 认证、节点地址、媒体签名、直传及头像更新 | `getMediaReadUrl`、`getUploadUrl`、`loginByPassword`、`logoutApi`、`refreshNettyUri`、`refreshTokenApi`、`registerByEmail`、`updateAvatar`、`uploadFileToMinio` | `api/index.ts`、`composables/useMediaUrl.ts`、`stores/chat.ts（经 api/index.ts）`、`stores/user.ts（经 api/index.ts）` | `axios`、`types/user.ts`、`utils/request.ts` |

#### 数据契约与共享工具

| 文件 | 职责及在 IM 中的作用 | 主要导出 | 调用者 | 依赖 |
| --- | --- | --- | --- | --- |
| [assets/styles/global.scss](../src/assets/styles/global.scss) | 全局盒模型、页面尺寸、字体与滚动条 | — | `main.ts` | `assets/styles/variables.scss` |
| [assets/styles/variables.scss](../src/assets/styles/variables.scss) | 定义导航、列表、品牌色和气泡的 Sass 变量 | Sass 变量 | `assets/styles/global.scss`、`components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/MessageBubble.vue`、`components/chat/MessageInput.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/chat/SessionList.vue`、`components/contact/AddFriendDialog.vue`、`layouts/MainLayout.vue`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Login/index.vue`、`views/Settings/index.vue` | — |
| [config/demoAccounts.ts](../src/config/demoAccounts.ts) | 本地演示账号数据及 AI 助手 ID | `AI_ASSISTANT_ID`、`DEFAULT_DEMO_ACCOUNT`、`DEMO_ACCOUNTS`、`DemoAccount` | `components/chat/MessageBubble.vue`、`stores/chat.ts`、`views/Login/index.vue` | — |
| [types/ai.ts](../src/types/ai.ts) | 同步 AI 请求 DTO | `AiChatRequest` | `api/ai.ts` | — |
| [types/common.ts](../src/types/common.ts) | 统一响应、分页和业务鉴权常量 | `API_SUCCESS_CODE`、`BaseResponse`、`ERROR_CODE_NOT_LOGIN`、`ERROR_CODE_TOKEN_EXPIRED`、`ERROR_CODE_TOKEN_INVALID`、`PageRequest`、`PageResponse` | `api/applyFriend.ts`、`api/friend.ts`、`utils/request.ts` | — |
| [types/friend.ts](../src/types/friend.ts) | 好友、申请、群聊的数据契约和状态枚举 | `APPLICATION_STATUS_TEXT`、`AddFriendRequest`、`ApplyFriendDTO`、`CreateGroupRequest`、`CreateGroupResponse`、`FriendApplicationStatusEnum`、`FriendDTO`、`FriendDetailVO`、`FriendStatusEnum`、`InviteGroupRequest`、`InviteGroupResponse`、`ModifyFriendApplicationRequest`、`ModifyFriendApplicationResponse` | `api/applyFriend.ts`、`api/friend.ts`、`api/group.ts`、`components/chat/CreateGroupDialog.vue`、`components/contact/AddFriendDialog.vue`、`stores/friend.ts`、`views/Contact/index.vue`、`views/FriendApply/index.vue` | — |
| [types/json-bigint.d.ts](../src/types/json-bigint.d.ts) | 补齐第三方 JSON 库的类型声明 | `default jsonBigint`、`json-bigint 模块声明` | `tsconfig.app.json` | — |
| [types/message.ts](../src/types/message.ts) | 区分线上消息、UI 消息、系统通知和查询入参 | `ChatMessage`、`HistoryMessageRequest`、`LocalSendStatus`、`MessageBody`、`MessageRequestPayload`、`MessageResponse`、`MessageType`、`OfflineMessageRequest`、`SessionSummaryRequest`、`SystemNotificationMessage` | `api/message.ts`、`components/chat/MessageBubble.vue`、`composables/useMessage.ts`、`stores/chat.ts`、`stores/websocket.ts`、`utils/format.ts` | — |
| [types/redPacket.ts](../src/types/redPacket.ts) | 红包请求、详情和领取记录等数据类型 | `ReceiveResultVO`、`RedPacketBody`、`RedPacketDetailVO`、`RedPacketReceiveRequest`、`RedPacketReceiveVO`、`RedPacketSendRequest`、`RedPacketSendVO` | `api/redPacket.ts`、`components/chat/ChatWindow.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/chat/RedPacketDialog.vue`、`stores/chat.ts` | — |
| [types/session.ts](../src/types/session.ts) | 定义会话类型和前端聚合的 ChatSession | `ChatSession`、`SessionType` | `components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/RedPacketDialog.vue`、`components/chat/SessionList.vue`、`composables/useMessage.ts`、`stores/chat.ts` | — |
| [types/user.ts](../src/types/user.ts) | 认证、Token、媒体上传及用户资料类型 | `LoginAndRegisterResponse`、`TokenResponse`、`UpdateAvatarRequest`、`UploadUrlResponse`、`UserInfosResponse`、`UserLoginPasswordRequest`、`UserRegisterRequest` | `api/user.ts`、`stores/user.ts`、`utils/auth.ts`、`utils/request.ts` | — |
| [utils/auth.ts](../src/utils/auth.ts) | 以 sessionStorage 管理浏览器的凭证与资料 | `clearAuthStorage`、`getAccessToken`、`getRefreshToken`、`getStoredUser`、`setStoredUser`、`setTokens` | `router/index.ts`、`stores/user.ts`、`stores/websocket.ts`、`utils/request.ts` | `types/user.ts` |
| [utils/format.ts](../src/utils/format.ts) | 时间格式化、会话预览、头像占位及本地消息 ID | `createClientMessageId`、`formatDividerTime`、`formatMessagePreview`、`formatShortTime`、`getAvatarInitial`、`parseTimestamp`、`shouldShowTimeDivider` | `components/chat/ChatWindow.vue`、`components/chat/CreateGroupDialog.vue`、`components/chat/MessageBubble.vue`、`components/chat/RedPacketDetailDialog.vue`、`components/chat/SessionList.vue`、`components/contact/AddFriendDialog.vue`、`layouts/MainLayout.vue`、`stores/chat.ts`、`views/Contact/index.vue`、`views/FriendApply/index.vue`、`views/Login/index.vue`、`views/Settings/index.vue` | `types/message.ts` |
| [utils/json.ts](../src/utils/json.ts) | 无损解析 HTTP 与实时消息中的大整数 | `parseBigIntJson` | `stores/websocket.ts`、`utils/request.ts` | `json-bigint` |
| [utils/request.ts](../src/utils/request.ts) | Axios 客户端、响应解包、刷新令牌与重放请求 | `default service`、`request` | `api/ai.ts`、`api/applyFriend.ts`、`api/friend.ts`、`api/group.ts`、`api/message.ts`、`api/redPacket.ts`、`api/session.ts`、`api/user.ts` | `axios`、`element-plus`、`router/index.ts`、`types/common.ts`、`types/user.ts`、`utils/auth.ts`、`utils/json.ts` |

---

## 第一章：前端项目整体架构

### 1.1 整体分层架构与 Java 对比

**项目实际**。可以按六个职责面阅读前端。图中的导入表达真实依赖，运行链路还包含跨模块调用，例如请求层在认证失效时使用路由。

1. **宿主与配置层**（`index.html`、`vite.config.ts`、`tsconfig.*.json`、`.env.development`）
2. **视图展示层**（`src/layouts/MainLayout.vue`、`src/views/*`、`src/components/*`）
3. **逻辑复用层**（`src/composables/*`）
4. **状态管理层**（`src/stores/*` — Pinia Setup Stores）
5. **接口通信层**（`src/api/*` + `src/utils/request.ts` + WebSocket 通道）
6. **领域契约与基础工具层**（`src/types/*`、`src/utils/*`、`src/config/*`）

组件负责界面和交互，有时也直接调 API，例如红包详情。Pinia 把共享数据和业务动作放在当前浏览器。API 模块像 OpenFeign 客户端那样集中描述远程调用，运行在浏览器时还要考虑同源策略、路由和请求时序。

### 1.2 整体架构图（Mermaid）

```mermaid
flowchart TB
    subgraph Browser["浏览器运行环境 (Single Page Application)"]
        HTML["index.html (#app 容器)"]
        Main["src/main.ts (挂载点)"]
        Router["src/router/index.ts (路由与鉴权守卫)"]
        Layout["MainLayout.vue (左侧导航 + 主舞台)"]

        subgraph ViewsAndComps["视图与业务组件层"]
            Login["Login/index.vue"]
            ChatView["Chat/index.vue (SessionList + ChatWindow)"]
            ContactView["Contact/index.vue"]
            ApplyView["FriendApply/index.vue"]
            SettingsView["Settings/index.vue"]
        end

        subgraph ComposableLayer["Composables 组合式逻辑层"]
            UseWS["useWebSocket.ts"]
            UseMsg["useMessage.ts"]
            UseMedia["useMediaUrl.ts"]
        end

        subgraph StoreLayer["Pinia 全局状态层"]
            UserStore["stores/user.ts"]
            FriendStore["stores/friend.ts"]
            ChatStore["stores/chat.ts"]
            WSStore["stores/websocket.ts"]
        end

        subgraph InfraLayer["通信与基础工具层"]
            ApiModules["src/api/*.ts"]
            AxiosReq["utils/request.ts (Axios + 401 刷新队列)"]
            JsonBig["utils/json.ts (json-bigint)"]
            SessionStore["utils/auth.ts (sessionStorage)"]
        end
    end

    ViteProxy["Vite 本地开发代理"]
    subgraph Backend["脉语 PulseTalk 后端服务与存储"]
        Gateway["GateWay (10011)"]
        Netty["RealTimeService Netty WS (19101 /ws/netty)"]
        MinIO["MinIO 预签名 PUT 与 GET"]
        Users["UserService"]
        Offline["OfflineDataService"]
        Ai["AiService"]
        RP["RedPacketService"]
    end

    HTML --> Main --> Router
    Router --> Login
    Router --> Layout --> ViewsAndComps
    ViewsAndComps --> ComposableLayer
    ViewsAndComps --> StoreLayer
    ComposableLayer --> StoreLayer
    UseMedia --> ApiModules
    StoreLayer --> ApiModules
    ApiModules --> AxiosReq --> JsonBig
    AxiosReq -- "开发期同源 API" --> ViteProxy --> Gateway
    Gateway --> Users
    Gateway --> Offline
    Gateway --> Ai
    Gateway --> RP
    ApiModules -- "预签名上传" --> MinIO
    ViewsAndComps -- "通过签名展示媒体" --> MinIO
    UserStore --> SessionStore
    WSStore -- "Sec-WebSocket-Protocol: pulsetalk, auth.jwt" --> Netty
```

### 1.3 核心模块精确依赖关系图

```mermaid
flowchart LR
    ChatWindow["ChatWindow.vue"] --> UseMessage["useMessage.ts"]
    ChatWindow --> MediaAvatar["MediaAvatar.vue"]
    ChatWindow --> Bubble["MessageBubble.vue"]
    ChatWindow --> Input["MessageInput.vue"]
    ChatWindow --> RPDialog["RedPacketDialog.vue"]
    ChatWindow --> RPDetail["RedPacketDetailDialog.vue"]

    Bubble --> UseMedia["useMediaUrl.ts"]
    MediaAvatar --> UseMedia
    UseMedia --> ApiUser["api/user.ts"]

    MainLayout["MainLayout.vue"] --> UseWS["useWebSocket.ts"]
    UseWS --> WSStore["stores/websocket.ts"]
    UseWS --> ChatStore["stores/chat.ts"]
    UseMessage --> ChatStore

    ChatStore --> FriendStore["stores/friend.ts"]
    ChatStore --> UserStore["stores/user.ts"]
    ChatStore --> WSStore
    ChatStore --> ApiIndex["api/index.ts"]

    FriendStore --> UserStore
    FriendStore --> ApiIndex
    ApiIndex --> ApiUser
    ApiIndex --> ApiMessage["api/message.ts"]
    ApiIndex --> ApiFriend["api/friend.ts"]
    ApiUser --> Request["utils/request.ts"]
    ApiMessage --> Request
    ApiFriend --> Request
    Request --> Router["router/index.ts"]
    Request --> Auth["utils/auth.ts"]
    Request --> Json["utils/json.ts"]
```

### 1.4 浏览器加载项目后发生了什么？（启动流程详解）

不同于服务端渲染（JSP / Thymeleaf 每次请求由后端拼接完整 HTML），Vue 3 是**单页应用（SPA）**。当你在浏览器输入 `http://127.0.0.1:5173` 后，真实发生的过程如下：

```mermaid
sequenceDiagram
    participant B as 浏览器
    participant V as Vite 开发服务器 (5173)
    participant M as src/main.ts
    participant R as Vue Router
    participant L as MainLayout / Login

    B->>V: 1. GET /
    V-->>B: 返回 index.html (几乎为空，仅含 div#app 与 script type="module" src="/src/main.ts")
    B->>V: 2. 按需拉取 ESM 模块 (/src/main.ts, App.vue, router, 依赖库...)
    V-->>B: 实时将 .ts/.vue/.scss 编译为浏览器可执行的标准 ES Module 返回
    B->>M: 3. 执行 src/main.ts
    M->>M: createApp(App)，注册图标与 Pinia
    M->>R: app.use(router) 发起初始导航
    M->>M: 注册 Element Plus 并挂载 App
    R->>R: beforeEach 读取 URL 与 sessionStorage
    alt sessionStorage 中无 Token 或用户信息
        R-->>L: 重定向至 /login (懒加载 Login/index.vue)
    else 已登录且访问受保护页面
        R-->>L: 懒加载 MainLayout.vue 与对应子路由视图 (如 Chat/index.vue)
        L->>L: MainLayout onMounted() -> 建立 WebSocket + 并行初始化会话/未读申请/个人资料
    end
```

#### 逐行剖析 `src/main.ts` 与 `src/App.vue`

`src/main.ts` 的模块顶层代码在浏览器执行。按源码顺序阅读。

```ts
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import 'element-plus/dist/index.css'
import '@/assets/styles/global.scss'
import App from './App.vue'
import router from './router'

const app = createApp(App)

for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

app.use(createPinia())
app.use(router)
app.use(ElementPlus)

app.mount('#app')
```

- 第 5–6 行：样式导入顺序很重要——先引入 Element Plus 基础 CSS，再引入项目自己的 `global.scss`，这样后者才有机会覆盖全局盒模型、字体与滚动条样式。
- 第 10 行：`createApp(App)` 创建 Vue 应用实例（类比 `SpringApplication.run(...)` 创建上下文）。
- 第 12–14 行：把 `@element-plus/icons-vue` 全量注册为全局组件（虽然本项目中多个组件又显式 `import { Search } from '@element-plus/icons-vue'`，全局注册保证了模板直接写图标名也可解析）。
- 第 16–18 行：`app.use(...)` 按插件协议依次挂载 Pinia 状态管理、Vue Router 路由和 Element Plus UI 库。
- 第 20 行：`app.mount('#app')` 把 `App.vue` 渲染出来的真实 DOM 挂载进 `index.html` 的 `<div id="app"></div>` 中。

而 `src/App.vue`（共 5 行）极其干净，只充当“顶层路由出口”：

```vue
<template>
  <router-view />
</template>

<script setup lang="ts"></script>
```

当访问 `/login` 时，`<router-view />` 渲染 `Login/index.vue`；访问 `/chat` 时，`<router-view />` 先渲染父路由 `MainLayout.vue`，而 `MainLayout.vue` 内部的 `<router-view />` 再继续渲染 `Chat/index.vue`。

### 1.5 Vite 在项目中承担什么职责？

查看 `vite.config.ts` 可见 Vite 在本项目中承担 **4 项具体职责**：

1. **开发期按需 ESM 服务与热更新（HMR）**：开发服务器按浏览器请求转换 `.vue`/`.ts` 文件，源码变化时尝试局部热更新。
2. **路径别名解析（`@ -> ./src`）**：通过 `fileURLToPath(new URL('./src', import.meta.url))` 将 `@/stores/chat` 映射到 `src/stores/chat.ts`，避免深层目录出现 `../../../` 地狱。
3. **SCSS 现代编译器接入**：`css.preprocessorOptions.scss.api = 'modern-compiler'` 使用现代 Sass 编译接口处理组件 SCSS。
4. **本地 HTTP 反向代理（消除浏览器 CORS 跨域）**：浏览器访问页面域名是 `http://127.0.0.1:5173`，而后端网关在 `http://127.0.0.1:10011`。Vite 的 `server.proxy['/api']` 把所有 `/api/**` 请求在 Node 层转发给网关并设置 `changeOrigin: true`，浏览器向页面同源发请求，转发发生在开发服务器。

### 1.6 源码导览与动手验证

先读 [index.html](../index.html) 的 ``<div id="app">`` 和模块脚本，再打开 [main.ts](../src/main.ts)，依次给 `createApp`、三个 `app.use` 和 `mount` 加书签。接着从 [App.vue](../src/App.vue) 的 `router-view` 到 [路由表](../src/router/index.ts) 找 `/login` 和父路由 `/`。最后打开 [主布局](../src/layouts/MainLayout.vue)，比对第二个 `router-view` 与 `onMounted`。

Java 开发者可以用 `SpringApplication.run` 理解「先装配，再运行」的顺序。区别在于 Vue App 位于当前浏览器页面，路由出口替换其中一部分 DOM，Pinia 实例也跟随这次页面运行。Spring 应用监听请求的生命周期和浏览器页面生命周期应分别理解。运行 `npm run dev` 后，从无登录态访问 `/chat`，用 Network 的 Doc 和 JS 分类观察 initial HTML 与页面模块，用地址栏和 Elements 核对跳转后的布局。

**小节自测**

1. `index.html` 中的 `#app` 与 `App.vue` 各自提供什么？
2. `app.use(router)` 和 `app.mount('#app')` 对首次导航分别起什么作用？
3. 从 `/chat` 切到 `/contact`，哪一个 `router-view` 的内容变化？落在 `MainLayout` 的逻辑能继续做什么？
4. 为什么浏览器里的 `/api/user/get/sessions` 可以显示前端站点端口，而实际由网关处理？

**小练习**。在本地实验分支只改 `/contact` 的 `meta.title`。访问联系人页、从该页切回聊天页并刷新，分别观察标签标题及路由组件。保留一张标注「谁修改标题」的截图或文字记录。验收时 `npm run type-check` 成功，其他页面标题仍由各自路由记录决定。

**本章收束**。能够画出浏览器入口、两个路由出口、组件、共享状态和请求边界后，第二章开始追踪这些组件怎样把响应式状态变成可见界面。

---

## 第二章：Vue 3 核心知识与项目应用

> 本章共 16 个核心知识点，从 `PulseTalk-Web` 的组件和 Store 进入。仅由框架提供的能力会单独说明。

### 2.1 Vue 3 的基本运行机制（响应式代理 + 虚拟 DOM）

- **概念解释**：Vue 3 的 `reactive` 代理对象读写，`ref` 通过 `.value` 追踪读取和写入。组件渲染读取这些值时建立依赖。当响应式数据变化时，Vue 重新执行渲染函数生成轻量级 JS 对象树（虚拟 DOM），比较前后节点并更新对应 DOM，而非整页重绘。
- **使用场景**：任何状态改变后需要界面自动同步的场景（新消息到达、切换会话、输入草稿、加载动画开关）。
- **项目应用位置**：全项目所有 `.vue` 与 `src/stores/*.ts`。
- **真实代码示例**（`src/views/Chat/index.vue` 第 1–23 行）：
  源码摘录自 [src/views/Chat/index.vue](../src/views/Chat/index.vue) 第 1 行起。

  ```vue
  <template>
    <div class="chat-page">
      <SessionList
        @add-friend="addFriendVisible = true"
        @create-group="createGroupVisible = true"
      />
      <ChatWindow />

      <AddFriendDialog v-model="addFriendVisible" />
      <CreateGroupDialog v-model="createGroupVisible" />
    </div>
  </template>

  <script setup lang="ts">
  import { ref } from 'vue'
  import ChatWindow from '@/components/chat/ChatWindow.vue'
  import CreateGroupDialog from '@/components/chat/CreateGroupDialog.vue'
  import SessionList from '@/components/chat/SessionList.vue'
  import AddFriendDialog from '@/components/contact/AddFriendDialog.vue'

  const addFriendVisible = ref(false)
  const createGroupVisible = ref(false)
  </script>
  ```
- **逐行看**。
  1. 列表的两个事件修改父页状态，聊天窗口仍按自己的 Store 数据渲染。
  2. 两个弹窗通过 `v-model` 分别读取布尔值。`ref(false)` 使初始状态关闭。
  3. 模板赋值时 Ref 的更新进入渲染队列，不需要手动查询窗口 DOM。

- **常见错误**：直接修改非响应式普通变量（例如 `let count = 0; count++`），变量虽然变了，但界面不会重新渲染。
- **练习题**：在 `Chat/index.vue` 增加一个本地普通 `let flag = false` 并在点击按钮时取反，观察界面是否变化，理解为什么必须用 `ref`/`reactive`。

---

### 2.2 Composition API（组合式 API）

- **概念解释**：Vue 3 推荐的逻辑组织方式。不再像 Vue 2 Options API 那样强制把代码拆散到 `data`、`methods`、`computed`、`watch` 等固定选项块中，而是按照“业务功能”把相关状态和函数聚在一起，并可抽离到独立 `.ts` 文件（即 Composables / Setup Store）。
- **使用场景**：复杂页面状态聚合、跨组件复用异步逻辑。
- **项目应用位置**：项目全部组件与 Store 100% 采用 Composition API；跨文件复用体现在 `src/composables/` 和 `src/stores/`。
- **真实代码示例**（`src/composables/useMessage.ts` 第 6–42 行）：
  源码摘录自 [src/composables/useMessage.ts](../src/composables/useMessage.ts) 第 6 行起。

  ```ts
  export function useMessage() {
    const chatStore = useChatStore()

    const currentSession = computed(() => chatStore.activeSession)
    const messages = computed(() => chatStore.activeMessages)
    const loading = computed(() => chatStore.loadingMessages)
    const loadingMore = computed(() => chatStore.loadingMore)
    const hasMore = computed(() => {
      const sid = chatStore.activeSessionId
      return sid ? Boolean(chatStore.hasMoreMap[sid]) : false
    })

    function sendText(session: ChatSession, text: string): boolean {
      const trimmed = text.trim()
      if (!trimmed) return false
      return chatStore.sendChatMessage(session, MessageType.TEXT, trimmed)
    }

    function sendEmoji(session: ChatSession, emoji: string): boolean {
      return chatStore.sendChatMessage(session, MessageType.EMOJI, emoji)
    }

    return {
      currentSession,
      messages,
      loading,
      loadingMore,
      hasMore,
      sendText,
      sendEmoji,
      sendImage: chatStore.sendImageMessage,
      sendRedPacket: chatStore.sendRedPacketMessage,
      retryMessage: chatStore.retryMessage,
      loadMore: () =>
        chatStore.activeSessionId ? chatStore.loadMoreHistory(chatStore.activeSessionId) : Promise.resolve(0)
    }
  }
  ```
- **逐行看**。
  1. `useChatStore()` 取当前 Pinia 实例的共享状态。各 `computed` 暴露当前会话、消息与加载状态。
  2. `hasMore` 先判断有没有会话 ID，再查对应分页状态。
  3. `sendText` 修剪字符串并拒绝空输入。`sendEmoji` 传表情类型，当前输入组件未调用该方法。
  4. 返回对象也暴露历史加载、重发和图片动作。没有活动会话时 `loadMore` 返回已完成的 Promise，调用者仍可统一等待。

- **常见错误**：把 Composable 的调用放在 `if` 条件分支或异步回调里。依赖当前组件实例或生命周期的 Composable 通常在 `<script setup>` 顶层同步调用。纯工具函数没有这一限制。
- **练习题**：查看 `ChatWindow.vue` 第 118–129 行，说明如果不通过 `useMessage()`，直接调 `chatStore` 会让组件代码产生什么变化？

---

### 2.3 `<script setup>` 语法糖

- **概念解释**：单文件组件（SFC）的编译期语法糖。写在 `<script setup>` 顶层的变量、函数与导入的组件，模板 `<template>` 可以直接使用，无需手动写 `export default { setup() { return { ... } } }`。
- **使用场景**：所有 `.vue` 组件与页面。
- **项目应用位置**：全项目 16 个 `.vue` 文件（如 `MainLayout.vue`、`SessionList.vue` 等）。
- **真实代码示例**（`src/components/MediaAvatar.vue` 第 1–12 行）：
  ```vue
  <template>
    <el-avatar :src="url || undefined" @error="retrySignedUrl">
      <slot />
    </el-avatar>
  </template>

  <script setup lang="ts">
  import { useMediaUrl } from '@/composables/useMediaUrl'

  const props = defineProps<{ src?: string | null }>()
  const { url, retrySignedUrl } = useMediaUrl(() => props.src)
  </script>
  ```
- **逐行看**。
  1. `lang="ts"` 指定脚本语言。`defineProps` 是 SFC 编译器可识别的宏。
  2. `useMediaUrl(() => props.src)` 在 setup 中建立监听，返回 Ref 与错误处理方法。
  3. 模板可以读 `url`、`retrySignedUrl`，其中 Ref 在模板中被解包。

- **常见错误**：误在 `<script setup>` 内使用 `this.$router` 或 `this.$emit`——`<script setup>` 中不存在 Vue 2 的组件实例 `this`。
- **练习题**：说出 `MediaAvatar.vue` 为什么不需要写 `components: { ElAvatar }`？

---

### 2.4 `ref` 与 `reactive`（及深度对比）

- **概念解释**：
  - `ref<T>(val)`：创建一个带 `.value` 属性的响应式容器，**既能包装基本类型（`string`/`number`/`boolean`），也能包装对象和数组**。在 `<template>` 中会自动解包（不需要 `.value`），直接持有 Ref 时用 `.value` 读写。Pinia Store 对公开的 Ref 会解包。
  - `reactive<T>(obj)`：直接用 `Proxy` 代理**对象或数组本身**，属性可直接访问而无需 `.value`，但**不能直接包装原始基本类型**。
- **本质差异与项目中为什么这样用**：
  1. `reactive` **不能整体重新赋值替换**：若写 `form = newObj`，会破坏原有 `Proxy` 引用导致视图失去响应；而 `ref` 可以安全替换 `list.value = [...]`。
  2. 因此在本项目中：**接口返回并需要整体替换的数据（如 `friends = ref<FriendDTO[]>([])`、`detail = ref<FriendDetailVO | null>(null)`、单个表单引用 `loginFormRef = ref<FormInstance>()`）全部用 `ref`**；**字段结构固定、只需修改内部属性的多字段表单对象（如 `loginForm`、`registerForm`、红包表单 `form`）才使用 `reactive`**。
- **项目应用位置**：
  - `ref`：`src/stores/chat.ts`、`src/stores/friend.ts`、`src/views/Login/index.vue` 等全项目广泛使用。
  - `reactive`：仅两处表单使用——`src/views/Login/index.vue`（`loginForm`、`registerForm`）与 `src/components/chat/RedPacketDialog.vue`（`form`）。简记为两个文件、三个表单。
- **真实代码示例**（`src/views/Login/index.vue` 第 199–216 行）：
  源码摘录自 [src/views/Login/index.vue](../src/views/Login/index.vue) 第 199 行起。

  ```ts
  const activeTab = ref<'login' | 'register'>('login')
  const selectedDemoId = ref(DEFAULT_DEMO_ACCOUNT.id)
  const errorMsg = ref('')

  const loginFormRef = ref<FormInstance>()
  const registerFormRef = ref<FormInstance>()

  const loginForm = reactive({
    email: DEFAULT_DEMO_ACCOUNT.email,
    password: DEFAULT_DEMO_ACCOUNT.password
  })
  ```
- **逐行看**。
  1. `activeTab` 的显式联合类型约束两个可选标签，另外两个 Ref 分别保存选中卡片和提示。
  2. `loginFormRef` 与 `registerFormRef` 在 DOM 挂载后才有值，调用表单方法前需要检查。
  3. `reactive` 代理 email 和 password 的字段读写。点击账号卡片更新字段，表单对象引用保持稳定。
  4. 对照 Friend Store 的 `friends.value = page.list || []`，这里可以整体替换 Ref 中的数组。

- **常见错误**：对 `reactive` 对象进行解构（`const { email } = loginForm`），解构出的 `email` 是普通字符串，彻底丢失响应式！若必须解构，需用 `toRefs(loginForm)`。
- **练习题**：打开 `src/stores/friend.ts` 第 42 行 `friends.value = page.list || []`，思考如果 `friends` 当初错写成 `reactive<FriendDTO[]>([])`，第 42 行还能正常工作吗？应该怎么改？

---

### 2.5 `computed`（计算属性）

- **概念解释**：根据已有响应式状态**派生**出新的响应式只读（默认）值，具有**惰性求值与结果缓存**机制——依赖不变时多次读取直接返回缓存，不会重复计算。类比 Java 实体类中的只读 getter 方法，但具备自动缓存和视图追踪能力。
- **使用场景**：过滤列表、求和角标、格式化派生状态。
- **项目应用位置**：`SessionList.vue`、`MainLayout.vue`、`MessageInput.vue`、`stores/chat.ts`、`stores/user.ts`。
- **真实代码示例**（`src/components/chat/SessionList.vue` 第 82–88 行）：
  ```ts
  const filteredSessions = computed(() => {
    const q = keyword.value.trim().toLowerCase()
    if (!q) return chatStore.sessions
    return chatStore.sessions.filter(
      (s) => s.name.toLowerCase().includes(q) || s.lastMessage.toLowerCase().includes(q)
    )
  })
  ```
- **逐行看**。
  1. 先读取 `keyword.value` 并标准化。空关键字分支直接复用原列表。
  2. 有关键字时 `filter` 检查会话名或预览，匹配任一条件就保留。
  3. 模板读取其结果。依赖没变化时重复读取可复用缓存，原 Store 不会因筛选被改写。

- **常见错误**：在 `computed` 内部执行副作用（如修改其他状态或发 HTTP 请求）；`computed` 应当保持纯函数语义。
- **练习题**：观察 `src/stores/chat.ts` 第 54–56 行 `totalUnreadCount` 的实现，写出当单聊收到一条非当前活跃会话消息时，左侧导航红点数字是如何联动自动加 1 的。

---

### 2.6 `watch` 与 `watchEffect`

- **概念解释**：
  - `watch(source, callback, options)`：显式监听一个或多个响应式数据源，变化时执行副作用（异步请求、DOM 操作等），且支持 `onCleanup` 清理过期异步任务、支持配置 `immediate` / `flush: 'post'`。
  - `watchEffect(fn)`：**【框架自身能力，当前项目未使用】** 自动收集函数内部读取到的所有依赖，并在依赖变化时重新执行。源码选择的是显式 `watch`。框架对照时可比较同步自动追踪和显式源，特别注意异步函数在首次 `await` 之后才读取的值。
- **使用场景**：切换会话后滚动消息到底部、弹窗打开时重置表单、监听图片地址变化并请求预签名读取链接。
- **项目应用位置**：`ChatWindow.vue`、`RedPacketDialog.vue`、`RedPacketDetailDialog.vue`、`AddFriendDialog.vue`、`CreateGroupDialog.vue`、`composables/useMediaUrl.ts`。
- **真实代码示例**（`src/components/chat/ChatWindow.vue` 第 146–152 行）：
  ```ts
  watch(
    () => [session.value?.sessionId, messages.value.length],
    () => {
      scrollToBottom()
    },
    { flush: 'post' }
  )
  ```
- **逐行解释**：同时监听当前 `sessionId` 和消息数组长度 `messages.value.length`。关键在于 `{ flush: 'post' }`——它告诉 Vue “等这一次新消息的 DOM 真正渲染到页面后再执行回调”，否则 `el.scrollHeight` 还是旧高度，导致无法滚到最底部。另外，在 `src/composables/useMediaUrl.ts` 第 25 行还用到了 `watch` 第三个参数 `onCleanup`，用于在图片引用的消息快速切换时把未完成的异步请求标记 `active = false`，防止旧请求返回结果覆盖新头像。
- **常见错误**：监听一个未包在 getter 函数里的基础属性（例如直接 `watch(props.redPacketId, ...)` 会报 TS 错误且监听失效，必须写成 `() => props.redPacketId`）。
- **练习题**：在 `RedPacketDetailDialog.vue` 第 58–82 行中，为什么同时监听 `[visible.value, props.redPacketId]`？如果只监听 `props.redPacketId`，连续两次点开同一个红包会怎样？

---

### 2.7 生命周期（`onMounted` / `onUnmounted`）

- **概念解释**：组件从创建、挂载到浏览器 DOM、更新直到销毁的钩子函数。类比 Spring Bean 的 `@PostConstruct` 与 `@PreDestroy`。
- **使用场景**：页面加载时发起初始化接口请求、建立 WebSocket 长连接；组件销毁时关闭连接、移除定时器防内存泄漏。
- **项目应用位置**：`MainLayout.vue`、`Contact/index.vue`、`FriendApply/index.vue`。
- **真实代码示例**（`src/layouts/MainLayout.vue` 第 130–141 行）：
  ```ts
  onMounted(async () => {
    ws.setup(userStore.userInfo?.nettyUri)
    await Promise.all([
      chatStore.initSessions(),
      friendStore.fetchUnreadCount(),
      userStore.refreshProfile()
    ])
  })

  onUnmounted(() => {
    ws.disconnect()
  })
  ```
- **逐行解释**：`MainLayout` 挂载时先注册全局 WS 监听并发起连接，随后用 `Promise.all` 并行初始化 3 组首页强依赖数据（缩短首屏等待时间）；当路由跳出主布局（如退出登录）触发销毁时，`onUnmounted` 自动断开 WebSocket 并清理心跳与重连定时器。
- **常见错误**：在 `<script setup>` 顶层同步代码里操作 DOM Ref（如 `msgScrollRef.value.scrollTop`）——此时 DOM 还没挂载，`msgScrollRef.value` 是 `undefined`。
- **练习题**：为什么把 `ws.setup()` 放在 `MainLayout.vue` 而不是 `Chat/index.vue`？（提示：用户切换到 `/contact` 或 `/apply` 页面时还需要接收实时通知吗？）

---

### 2.8 `props`（父向子单向数据流）

- **概念解释**：父组件向子组件传递只读参数。Props 的顶层绑定只读。对象或数组内部仍可能被间接修改，通常用事件请所有者更新，避免难以追踪的共享写入。
- **使用场景**：渲染消息列表时向每条 `MessageBubble` 传入消息对象、是否自己发送、头像地址等。
- **项目应用位置**：`MessageBubble.vue`、`MessageInput.vue`、`MediaAvatar.vue`、`RedPacketDialog.vue`、`RedPacketDetailDialog.vue`。
- **真实代码示例**（`src/components/chat/MessageBubble.vue` 第 97–105 行）：
  ```ts
  const props = defineProps<{
    message: ChatMessage
    isSelf: boolean
    compact: boolean
    showTimeDivider: boolean
    showSenderName: boolean
    senderName: string
    senderAvatar?: string | null
  }>()
  ```
- **逐行解释**：这里采用 TypeScript **基于类型的声明（Type-based declaration）**，`senderAvatar?` 表示可选属性。父组件 `ChatWindow.vue` 通过 `:is-self="msg.senderId === userStore.userId"` 将数据传下来，虽然模板习惯写烤肉串命名 `is-self`，Vue 会自动匹配 TS 中的驼峰命名 `isSelf`。
- **常见错误**：在子组件内部直接给 `props.senderName = 'xxx'` 赋值，运行期会触发只读警告，应改为通知父组件或使用计算属性。
- **练习题**：查看 `MessageInput.vue` 第 76–80 行，找出其中定义了但父组件 `ChatWindow.vue` 目前并未传入的一个可选 prop。

---

### 2.9 `emits`（子向父事件通知）

- **概念解释**：当子组件内部发生按钮点击或表单提交，需要通知父组件执行业务动作时，通过声明并调用 `emit` 派发自定义事件，体现“数据向下，事件向上”。
- **使用场景**：输入框按下发送键通知 `ChatWindow` 发送消息；会话列表点击“添加好友”通知 `Chat` 页面打开弹窗。
- **项目应用位置**：`SessionList.vue`、`MessageInput.vue`、`MessageBubble.vue`。
- **真实代码示例**（`src/components/chat/MessageInput.vue` 第 82–86 行及第 119 行）：
  源码摘录自 [src/components/chat/MessageInput.vue](../src/components/chat/MessageInput.vue) 第 82 行起。

  ```ts
  const emit = defineEmits<{
    sendText: [text: string]
    sendImage: [file: File]
    openRedPacket: []
  }>()
  ```
- **逐行看**。
  1. `sendText` 单参数是字符串，`sendImage` 单参数是浏览器文件。
  2. `openRedPacket: []` 是无载荷事件，父组件持有当前会话。
  3. `submit` 调用 `emit('sendText', text)` 后，父组件的 `@send-text` 开始执行业务。此处不能通过等待 emit 获取父级接口结果。

- **常见错误**：事件载荷参数多传或类型写错，若不写 TS `defineEmits<{ ... }>()` 泛型约束，编译器可能无法发现载荷错误。运行时也不能靠类型声明验证外部事件值。
- **练习题**：跟踪 `MessageBubble.vue` 的 `@retry` 事件：从用户点击“重发”按钮开始，依次经过了哪些文件的哪些函数？

---

### 2.10 父子组件通信（含 `defineModel` 双向绑定）

- **概念解释**：父子通信主要有 3 条路：
  1. `Props + Emits`（标准单向流 + 事件回传）。
  2. `defineModel`（Vue 3.4+ 原生语法糖，底层自动生成 `modelValue` prop 和 `update:modelValue` emit，实现父子双向同步）。
  3. 共享 Pinia Store（多个无直接父子关系的组件直接读取同一份 Store）。
- **使用场景**。父级持有弹窗开关，子级需要在提交后告诉父级关闭。
- **项目应用位置**：4 个业务弹窗 `AddFriendDialog.vue`、`CreateGroupDialog.vue`、`RedPacketDialog.vue`、`RedPacketDetailDialog.vue` 均采用 `defineModel` 控制显隐。
- **真实代码示例**（`src/components/chat/RedPacketDialog.vue` 第 48–53 行与第 83 行）：
  源码摘录自 [src/components/chat/RedPacketDialog.vue](../src/components/chat/RedPacketDialog.vue) 第 48 行起。

  ```ts
  const visible = defineModel<boolean>({ required: true })

  const props = defineProps<{
    sessionType: number
    onSubmit: (body: RedPacketBody) => Promise<void>
  }>()
  ```
- **逐行解释**：`ChatWindow.vue` 的模板里使用 `<RedPacketDialog v-model="rpSendVisible" ... />`。子组件里看似直接修改 `visible.value = false`，由模型 Ref 触发 `update:modelValue` 事件让父组件的 `rpSendVisible` 变为 `false`，既简洁又未破坏单向数据流规范。同时注意第 52 行把异步函数 `onSubmit` 直接作为 prop 传入并 `await props.onSubmit(...)`，这样子组件就能精准等待后端请求完成后才关闭 `submitting` loading 状态与关闭弹窗——这是标准 `emit`（同步发射、无法直接 await 返回 Promise）难以优雅做到的技巧。
- **常见错误**：在弹窗组件里用传统 `props.visible` 然后直接在子组件写 `props.visible = false`。
- **练习题**：对比 `SessionList.vue`（用 `defineEmits` 打开弹窗）和 `RedPacketDialog.vue`（用 `onSubmit` prop），说出什么情况下更适合把回调作为 prop 传入？

---

### 2.11 `provide` 和 `inject`

- **概念与场景**。祖先组件按键提供上下文，后代用同一键从组件树读取。适合表单组、主题、可替换的依赖等。Java 可以借用「按键查找依赖」理解，作用域对应组件树而非整个 Spring 容器。
- **项目位置**。`src/` 没有业务代码直接调用 `provide()` 或 `inject()`。实际入口 [main.ts](../src/main.ts) 通过下面的插件安装片段为应用注册 Pinia 与 Router，相应依赖也由库本身放进 Vue 上下文。不要把库内处理写成业务组件调用。
- **源码片段**。`main.ts` 的插件安装。

```ts
app.use(createPinia())
app.use(router)
app.use(ElementPlus)
```

- **逐行看**。第一行创建并安装当前 Vue App 的 Pinia，之后的组合式函数可以访问 Store。第二行安装 Router，让 `useRoute()`、`useRouter()` 和 `router-view` 在组件树中工作。第三行安装 Element Plus，已注册的组件可被模板解析。这三行复用的是插件机制，业务代码仍通过 Store 或 props 和事件传递状态。
- **常见错误**。把业务数据提供给组件树后，假定它会跨浏览器标签页共享。提供值为普通字符串时，后续普通变量赋值也不会自动成为响应式更新。
- **练习**。在分支上做一个独立教学示例，让假想的聊天设置面板提供只读主题值，气泡读取它。对比把同一个值放在 `MainLayout` 内和放在 Pinia 内的生命周期。先画作用域，再写代码。

---

### 2.12 `v-if` 与 `v-show`

- **概念解释**：两者都控制元素是否显示，但原理截然不同：
  - `v-if` / `v-else-if` / `v-else`：**真正决定组件是否挂载或销毁于 DOM**；条件为 `false` 时，组件内部生命周期不执行、DOM 不存在。
  - `v-show`：**始终挂载在 DOM 中**，仅通过 CSS `display: none` 切换可见性。
- **使用场景**：条件不成立时不该初始化内部请求或无须渲染的结构用 `v-if`（当前项目全部条件渲染均采用 `v-if`）；高频频繁来回切换且不希望销毁内部状态的 DOM（例如复杂表单缓存或高频 Tab）才适合用 `v-show`。
- **项目应用位置**：`ChatWindow.vue`、`MessageBubble.vue`、`Login/index.vue`、`FriendApply/index.vue`、`Contact/index.vue`。
- **真实代码示例**（`src/components/chat/MessageBubble.vue` 第 45–81 行）：
  源码摘录自 [src/components/chat/MessageBubble.vue](../src/components/chat/MessageBubble.vue) 第 45 行起。

  ```vue
  <!-- 图片消息 -->
  <div v-if="message.type === MessageType.IMAGE" class="image-bubble">
    <el-image
      :src="imageUrl"
      :preview-src-list="imageUrl ? [imageUrl] : []"
      fit="cover"
      class="chat-img"
      preview-teleported
      @error="retrySignedUrl"
      @show="refreshIfExpired"
    >
      <template #error>
        <div class="img-error">图片加载失败</div>
      </template>
    </el-image>
  </div>

  <!-- 红包消息 -->
  <div
    v-else-if="message.type === MessageType.RED_PACKET"
    class="redpacket-card"
    @click="emit('openRedPacket', redPacketInfo.redPacketId)"
  >
    <div class="rp-top">
      <div class="rp-icon">¥</div>
      <div class="rp-info">
        <div class="rp-title">{{ redPacketInfo.wrapperText }}</div>
        <div class="rp-sub">点击领取或查看红包</div>
      </div>
    </div>
    <div class="rp-footer">脉语红包</div>
  </div>

  <!-- 文本 / Emoji 消息 -->
  <div v-else class="text-bubble" :class="{ emoji: message.type === MessageType.EMOJI }">
    {{ message.body?.content }}
  </div>
  ```
- **逐行解释**：一条消息永远只属于图片、红包、文本/表情之一，用 `v-if / v-else-if / v-else` 互斥渲染，确保非图片消息不会去挂载 `<el-image>`、触发无意义的资源加载。
- **常见错误**：在同一个标签上同时写 `v-if` 和 `v-for`（Vue 3 中 `v-if` 优先级高于 `v-for`，会导致 `v-if` 读取不到循环变量报错）。本项目在遇到条件过滤列表时（如 `SessionList.vue` 的 `filteredSessions`），先通过 `computed` 过滤数组后再 `v-for`，是最佳实践。
- **练习题**：解释为什么 `Login/index.vue` 第 64 行与第 112 行切换登录/注册表单用了 `v-if / v-else` 而不是 `v-show`？如果换成 `v-show` 会多出什么行为？

**框架对照练习**。用一个独立的 Vue 小组件给同一布尔标志分别绑定 `v-if` 与 `v-show`，在子组件的挂载、卸载钩子中记录事件。项目业务模板使用 `v-if`，演示中的 `v-show` 只用于观察框架行为。

---

### 2.13 `v-for`（列表渲染与 `:key` 的关键意义）

- **概念解释**：类似 Java 模板引擎里的 `for-each` 循环，遍历数组或对象渲染多份 DOM。必须提供唯一且稳定的 `:key` 属性。
- **使用场景**：渲染左侧会话列表、好友列表、聊天消息列表、Emoji 表情网格、红包领取记录。
- **项目应用位置**：`SessionList.vue`、`ChatWindow.vue`、`MessageInput.vue`、`FriendApply/index.vue`、`Contact/index.vue`、`RedPacketDetailDialog.vue`。
- **真实代码示例**（`src/components/chat/ChatWindow.vue` 的消息循环）：
  源码摘录自 [src/components/chat/ChatWindow.vue](../src/components/chat/ChatWindow.vue) 第 59 行起。

  ```vue
  <MessageBubble
    v-for="(msg, idx) in messages"
    :key="msg.localKey"
    :message="msg"
    :is-self="msg.senderId === userStore.userId"
    :compact="isCompact(idx)"
    :show-time-divider="shouldShowTimeDivider(messages[idx - 1]?.timestamp, msg.timestamp)"
    :show-sender-name="session.sessionType === SessionType.GROUP && msg.senderId !== userStore.userId"
    :sender-name="resolveSenderName(msg.senderId, msg.nickname)"
    :sender-avatar="resolveSenderAvatar(msg.senderId, msg.avatar)"
    @retry="retryMessage"
    @open-red-packet="openRedPacketDetail"
  />
  ```
- **逐行看**。
  1. `v-for` 提供消息及下标。下标用于找前一条、计算时间分隔和紧凑布局。
  2. `localKey` 匹配已有气泡。收到服务端 ID 后，合并方法保留旧键。
  3. `is-self` 和发送者资料由父级派生。重发与红包事件再交回父级。

- **常见错误**：用数组索引 `:key="idx"` 渲染动态插入/排序的聊天列表，造成旧气泡状态（例如图片未刷新完的状态）错位复用到另一条消息上。
- **练习题**：查看 `FriendApply/index.vue` 第 15 行，该列表为什么把 `:key` 写成 `` `${item.userId}_${item.time}` `` 而不只写 `item.userId`？

---

### 2.14 `v-model`（表单与组件双向绑定）

- **概念解释**：在原生表单控件（`<input>` / `<textarea>`）或自定义组件上建立“状态 ↔ 输入值”的双向绑定。对于原生文本域，`v-model="draft"` 等价于 `:value="draft" @input="draft = $event.target.value"`。
- **使用场景**：登录表单输入、会话搜索框、聊天草稿输入框、弹窗开关控制。
- **项目应用位置**：`Login/index.vue`、`SessionList.vue`、`MessageInput.vue`、`AddFriendDialog.vue`、`CreateGroupDialog.vue`、`RedPacketDialog.vue`。
- **真实代码示例**（`src/components/chat/MessageInput.vue` 第 49–54 行）：
  ```vue
  <textarea
    v-model="draft"
    class="msg-textarea"
    :placeholder="placeholder"
    @keydown="handleKeydown"
  />
  ```
- **逐行看**。
  1. `v-model="draft"` 同步文本框和草稿 Ref。
  2. `placeholder` 由会话类型派生，`@keydown` 进入快捷键分支。
  3. 表情和发送动作修改草稿，模板随之更新。`preventDefault` 是 Enter 不再插入换行的原因。

- **常见错误**：给非数字输入绑定期望数字类型时不加 `.number` 修饰符，或像第 62 行按钮禁用判断 `:disabled="!draft.trim() || sending"` 如果忘了 `.trim()`，用户只敲空格也能发送。
- **练习题**：查看 `CreateGroupDialog.vue` 第 7–9 行，说明 `<el-checkbox-group v-model="selectedIds">` 和 `<el-checkbox :value="f.userId">` 是如何协同完成多选 ID 收集的？

---

### 2.15 插槽（Slots：默认插槽与具名插槽）

- **概念解释**：允许父组件向子组件内部的“预留占位区（`<slot />`）”注入一段自定义模板结构。类比 Java 中的模板方法模式或策略/回调界面片段。
- **使用场景**：二次封装 UI 组件（如头像文字兜底、Popover 触发器按钮、弹窗页脚按钮区、图片加载失败占位）。
- **项目应用位置**：`MediaAvatar.vue`、`MessageInput.vue`、`MessageBubble.vue`、`RedPacketDialog.vue`、`Settings/index.vue`。
- **真实代码示例 1 — 默认插槽**（`src/components/MediaAvatar.vue` 第 1–5 行）：
  ```vue
  <template>
    <el-avatar :src="url || undefined" @error="retrySignedUrl">
      <slot />
    </el-avatar>
  </template>
  ```
- **真实代码示例 2 — 具名插槽 `#footer` 与 `#reference`**：见 `RedPacketDialog.vue` 第 35–38 行的 `<template #footer>`（向 `el-dialog` 底部注入取消和确认按钮）和 `MessageInput.vue` 第 5–9 行的 `<template #reference>`（告诉 `el-popover` 哪个按钮触发弹窗）。
- **逐行看**。
  1. 头像用解析的 `url`，空值转 `undefined`。
  2. 加载错误交给 `retrySignedUrl`，是否重签由 Composable 跟踪。
  3. `slot` 保留调用者传来的占位模板。`#footer` 和 `#reference` 通过名字把内容放进第三方组件的不同区域。

- **常见错误**：在一个组件里既用 `<template #header>` 又忘记写全 `<template>` 包裹导致被当作默认插槽渲染。
- **练习题**：找出 `Settings/index.vue` 中所有使用 `#header` 具名插槽的位置，并说明它渲染在 Element Plus `<el-card>` 的哪个部分。

---

### 2.16 自定义组件封装

- **概念与场景**。组件封装一段可复用的视图和行为。私有头像解析与失败回退在多个页面重复出现，适合集中处理。
- **项目位置**。[MediaAvatar.vue](../src/components/MediaAvatar.vue) 服务主布局、会话列表、消息气泡、联系人、好友申请等 10 个源码文件，签名逻辑由 [useMediaUrl.ts](../src/composables/useMediaUrl.ts) 复用给头像和聊天图片。
- **真实源码**。`MediaAvatar.vue` 的完整实现。

```vue
<template>
  <el-avatar :src="url || undefined" @error="retrySignedUrl">
    <slot />
  </el-avatar>
</template>

<script setup lang="ts">
import { useMediaUrl } from '@/composables/useMediaUrl'

const props = defineProps<{ src?: string | null }>()
const { url, retrySignedUrl } = useMediaUrl(() => props.src)
</script>
```

- **逐行看**。根节点把解析后的 `url` 交给 Element Plus，并转发加载错误。`slot` 留给调用者提供文字占位。`defineProps` 声明包装组件负责处理可选的 `src`。最后一行传 getter 给 composable，保持对 prop 改动的追踪。`size` 和 `class` 等未消费的属性会透传至单一根组件。
- **常见错误**。额外包一层 `div` 后仍假设外部 `size` 会传给内部 `el-avatar`。拆分视图和签名逻辑时，也要区分已保存的对象引用和临时展示地址。
- **练习**。在联系人分支给好友头像选择一个不同的文字占位和大小。分别核对公开地址、私有引用和空值是否走正确分支。
 
---

## 第三章：TypeScript 在项目中的应用

### 3.1 TypeScript 为什么存在（Java 工程师视角）

在纯 JavaScript 中，后端字段名叫 `nickname` 还是 `nickName`、是 `number` 还是 `string`，在写代码阶段全无提示，直到代码跑在浏览器上弹出 `Cannot read properties of undefined` 才发现。

**TypeScript (TS) 的本质**：是在 JavaScript 之上加上**静态类型系统**（类比从动态语言切换到 Java 强类型编译）。需要牢记一个核心铁律：
- **接口、类型别名和类型断言只供静态检查**；编译产物变成纯 JS 后，所有 `interface`、`type`、`as` 类型断言都会被**彻底擦除**。
- 因此，TS 可以防止你在前端写错字段名，但**不能替代运行期的数据解析校验**——最典型的例子就是 64 位雪花 ID：即使你在 `interface` 里把 `userId` 声明成 `string`，如果底层 HTTP 客户端使用原生 `JSON.parse`，运行期依然会先把 19 位长整型转成精度丢失的 JS `number`！这也是项目引入 `json-bigint` 的根本原因。

### 3.2 TS 基础类型与项目语法精讲（对应 10 大基础能力）

结合当前工程源码一次吃透 TS 在实战中的全部核心写法：

| TS 特性 | 语法与概念 | 本项目真实源码示例 | Java 类比 |
|---|---|---|---|
| **基础类型** | `string`、`number`、`boolean`、`null`、`undefined`、`unknown` | `reconnectAttempt = ref<number>(0)`；`avatar: string \| null` | `String`/`int`/`Object`（`unknown` 比 `any` 安全，使用前必须收窄类型） |
| **`interface`** | 定义对象结构契约，支持继承扩展（`extends`） | `export interface ChatMessage extends MessageResponse { ... }`（`src/types/message.ts`） | Java `DTO` / `VO` 类定义（含继承） |
| **`type` 类型别名** | 给联合类型、函数类型、映射组合起别名 | `export type WsStatus = 'disconnected' \| 'connecting' \| 'connected' \| 'reconnecting'`（`src/stores/websocket.ts`） | 可当成更灵活的类型标签或受限字符串枚举 |
| **联合类型 (`\|`)** | 值可以是几种给定类型之一 | `email: string \| null`；`Promise<ModifyFriendApplicationResponse \| boolean>`（`src/api/applyFriend.ts`） | Java 中无法直接表达的“多返回值签名约束” |
| **泛型 (`<T>`)** | 在使用时再确定具体类型，消除重复 | `export interface BaseResponse<T = unknown>`、`export function request<T>(...)` | Java 泛型类 `BaseResponse<T>`（注：TS 支持默认泛型 `<T = unknown>`） |
| **类型推导** | 未显式标注时 TS 根据初始值自动推断 | `const draft = ref('')` 自动推导出 `Ref<string>`；`const list = ...` 自动推导 | Java 10+ 局部变量 `var` |
| **类型断言 (`as`)** | 开发者比编译器更确定某值类型时的显式告诉 | `return JSONbig.parse(raw) as T`（`src/utils/json.ts`）；`e.target as HTMLInputElement` | 都用来缩小开发者预期的类型。Java 对引用类型的强转可在运行时检查，TypeScript 断言会被擦除 |
| **可选属性 (`?`)** | 字段可以不存在或为 `undefined` | `senderAvatar?: string \| null`；`receiverId?: string`（群聊时不传 `receiverId`） | `@Nullable` 且序列化时允许缺省的字段 |
| **函数类型** | 约定入参列表与返回值类型 | `type ChatMessageHandler = (msg: MessageResponse) => void`（`src/stores/websocket.ts`） | Java 函数式接口 `Consumer<MessageResponse>` |
| **`Promise<T>`** | 异步操作最终产出的结果类型 | `export function loginByPassword(...): Promise<LoginAndRegisterResponse>`（`src/api/user.ts`） | Java `CompletableFuture<LoginAndRegisterResponse>` |

> 💡 **特别提醒 — Enum（枚举）的真实应用**：
> 在 `src/types/friend.ts`、`src/types/session.ts`、`src/types/message.ts` 中，项目使用了 TypeScript `enum`：
> ```ts
> export enum SessionType {
>   SINGLE = 0,
>   GROUP = 1,
>   ROBOT = 2
> }
> ```
> 与 Java `enum` 一样，它既有编译期类型提示，又能在运行期以数字 `0/1/2` 直接传给后端或比较 `session.sessionType === SessionType.ROBOT`。

### 3.3 核心领域数据类型与 Java 后端 DTO / VO 对照解析

#### 1. 通用响应与泛型 API 请求（`src/types/common.ts` + `src/utils/request.ts`）

源码摘录自 [src/types/common.ts](../src/types/common.ts) 第 1 行起。

```ts
export interface BaseResponse<T = unknown> {
  code: number
  data: T
  message: string
}

export interface PageRequest {
  pageNum?: number
  pageSize?: number
}

export interface PageResponse<T> {
  list: T[]
  total: number
  pageSize: number
  pageNum: number
  pages: number
  hasNext: boolean
  hasPrevious: boolean
}
```

- **对应 Java 后端**：直接映射 `Common` 模块中的 `BaseResponse<T>`，以及 `UserService` 分页返回的列表结构。
- **泛型 API 请求的调用链**（以 `src/api/friend.ts` 为例）：
  ```ts
  export function getFriendList(
    userId: string,
    pageNum = 1,
    pageSize = 100,
    key = ''
  ): Promise<PageResponse<FriendDTO>> {
    return request<PageResponse<FriendDTO>>({
      url: `/api/contact/${userId}/friend`,
      method: 'GET',
      params: { pageNum, pageSize, key }
    })
  }
  ```
  注意这里的返回类型**不是 `Promise<BaseResponse<PageResponse<FriendDTO>>>`**，而是直接写解包后的 **`Promise<PageResponse<FriendDTO>>`**！原因在于 `src/utils/request.ts` 的响应拦截器（第 107–108 行）已经自动判断 `baseResp.code === 200` 并直接 `return baseResp.data`，所以上层 `api/*.ts` 和 `stores/*.ts` 拿到的就是纯净业务数据。

#### 2. User 类型（`src/types/user.ts`）

| 前端 TypeScript 定义 | 关键字段与特殊处理 | 对应后端 DTO / VO |
|---|---|---|
| `UserLoginPasswordRequest` | `{ email, password }` | `UserService` 密码登录请求参数 |
| `UserRegisterRequest` | `{ email, password, confirmPassword, nickname }`（已移除 `code`） | `UserRegisterRequest.java` |
| `LoginAndRegisterResponse` | `userId: string`、`accessToken`、`refreshToken`、`nettyUri: string \| null`、`offlineTime: number \| null` | `LoginAndRegisterResponse.java` |
| `TokenResponse` | `{ accessToken, refreshToken }` | `POST /api/user/refresh` 响应体 |
| `UploadUrlResponse` | `{ uploadUrl, downloadUrl }` | `/api/user/uploadUrl` MinIO 预签名结果 |

#### 3. Friend 类型（`src/types/friend.ts`）

- `FriendStatusEnum`（`-1 非好友 / 0 正常 / 1 拉黑 / 2 删除`）严格对齐后端 `FriendStatusEnum`。
- `FriendApplicationStatusEnum`（`0 未读 / 1 已通过 / 2 已拒绝 / 3 已读 / 4 已过期`）配合字典映射 `APPLICATION_STATUS_TEXT: Record<number, string>` 用于申请页渲染中文标签。
- `FriendDTO`（列表精简字段）与 `FriendDetailVO`（含邮箱、手机号、性别、签名、`sessionId`、`status` 的详情字段）完全镜像 Java 的 `DTO` 与 `VO` 分层。
- **后端历史拼写兼容细节**：注意 `ModifyFriendApplicationRequest` 中的字段是 **`receiveuserIds: string[]`**（小写 `u`），这是因为前端必须无条件服从后端实际 Controller 接收字段命名，不能擅自“美化”成驼峰！

#### 4. Session 类型（`src/types/session.ts`）

```ts
export interface ChatSession {
  sessionId: string
  sessionType: SessionType
  name: string
  avatar: string | null
  peerUserId?: string
  signature?: string | null
  memberIds?: string[]
  memberMap?: Record<string, string>
  lastMessage: string
  lastMessageTime: string
  lastTimestamp: number
  unreadCount: number
}
```

> **重要事实说明**：`ChatSession` **不是后端直接返回的某一个 VO**！后端没有“一次性获取带头像、最近消息和未读数的会话列表”接口，所以 `ChatSession` 是前端为了驱动左侧会话列表 UI 在 `src/stores/chat.ts` 中自建的**前端视图模型（ViewModel）**，整合了好友列表、群成员列表、昵称映射与最近历史消息。

#### 5. Message 类型（`src/types/message.ts`）

- `MessageType` 涵盖聊天消息（`0 TEXT`、`1 IMAGE`、`2 EMOJI`、`3 RED_PACKET`）和系统通知（`101 SYSTEM_NEW_APPLY`、`102 SYSTEM_NEW_SESSION`、`103 SYSTEM_NEW_GROUP_SESSION`、`104 SYSTEM_GROUP_KICK`）。
- **请求体与响应体分离**：
  - 发送时用 `MessageRequestPayload`（包含 `receiverId?` 与乐观去重键 `clientMessageId`）。
  - 接收或查历史时用 `MessageResponse`（包含后端生成的 `messageId?` 和 `createdTime`）。
- **继承扩展（前端运行期视图字段）**：
  ```ts
  export type LocalSendStatus = 'sending' | 'sent' | 'failed'

  export interface ChatMessage extends MessageResponse {
    localKey: string
    timestamp: number
    sendStatus?: LocalSendStatus
    rawPayload?: MessageRequestPayload
  }
  ```
  `ChatMessage` 通过 `extends MessageResponse` 在不破坏后端结构的前提下，扩展了本地列表渲染 `:key`（`localKey`）、毫秒排序时间戳（`timestamp`）、乐观发送状态（`sendStatus`）及重发所需原始请求体（`rawPayload`）。

#### 6. 第三方库声明文件 `src/types/json-bigint.d.ts`

源码摘录自 [src/types/json-bigint.d.ts](../src/types/json-bigint.d.ts) 第 1 行起。

```ts
declare module 'json-bigint' {
  interface Options {
    strict?: boolean
    storeAsString?: boolean
    useNativeBigInt?: boolean
    alwaysParseAsBig?: boolean
  }

  interface JSONBigInt {
    parse(text: string): unknown
    stringify(value: unknown, replacer?: unknown, space?: string | number): string
  }

  function jsonBigint(options?: Options): JSONBigInt
  export default jsonBigint
}
```
由于社区库 `json-bigint` 本身没带 TypeScript 类型定义文件，`tsconfig.app.json` 开启了 `strict: true`，直接 在本项目的严格设置下需要可用的类型声明；在 `src/types/` 下补充一个 `.d.ts` 环境声明文件后，TS 编译器即可识别其参数和返回类型。

### 3.4 从 Java DTO 到浏览器运行时

下面以真实的 [user.ts](../src/types/user.ts) 为例。`UserLoginPasswordRequest` 约束页面要交给接口的两个字符串。发送时 Axios 把对象序列化为 JSON，Java `UserController.loginPassword` 通过 `@RequestBody` 接收 `UserLoginPasswordRequest`。`LoginAndRegisterResponse` 描述响应数据，包括 `userId`、`nickname`、`nettyUri`、`offlineTime` 与双 Token。后端同名 VO 的 Java 类型和浏览器表示可能不同，例如 Java `Long` 可以来自 JSON 数字，前端 ID 应保留字符串形式。浏览器中的 `number` 适合当前毫秒时间戳和小的状态码，不能安全承载任意 64 位雪花 ID。

源码摘录自 [src/types/user.ts](../src/types/user.ts) 第 1 行起。

```ts
export interface UserLoginPasswordRequest {
  email: string
  password: string
}
```

对照 [Java 登录返回类](../../PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/model/vo/LoginAndRegisterResponse.java)、[用户 API](../src/api/user.ts) 和 [User Store](../src/stores/user.ts)。`Promise<LoginAndRegisterResponse>` 表明调用可稍后成功或拒绝，`await` 后的变量由返回签名推断。登录动作拿到数据后才进行存储和导航。报文错写一个字段时，`as` 只影响 TypeScript 的判断，无法补齐字段或转换大整数。

| 契约 | 实际作用与阅读入口 |
| --- | --- |
| `FriendDTO` 与 `FriendDetailVO` | 前者用于列表，含 `userId`、`status`、`sessionId` 等。后者增加邮箱、手机号、签名、性别等详情字段。TypeScript 的 `string 或 null` 表示键应存在但值可以为空。见 [friend.ts](../src/types/friend.ts) |
| `ChatSession` 与 `SessionType` | `ChatSession` 是前端聚合出的界面视图。`lastMessage`、`lastTimestamp`、`unreadCount` 服务于排序与显示。可选 `peerUserId` 对单聊或机器人有用，可选 `memberMap` 用于群聊昵称。数字枚举是运行时可比较的常量。见 [session.ts](../src/types/session.ts) |
| `MessageRequestPayload`、`MessageResponse`、`ChatMessage` | 分别用于发送、服务端回推或历史、UI 消息。发送阶段可只有 `clientMessageId`，UI 层增加 `timestamp`、`localKey`、可选 `sendStatus` 和 `rawPayload`。见 [message.ts](../src/types/message.ts) |
| `BaseResponse<T>`、`PageResponse<T>` | `T` 像 Java 的 DTO 泛型参数。前者描述业务响应外层，后者描述 `list`、总数和分页元数据。经过拦截器后才把 `list` 赋进好友 Store。见 [common.ts](../src/types/common.ts) |

**类型推导练习**。打开 `RedPacketDialog.vue` 的 `onSubmit: (body: RedPacketBody) => Promise<void>`。跟到父组件的 `handleSendRedPacket`，说出函数入参、等待条件和为什么该弹窗能等到请求完成才关闭。在实验分支故意把 `beforeMessageId` 写成数字，观察显式应用类型检查报在调用方的哪一行。

---

## 第四章：Vue Router 路由系统

### 4.1 路由的作用与设计原则

在单页应用（SPA）中，浏览器只有一个 HTML 页面，URL 的改变（如从 `/login` 跳转到 `/chat`）不会向后端重新下载整个页面，而是由 **Vue Router** 监听浏览器的 History API（`createWebHistory()`），匹配路由表后在 `<router-view />` 中动态切换不同的 Vue 组件。

### 4.2 路由配置逐行解析（`src/router/index.ts`）

```ts
const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login/index.vue'),
    meta: { requiresAuth: false, title: '登录 - 脉语 PulseTalk' }
  },
  {
    path: '/',
    component: () => import('@/layouts/MainLayout.vue'),
    meta: { requiresAuth: true },
    children: [
      { path: '', redirect: '/chat' },
      {
        path: 'chat',
        name: 'Chat',
        component: () => import('@/views/Chat/index.vue'),
        meta: { requiresAuth: true, title: '消息 - 脉语 PulseTalk' }
      },
      {
        path: 'contact',
        name: 'Contact',
        component: () => import('@/views/Contact/index.vue'),
        meta: { requiresAuth: true, title: '联系人 - 脉语 PulseTalk' }
      },
      {
        path: 'apply',
        name: 'FriendApply',
        component: () => import('@/views/FriendApply/index.vue'),
        meta: { requiresAuth: true, title: '好友申请 - 脉语 PulseTalk' }
      },
      {
        path: 'settings',
        name: 'Settings',
        component: () => import('@/views/Settings/index.vue'),
        meta: { requiresAuth: true, title: '设置 - 脉语 PulseTalk' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/chat'
  }
]
```

**关键知识点解析**：
1. **路由懒加载（`() => import(...)`）**：每个页面在用户进入相应路由时按需加载组件模块（你在 `vite build` 输出里看到的 `Login-xxx.js`、`Chat-xxx.js` 就是这样拆分出来的），减少首屏体积。
2. **嵌套路由（`children`）**：`/` 对应 `MainLayout.vue`（包含左侧固定深色导航栏和右侧 `<router-view />`）。访问 `/chat`、`/contact`、`/apply`、`/settings` 时，左侧导航栏**不会销毁重建**（所以 WebSocket 连接始终保持不断开！），只替换右侧主舞台组件。
3. **动态路由参数与项目实际做法对比**：
   - **【框架能力 vs 项目实际】**：路由表中第 47 行的 `/:pathMatch(.*)*` 是兜底通配符动态路由，捕获任何未定义 URL 并重定向到 `/chat`。至于聊天会话切换，当前项目**没有**采用 `/chat/:sessionId` 动态路径参数，而是固定路由 `/chat` + Pinia `chatStore.activeSessionId`。好处是从联系人页点“发消息”或来回切换会话时，`SessionList` 与消息缓存不会频繁重新挂载；如需支持“把某会话链接发给别人直接打开”，后续可扩展为 `/chat/:sessionId?` 读取 `route.params.sessionId`（或用 `route.query` 查询参数）。
4. **路由跳转**：代码中支持编程式跳转（`router.push('/chat')` 入浏览历史栈、`router.replace('/login')` 替换当前历史条目。更早的保护路由仍由守卫检查）。

### 4.3 路由守卫与页面刷新状态恢复（`src/router/index.ts` 第 57–69 行）

```ts
router.beforeEach((to, _from, next) => {
  if (to.meta.title) {
    document.title = String(to.meta.title)
  }
  const authed = Boolean(getAccessToken() && getStoredUser()?.userId)
  if (to.meta.requiresAuth !== false && !authed) {
    next('/login')
  } else if (to.path === '/login' && authed) {
    next('/chat')
  } else {
    next()
  }
})
```

- **类比 Java**：全局前置守卫 `beforeEach` 相当于 Spring MVC `HandlerInterceptor.preHandle()`，在每次进入目标页面前拦截检查。
- **逐行解释**：
  - 第 58–60 行：动态修改浏览器标签页标题 `document.title`。
  - 第 61 行：同时检验 `sessionStorage` 中的 `accessToken` 与解析后的 `userInfo.userId` 是否都存在，防止残留一半脏数据时放行。
  - 第 62–63 行（**未登录访问受保护页处理**）：只要目标路由没有显式声明 `requiresAuth: false`（例如直接输入 `/chat` 或 `/settings`），且 `!authed`，立即打回 `/login`。
  - 第 64–65 行（已登录防回退）：已登录用户手动访问 `/login` 时自动跳往 `/chat`。
  - 第 67 行：校验通过，`next()` 放行。
- **页面刷新后状态如何恢复？**
  按 F5 刷新页面时，JS 运行内存（Pinia 里的 `sessions`、`messagesMap`、`friends` 与 WebSocket 实例）会全部清零！恢复分两步完成：
  1. **认证态同步恢复**：`src/stores/user.ts` 初始化时立即同步执行 `getStoredUser()`、`getAccessToken()`、`getRefreshToken()` 从 `sessionStorage` 恢复身份凭证，从而通过路由守卫进入 `MainLayout`。
  2. **业务数据与实时连接重建**：`MainLayout.vue` 的 `onMounted` 触发后，立刻重连 Netty WebSocket，并调用 `chatStore.initSessions()`、`friendStore.fetchUnreadCount()`、`userStore.refreshProfile()` 从 Java 后端重新拉取数据。

### 4.4 完整流程：从访问网站到进入 IM 主界面

```mermaid
flowchart TD
    A["用户访问 http://127.0.0.1:5173/"] --> B["router.beforeEach 检查 sessionStorage"]
    B -- "未登录" --> C["重定向到 /login (Login/index.vue)"]
    C --> D["用户点击立即登录 -> userStore.login()"]
    D --> E["POST /api/user/login/password 成功返回 Token + userInfo + nettyUri"]
    E --> F["写入 Pinia userStore 并持久化到 sessionStorage"]
    F --> G["router.replace('/chat') 再次触发 beforeEach"]
    B -- "已登录 (刷新恢复)" --> H["放行加载 MainLayout.vue + Chat/index.vue"]
    G -- "authed === true 放行" --> H
    H --> I["MainLayout.onMounted() 执行"]
    I --> J["ws.setup(nettyUri) 建立 Netty WebSocket + 心跳"]
    I --> K["Promise.all: initSessions + fetchUnreadCount + refreshProfile"]
```

### 4.5 用一次刷新验证状态从哪里来

先在 Application → Session Storage 确认当前标签页有认证数据，再在 `beforeEach` 和 `MainLayout.onMounted` 设置断点。刷新 `/chat`。守卫先用存储中的字段判断是否放行，页面随后重新初始化。守卫只判断字段存在性，凭证的真实性、有效期与撤销状态由网关和 Netty 验证。`useRoute()` 提供当前路由，主布局读 `route.path` 高亮导航。`useRouter()` 提供跳转方法。当前会话 ID 来自 `chatStore.activeSessionId`，所以复制 `/chat` 链接无法指定某一个会话。

**练习**。退出登录后直接请求 `/settings`，再登录后从联系人详情点击「发消息」。说明哪一步取的是浏览器路由信息，哪一步改的是业务会话 ID，并在刷新后观察默认会话。框架的 `route.params` 与 `route.query` 可作为扩展练习，当前聊天界面未从它们恢复选中会话。

---

## 第五章：Pinia 状态管理

### 5.1 为什么需要 Pinia？（什么时候放 Store，什么时候放组件内部）

设想没有全局 Store 时会遇到什么问题：
- `MainLayout.vue` 左侧导航要显示 **总未读消息红点** 和 **WebSocket 在线绿点**；
- `SessionList.vue` 要显示 **所有会话列表与最新一条消息摘要**；
- `ChatWindow.vue` 要渲染 **当前选中会话的历史消息与实时新消息**；
- `FriendApply/index.vue` 同意好友申请后，要 **立刻往会话列表插入一条新会话并跳转过去聊天**。

如果把会话或消息数组定义在某个组件内部的 `ref()` 里，组件之间要么层层向上提升状态到 `MainLayout` 再通过在多层组件间重复传递 props 与事件 往下透传，要么切个路由页面（例如切去 `/contact` 再切回 `/chat`）局部组件销毁导致消息全丢！

**Pinia 黄金判断法则**：
- **放进 Pinia Store**：跨多个页面/组件共享的数据（如当前用户信息、WebSocket 连接、会话与消息缓存、好友及未读申请角标），或者需要跨路由保留的内存缓存。
- **留在组件局部 `ref/reactive`**：只服务于当前 UI 交互的临时状态（如搜索框关键字 `keyword`、弹窗开关 `addFriendVisible`、草稿文本 `draft`、单个按钮的 `submitting` 状态）。

### 5.2 Setup Store 的三要素（State / Getters / Actions）

本项目全部采用 Pinia 官方推荐的 **Setup Store 写法**（语法把响应式字段和业务函数组织在同一闭包里。对 Java 读者来说，动作可类比应用服务，实例作用域属于当前 Pinia）：
- **`ref(...)`** → **State**（状态数据）
- **`computed(...)`** → **Getters**（基于状态的只读派生计算）
- **`function (...)`** → **Actions**（同步或异步业务方法）

### 5.3 逐个解剖项目中的 4 个 Store

#### 1. `useUserStore`（`src/stores/user.ts`）— 用户认证中心
- **State**：`userInfo`、`accessToken`、`refreshToken`、`loggingIn`（资料和 Token 从 `sessionStorage` 恢复，`loggingIn` 初始为 `false`）。
- **Getters**：`isLoggedIn`（`Boolean(accessToken && userId)`）、`userId`。
- **Actions**：`login`、`register`、`logout`（调用 `/api/user/logout` 后在 `finally` 无论服务端是否成功都彻底清除本地 `sessionStorage` 和内存态）、`refreshProfile`、`changeAvatar`（获取上传 URL → PUT 上传 MinIO → 回写 `/api/user/update/avatar`）、`getLatestNettyUri`（用于重连前动态查询最新 Netty 节点）、`syncTokenFromStorage`。
- **关键细节**：`sessionStorage` 只负责持久化认证凭证，不存聊天记录，避免不同用户在同一浏览器调试或敏感数据长期驻留。

#### 2. `useFriendStore`（`src/stores/friend.ts`）— 好友与申请业务状态
- **State**：`friends`、`loadingFriends`、`selectedFriendDetail`、`loadingDetail`、`applications`、`loadingApplies`、`unreadApplyCount`。
- **Actions**：好友搜索、申请、分页获取、未读数量、处理申请（**同意申请后自动 `Promise.all([fetchApplications(), fetchUnreadCount()])` 并额外刷新 `fetchFriends()`**）、删好友（同步本地过滤）、拉黑/取消拉黑、发起建群、以及退出登录用的 `reset()`。
- **为什么放 Pinia**：左侧导航常驻 `unreadApplyCount` 红点角标；`Chat`、`Contact`、`FriendApply`、`CreateGroupDialog` 四个地方同时读取同一份 `friends` 列表。

#### 3. `useChatStore`（`src/stores/chat.ts`）— 会话与消息核心中枢
- **State**：
  - `sessions: ChatSession[]`（左侧会话列表）
  - `activeSessionId: string`（当前打开的会话 ID）
  - `messagesMap: Record<string, ChatMessage[]>` 按会话 ID 保存消息，后台会话也可接收实时回推。重新选中会话会重取第一页
  - `hasMoreMap: Record<string, boolean>` & 内部游标对象 `historyCursors`（记录每个会话向上翻页的 `beforeTime` 与 `beforeMessageId`）
  - `loadingSessions`、`loadingMessages`、`loadingMore`、防竞态计数器 `activeFetchSeq`
- **Getters**：
  - `activeSession`（从 `sessions` 中匹配 `activeSessionId`）
  - `activeMessages`（返回 `messagesMap[activeSessionId] || []`）
  - `totalUnreadCount`（遍历 `sessions` 累加所有 `unreadCount`，直接驱动 `MainLayout` 导航徽标）
- **核心 Actions**：`initSessions`、`selectSession`、`loadMoreHistory`、`sendChatMessage`、`retryMessage`、`sendImageMessage`、`sendRedPacketMessage`、`summarizeSession`、`handleIncomingChatMessage`、`handleIncomingSystemNotification`、`upsertSession`、`reset`。

#### 4. `useWebSocketStore`（`src/stores/websocket.ts`）— 长连接引擎与观察者总线
- **State**：`status`（`'disconnected' | 'connecting' | 'connected' | 'reconnecting'`）、`lastError`、`connectedUrl`、`reconnectAttempt`。
- **Getters**：`isConnected`。
- **Actions**：`connect`、`disconnect`、`sendJson`、`onChatMessage`（注册聊天回调并返回取消订阅函数）、`onSystemNotification`（注册系统通知回调并返回取消订阅函数）。
- **为什么放 Pinia**：WebSocket 状态同时被 `MainLayout`（头像在线绿点）、`ChatWindow`（顶部“实时通道已连接”文字）、`MessageInput`（断线警告提示）以及 `Settings`（诊断面板与手动重连）共同依赖；同时底层维护单一 `WebSocket` 实例与监听器集合，避免多组件各自建连。

### 5.4 登录与退出时的状态清理规范

**多账号切换安全防线**：在 `MainLayout.vue` 和 `Settings/index.vue` 执行退出登录时，代码严格按以下顺序清理（不可遗漏）：
1. `ws.disconnect()`：先主动发送关闭帧（`manualClose = true` 防止触发断线重连）并取消订阅。
2. `await userStore.logout(true)`：通知后端删除 Redis Token，并清理 `sessionStorage` 和 `userStore` 状态。
3. `chatStore.reset()` & `friendStore.reset()`：清空内存中上一位用户的会话、消息记录、历史游标、好友和申请缓存（**否则切换登录账号 B 时，内存里还会闪现或残留账号 A 的消息列表！**）。
4. `router.replace('/login')`。

### 5.5 从真实动作读懂 Store 的边界

#### 用户 Store 的登录提交时机

以下片段来自 [stores/user.ts](../src/stores/user.ts) 的 `login`。

源码摘录自 [src/stores/user.ts](../src/stores/user.ts) 第 36 行起。

```ts
async function login(payload: UserLoginPasswordRequest): Promise<LoginAndRegisterResponse> {
  loggingIn.value = true
  try {
    const resp = await loginByPassword(payload)
    userInfo.value = resp
    accessToken.value = resp.accessToken
    refreshToken.value = resp.refreshToken
    setTokens(resp.accessToken, resp.refreshToken)
    setStoredUser(resp)
    return resp
  } finally {
    loggingIn.value = false
  }
}
```

1. `loggingIn.value = true` 对应登录按钮的短时加载状态。组件从 `userStore.loggingIn` 读取时，Pinia 已为暴露的 Ref 解包。
2. `await loginByPassword(payload)` 把用户输入交给 API 模块。请求拒绝时会直接进入 `finally`，错误继续抛给登录页的 `catch`。
3. 成功响应同时赋给 `userInfo` 与双 Token。此时导航头像、当前用户 ID 等订阅可以重新计算。
4. `setTokens` 持久化两项凭证，`setStoredUser` 持久化用户资料。路由守卫与请求拦截器都从存储重新读取。刷新后由新的 Store 实例读回资料。
5. `return resp` 把成功值返回给调用者。无论请求是否成功，`finally` 都复位 `loggingIn`。

#### 好友 Store 的列表和加载状态

下面是 [stores/friend.ts](../src/stores/friend.ts) 的 `fetchFriends`。

源码摘录自 [src/stores/friend.ts](../src/stores/friend.ts) 第 36 行起。

```ts
async function fetchFriends(key = ''): Promise<FriendDTO[]> {
  const uid = useUserStore().userId
  if (!uid) return []
  loadingFriends.value = true
  try {
    const page = await getFriendList(uid, 1, 100, key)
    friends.value = page.list || []
    return friends.value
  } finally {
    loadingFriends.value = false
  }
}
```

`uid` 来自 User Store，缺少身份时直接返回空数组。`key` 默认为空，因此主布局可无参加载好友。等待接口期间 `loadingFriends` 驱动 `v-loading`。拦截器解包后的 `page.list` 整体替换共享列表，所以联系人、建群勾选和会话初始化可以复用它。共享状态也意味着两个调用者可能覆盖同一份列表。只有联系人页面自身读的查询词 `searchKey` 仍留在组件。

#### 会话、消息和网络状态的分工

`Chat Store` 管理两种不同的视图。`sessions` 是左侧摘要和未读，`messagesMap` 是按会话分开的消息数组。`activeMessages` 通过当前 ID 得到窗体应该显示的数组，因此用户在会话 X 时仍可接收会话 Y 的事件。`historyCursors` 和 `activeFetchSeq` 是 Store 闭包中的内部数据，分别记录分页位置和请求代次，无须暴露给模板。重新选中会话仍会请求第一页，当前实现会重新建立该会话消息列表，并尝试保留失败或发送中的本地记录。

`WebSocket Store` 把给视图看的 `status`、`lastError` 和 `connectedUrl` 放进响应式状态。`socket`、心跳与重连计时器、订阅集合留在闭包，界面只通过公开动作操作它们。`useWebSocket` 用回调把两个事件接到 Chat Store，避免收帧代码也负责生成气泡。把连接生命周期放在主布局，使切换到申请或设置页时仍可收消息。

#### 初始化、持久化与退出的三种边界

| 数据 | 生命周期 | 如何恢复或清理 |
| --- | --- | --- |
| 双 Token 与用户资料 | `sessionStorage` 跟随当前标签页和来源，刷新可保留 | `auth.ts` 读写。手动退出时 `logout` 在 `finally` 清理 |
| 好友、会话、消息、未读、连接状态 | 当前 Pinia 实例与浏览器页面运行期 | 主布局挂载后请求重建。手动退出调用两个业务 Store 的 `reset`，断连清理定时器 |
| 草稿、表单、弹窗可见性 | 由对应组件管理，取决于实例何时卸载 | 依靠本地 `ref`、`reactive` 与显隐监听器。`MessageInput` 没有每会话草稿缓存 |

手动退出与因 HTTP 鉴权失败而跳转走不同代码。后者的 `redirectToLogin` 直接清存储并跳路由，主布局卸载会停 WS，业务 Store 的 `reset` 调用只出现在手动退出链路。这个差异值得在同标签页切换账号时测试，详见第十三章。

**常见错误与练习**。直接解构 `const { sessions } = useChatStore()` 后，若 Store 后续替换数组，该局部引用可能看不到新数组。尝试用 `storeToRefs` 或继续按 `chatStore.sessions` 访问。再给一个非当前会话发一条消息，观察 `messagesMap`、该会话 `unreadCount` 和总未读的变化。切换到该会话时说明是谁把未读归零。

---

## 第六章：Axios 与前后端 HTTP 通信

### 6.1 HTTP 请求全链路、Axios 实例与 `BaseURL`

在现代前后端分离架构中，浏览器内置的底层网络 API（`fetch` / `XMLHttpRequest`）偏原始：每次都需要手写请求头 Token、手动判断状态码、没有现成的全局刷新队列拦截器。因此，项目选择 **Axios** 作为统一 HTTP 客户端，封装在 `src/utils/request.ts` 中。

#### 关键配置逐行解析（`src/utils/request.ts` 第 15–35 行）

```ts
const baseURL = import.meta.env.VITE_API_BASE_URL || ''

const service = axios.create({
  baseURL,
  timeout: 30000,
  transformResponse: [
    (data: unknown) => {
      if (typeof data !== 'string') return data
      const trimmed = data.trim()
      if (!trimmed) return data
      if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
        try {
          return parseBigIntJson(trimmed)
        } catch {
          return data
        }
      }
      return data
    }
  ]
})
```

- **为什么开发环境下 `baseURL` 故意留空（`''`）？**
  当 `baseURL === ''` 且接口路径写 `/api/user/login/password` 时，浏览器会向当前页面同源地址 `http://127.0.0.1:5173/api/user/login/password` 发请求；随后 **Vite 开发代理**（`vite.config.ts`）将其透明转发至 `http://127.0.0.1:10011/api/user/login/password`。这样既避开了浏览器 CORS 预检限制，又让线上只需修改 `.env` 或 Nginx 反向代理即可无缝切换部署域名。
- **为什么必须定制 `transformResponse`？**
  Java 后端的主键 `userId`、`sessionId`、`messageId` 全部是 64 位雪花算法生成的 `Long`（19 位数字，例如 `2129794692760604672`），而 JavaScript 的 `Number.MAX_SAFE_INTEGER` 只有 `9007199254740991`（16 位）！若先用原生 JSON 解析，超出安全整数范围的 ID 无法可靠保留原值。再调用 `String` 只会把已舍入的数值转成文本。项目在 `src/utils/json.ts` 使用 `JSONbigFactory({ storeAsString: true })` 接管原始响应字符串，在转为 JS 对象之前就把超长整数安全保留为 `string`。
- **`timeout: 30000`**：全局 30 秒超时；而在耗时更长的 `src/api/ai.ts` 中，单独覆写了 `timeout: 60000`（60 秒）。

### 6.2 请求拦截器与响应拦截器（含双 Token 并发刷新队列）

类比 Spring Cloud Gateway 的全局过滤器或 Feign `RequestInterceptor`，Axios 拦截器分“请求发出前”与“响应回来后”两段逻辑：

#### 1. 请求拦截器：自动携带双 Token（第 87–100 行）
```ts
service.interceptors.request.use(
  (config: InternalAxiosRequestConfig) => {
    const accessToken = getAccessToken()
    const refreshToken = getRefreshToken()
    if (accessToken) {
      config.headers.set('Access-Token', accessToken)
    }
    if (refreshToken) {
      config.headers.set('Refresh-Token', refreshToken)
    }
    return config
  },
  (error) => Promise.reject(error)
)
```
每次请求自动从 `sessionStorage` 取出最新 Token 写入请求头 `Access-Token` 和 `Refresh-Token`，完全免去业务代码里手写认证头的繁琐工作。

#### 2. 响应拦截器：统一解包与业务错误拦截（第 102–119 行）
- 识别后端统一响应结构 `BaseResponse<T>`（包含 `code`、`data`、`message`）：
  - `code === 200`（`API_SUCCESS_CODE`）：**直接剥掉外层信封返回 `baseResp.data`**！
  - `code === 40100`（未登录）或 `40104`（Token 无效）：调用 `redirectToLogin` 清空 `sessionStorage` 并强制跳回 `/login`。
  - 其他业务错误码：统一弹窗 `ElMessage.error(errMsg)` 提示后端真实报错信息，同时 `Promise.reject` 中断外层调用链。

#### 3. 并发 `40103` 无感刷新队列剖析（第 37–75 行 & 第 120–169 行）
这是企业级前端非常经典的难题：进入 `/chat` 页面时，`MainLayout` 与 `initSessions` 会并发发出多个请求；如果此刻 `Access-Token` 恰好过期，后端 `GateWay` 会对这几个请求同时返回 **HTTP `401` + 响应体 `code: 40103`**。如果不做锁与队列，前端会连续发 N 次 `/api/user/refresh` 造成并发覆盖并使请求拿到不同版本的凭证。

本项目的并发安全方案（第 126–159 行）如下：
1. **首位请求加锁（`isRefreshing = true`）**：第一个撞上 `401` + `40103` 的请求标记自己已重试（`originalConfig._retry = true` 防止死循环），并同步发起一次 `doRefreshToken()`（注意第 59 行特意调用原始全局 `axios.post` 而非 `service`，避免刷新接口自身又走拦截器死锁）。
2. **其余并发请求进排队队列（`pendingQueue`）**：在刷新进行期间到达的其他 40103 请求，各自返回一个未决的 `new Promise((resolve, reject) => pendingQueue.push(...))` 挂起等待。
3. **成功唤醒与失败兜底**：
   - `doRefreshToken()` 换回新双 Token 后写入 `sessionStorage`，通过 `processQueue(null, newToken)` 通知所有挂起 Promise 用新 `Access-Token` 重放各自原请求；
   - 若刷新接口本身也失败（`Refresh-Token` 也过期了），调用 `processQueue(refreshErr, null)` 拒绝队列并跳转 `/login`。

### 6.3 Promise、`async/await` 与 API 模块化管理

- **API 模块化**：`src/api/` 按后端微服务领域拆分成 `user.ts`、`friend.ts`、`applyFriend.ts`、`session.ts`、`message.ts`、`group.ts`、`redPacket.ts`、`ai.ts` 8 个文件，再由 `src/api/index.ts` 聚合导出。**注意特例**：`uploadFileToMinio`（`src/api/user.ts` 第 87–94 行）直接使用裸 `axios.put(uploadUrl, file)` 而不用 `request`，因为预签名直传地址指向 MinIO（`19000`），不能夹带网关的 `Access-Token` 请求头！
- **Async / Await**：本质是 `Promise` 的语法糖。记住关键法则：`async` 函数**永远返回 `Promise`**；多个互不依赖的接口（如 `MainLayout.vue` 第 132 行加载会话、未读数、个人资料）本项目用 `Promise.all` 同时等待这些工作。它表示一组结果共同完成，也意味着任一项拒绝时外层 Promise 拒绝。

### 6.4 六大真实接口全链路数据流剖析

以下链路每一步均严格对应当前代码仓库真实接口、参数与字段：

1. **用户登录接口**：
   - 流程：`Login/index.vue` (`handleLogin`) → `useUserStore().login` (`src/stores/user.ts`) → `loginByPassword` (`src/api/user.ts`) → `POST /api/user/login/password` (`{ email, password }`) → `GateWay` 放行白名单 → `UserService` (`UserController.loginPassword` → `UserServiceImpl` 校验加盐密码、生成 JWT 并按一致性哈希分配 `nettyUri`) → 返回 `BaseResponse<LoginAndRegisterResponse>` → `request.ts` `parseBigIntJson` 解析后解包 `data` → `userStore` 存 Token 并 `setStoredUser` 写入 `sessionStorage` → `router.replace('/chat')` 刷新视图。
2. **获取好友列表接口**：
   - 流程：`Contact/index.vue` (`onMounted`) 或 `chatStore.initSessions()` → `useFriendStore().fetchFriends` → `getFriendList` (`src/api/friend.ts`) → `GET /api/contact/{userId}/friend?pageNum=1&pageSize=100&key=` → `GateWay` `AuthorizeFilter` 验签 → `UserService` (`ContactController`) 查询 `friend` 表与用户信息 → 返回 `BaseResponse<PageResponse<FriendDTO>>`，Axios 解包后 → `friendStore.friends.value = page.list || []` → `Contact/index.vue` 列表通过 Vue 响应式自动刷新。
3. **搜索用户接口**：
   - 流程：`AddFriendDialog.vue` (`handleSearch`) → `friendStore.searchUserByKeyword(keyword)` → `searchUser` (`src/api/friend.ts`) → `GET /api/contact/{userId}/user/search?keyword=...` → `UserService` (`ContactController`) 查询匹配用户及好友状态 → 返回 `FriendDetailVO` → 赋值给组件局部 `foundUser.value` → 页面依据 `foundUser.status` 动态渲染“已经是好友”标签或“发送好友申请”表单。
4. **发送好友申请接口**：
   - 流程：`AddFriendDialog.vue` (`handleApply`) → `friendStore.applyFriend(receiverId, msg)` → `sendFriendRequest` (`src/api/applyFriend.ts`) → `POST /api/contact/{userId}/friend/{receiverId}` (`{ msg }`) → `UserService` (`ContactController` → `ApplyFriendServiceImpl` 写入 MySQL `apply_friend` 并投递 Kafka 系统通知事件) → 返回 `true` → 前端提示成功并关闭弹窗；同时接收方若在线，会经 Netty 推送 `type=101` 触发未读数角标更新。
5. **获取会话列表（多接口真实组装链路）**：
   - 由于后端未提供单一“会话聚合列表”接口，流程为：`MainLayout.vue` (`onMounted`) → `chatStore.initSessions()` → 经 Axios 和网关并发请求 `getFriendList(uid)` + `getUserSessionIds(uid)` (`GET /api/user/get/sessions`) → 对未出现在好友单聊中的额外 `sessionId`，并发调 `getSessionReceivers` (`GET /api/user/get/receivers`) 与 `getSessionNicknames` (`GET /api/user/get/nickname`) 识别成员中含 `111111111` 的会话为 `ROBOT`，其余成员非空的额外会话为 `GROUP` → 再并发调用 `getHistoryMessages(..., limit: 1)` 填充每个会话最新预览摘要 → （若有 `offlineTime`）调用 `getOfflineMessages` (`POST /api/message/offline`) 补拉离线未读。三个会话元信息端点由 `UserSessionController` 或 `UserController` 连接各自 Service，从 MySQL 的 `user_session` 与 `user` 取成员与昵称。数组和映射由 Axios 原样转交 → `sortSessions()` 按最新时间倒序写入 `sessions.value` → `SessionList.vue` 自动渲染左中会话栏。
6. **获取聊天历史接口**：
   - 流程：`SessionList.vue` 点击会话 → `chatStore.selectSession(sessionId)` → `getHistoryMessages` (`src/api/message.ts`) → `POST /api/message/history` (`{ sessionId, beforeTime, limit: 20 }`) → `GateWay` 路由至 `OfflineDataService` (`MessageController` → `MessageServiceImpl` 先查 Redis `session:{sessionId}` 近 7 天 ZSet 热数据，不足时用同一游标查询 MySQL `message` 表，按 ID 去重后返回) → 返回 `BaseResponse<MessageResponse[]>` 并由 Axios 解包 → `normalizeMessage` 转字符串 ID 并 `compareMessages` 排序 → `messagesMap.value[sessionId] = list` + 记录 `historyCursors` 游标 → `ChatWindow.vue` `watch(..., { flush: 'post' })` 自动滚动到消息底部。

### 6.5 逐行追一次响应和一次重放

在 [request.ts](../src/utils/request.ts) 中先给成功回调、错误回调和 `processQueue` 设置断点。成功回调先取 `response.data`。只有存在 `code` 与 `data` 的对象才进入解包分支。`200` 返回业务值，鉴权业务码进入退出路径，其他业务码提示并拒绝。会话 ID 数组和昵称映射由 Java Controller 直接返回，所以会经过原值分支。网关的 HTTP `401` 错误体只有 `code` 和 `message`，会落入错误回调。不要用业务 `code` 代替浏览器 Network 中的 HTTP 状态，也不要把 `response.data` 和解包后的业务值当同一层。

下面是 `request.ts` 内处理过期响应的实际分支。

源码摘录自 [src/utils/request.ts](../src/utils/request.ts) 第 126 行起。

```ts
if (status === 401 && body?.code === ERROR_CODE_TOKEN_EXPIRED && originalConfig && !originalConfig._retry) {
  if (isRefreshing) {
    return new Promise((resolve, reject) => {
      pendingQueue.push({
        resolve: (newToken: string) => {
          originalConfig.headers = {
            ...originalConfig.headers,
            'Access-Token': newToken
          }
          resolve(service.request(originalConfig))
        },
        reject
      })
    })
  }

  originalConfig._retry = true
  isRefreshing = true
  try {
    const newToken = await doRefreshToken()
    processQueue(null, newToken)
    originalConfig.headers = {
      ...originalConfig.headers,
      'Access-Token': newToken
    }
    return service.request(originalConfig)
  } catch (refreshErr) {
    processQueue(refreshErr, null)
    redirectToLogin('登录凭证已过期，请重新登录')
    return Promise.reject(refreshErr)
  } finally {
    isRefreshing = false
  }
}
```

1. 入口同时要求 HTTP `401`、业务 `40103`、存在原始请求配置，并且发起者处于可重试状态。没有这些条件会进入普通错误分支。
2. 刷新已经进行时，把原请求恢复逻辑放进 `pendingQueue`。此时组件拿到的是未完成的 Promise。
3. 发起刷新的请求设置 `_retry` 并占用 `isRefreshing`。`doRefreshToken` 通过全局 Axios 调用刷新端点，使用同一套 JSON 转换，避免进入业务实例的刷新拦截器。
4. `doRefreshToken` 先写新双 Token，再由 `processQueue` 唤醒等待请求。重放再次经过请求拦截器，按当时的存储值写双头。
5. `catch` 拒绝所有慢请求并跳回登录页，`finally` 释放刷新标记。锁位于当前 JS 模块实例，作用域是当前页面。本项目预置的 HTTP 刷新主路径使用 `doRefreshToken`，`api/user.ts` 的 `refreshTokenApi` 是独立封装。
6. `request<T>` 将 Axios 的静态签名断言成解包后的 `Promise<T>`。这是配合拦截器运行规则的约定，不会验证远端 JSON。

**取舍**。把重复的鉴权和业务错误处理放在 Axios 实例，页面只编排动作。部分界面会把错误再展示为表单提示，因此调试时要区分哪个提示来自拦截器、哪个来自组件。媒体签名申请走这个实例，实际预签名 PUT 用全局 `axios.put`，文件二进制作为请求体，网关 Token 无须随请求发给对象存储。

**练习**。对两个并发只读请求记录原始路径、首次 HTTP 状态、刷新请求和重放顺序。说明什么时候会看到一个刷新请求加两个重放请求，以及哪些值只应在本地 DevTools 查看。

---

## 第七章：IM 前端核心业务实现

### 7.1 登录和注册

[Login/index.vue](../src/views/Login/index.vue) 的左侧列出本地演示账号，右侧在密码登录与快速注册之间切换。`loginForm` 和 `registerForm` 分别由 `reactive` 创建，字段用 `v-model` 双向绑定。每个 `el-form-item` 的 `prop` 对应规则对象的键，例如 `email`。演示卡片只填表，登录仍经过真实 API。注册表单多了昵称和确认密码，当前未接入验证码。

源码摘录自 [src/views/Login/index.vue](../src/views/Login/index.vue) 第 262 行起。

```ts
async function handleLogin() {
  if (!loginFormRef.value) return
  errorMsg.value = ''
  const valid = await loginFormRef.value.validate().catch(() => false)
  if (!valid) return

  try {
    await userStore.login({
      email: loginForm.email.trim(),
      password: loginForm.password
    })
    ElMessage.success('登录成功')
    router.replace('/chat')
  } catch (err) {
    errorMsg.value = err instanceof Error ? err.message : '登录失败，请检查后端服务'
  }
}
```

1. `loginFormRef.value` 在表单挂载后才存在。守卫避免组件切换过程中读空引用。
2. 清空 `errorMsg`，执行 `validate`，把校验拒绝转成 `false`。未通过时不发网络请求。
3. 邮箱去掉首尾空白。密码保持用户输入原值。`userStore.login` 调用 `loginByPassword` 并保存响应，详见 [user.ts](../src/stores/user.ts) 和第六章。
4. 成功后通知用户并用 `replace('/chat')` 导航。路由再次读本地认证数据，随后挂载主布局。
5. 失败时把可读的 `Error.message` 写回 `errorMsg`，由模板的 `el-alert` 展示。`register` 的异步结构相似，用 `registerByEmail`，成功直接登录。

### 7.2 好友列表、搜索和申请

把三个入口分开练习。`Contact/index.vue` 的筛选作用于已有好友，请求 `GET /api/contact/{userId}/friend`，关键字为 `key`。`SessionList.vue` 的输入框只在浏览器中过滤现有会话名称和预览。`AddFriendDialog.vue` 的搜索走 `GET /api/contact/{userId}/user/search?keyword=...`，服务端按邮箱或手机号查用户，结果可以是非好友。三处搜索的输入看起来相似，数据源和作用范围各不相同。

源码摘录自 [src/views/Contact/index.vue](../src/views/Contact/index.vue) 第 129 行起。

```ts
let filterTimer: number | null = null
function handleFilter() {
  if (filterTimer) window.clearTimeout(filterTimer)
  filterTimer = window.setTimeout(() => {
    friendStore.fetchFriends(searchKey.value.trim())
  }, 250)
}

async function selectFriend(friendId: string) {
  selectedId.value = friendId
  await friendStore.fetchFriendDetail(friendId)
}
```

第一段在每次输入时取消上一个定时器，停顿 250 ms 才刷新好友列表。定时器取消的是尚未发出的请求，已在路上的响应仍可能晚到。`selectFriend` 立即高亮选中的 ID，再等待 `fetchFriendDetail` 把返回值写入共享详情。详情中的 `sessionId` 决定「发消息」能否定位。拉黑或解除走同一路径的不同 HTTP 方法，成功时更新列表和详情。删除好友后，页面刷新一次会话聚合，好友列表里的本地项由 Store 过滤掉。

源码摘录自 [src/views/FriendApply/index.vue](../src/views/FriendApply/index.vue) 第 135 行起。

```ts
async function accept(senderId: string) {
  actingId.value = senderId
  try {
    const res = await friendStore.handleApplication([senderId], FriendApplicationStatusEnum.ACCEPTED)
    await chatStore.initSessions()
    ElMessage.success('已同意好友申请，会话已建立')
    if (res && typeof res === 'object' && 'sessionId' in res && res.sessionId) {
      await chatStore.selectSession(res.sessionId)
      router.push('/chat')
    }
  } finally {
    actingId.value = ''
  }
}
```

- **发送方**。`handleSearch` 把结果放进 `foundUser`。模板区分自己、正常好友与可申请对象。`handleApply` 调用 `friendStore.applyFriend`，成功后关弹窗。服务端在 `apply_friend` 维护申请，再通过 Kafka 发 `101`。接收者在线时，前端收到通知会分别重拉未读数和申请列表。
- **处理方**。`item.isReceiver === 1` 且状态为未读或已读时可同意或者拒绝。标记已读、同意、拒绝分别使用 `3/1/2`，请求字段保留后端拼法 `receiveuserIds`。`actingId` 只控制当前记录的按钮状态，`finally` 保证失败也复位。
- **建会话**。`handleApplication` 重新加载申请与未读数，同意时额外取好友列表。处理页又执行 `chatStore.initSessions`，从返回对象中检查 `sessionId` 后选中并跳转。申请者在线时经 `102` 插入新会话并刷新好友；上线后也可经 HTTP 聚合重新得到该单聊。

读 [Contact 页面](../src/views/Contact/index.vue)、[好友弹窗](../src/components/contact/AddFriendDialog.vue)、[申请页](../src/views/FriendApply/index.vue) 和 [Friend Store](../src/stores/friend.ts)。后端对照 [联系接口](../../PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/controller/ContactController.java) 与 [申请服务](../../PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/ApplyFriendServiceImpl.java)。

### 7.3 会话聚合、切换与未读

`initSessions` 首先并行获取好友与会话 ID。好友携带的 `sessionId` 构成单聊。剩余 ID 查询成员和昵称。成员 ID 经 `map(String)` 归一后，存在 `111111111` 的会话识别为 AI，其余非空成员列表按群聊构建。新数组合并已有的未读和预览字段，再为每个会话请求 `limit: 1` 的历史填摘要。有 `offlineTime` 时继续补拉离线消息，最后排序并在没有活动会话时选中第一项。入口、请求依赖和结果见 [Chat Store](../src/stores/chat.ts) 与 [session API](../src/api/session.ts)。

选择会话时，`activeSessionId` 立即变化，当前会话的 `unreadCount` 清零。`selectSession` 使用请求代次 `activeFetchSeq`，对每次选择先递增，在历史返回后对比代次与当前会话 ID。旧响应不会覆盖新的选中会话。历史请求完成时会替换第一页数据，并合并本地发送中的或失败的记录。

源码摘录自 [src/stores/chat.ts](../src/stores/chat.ts) 第 165 行起。

```ts
function rememberHistoryCursor(sessionId: string, page: MessageResponse[]) {
  const oldest = page[page.length - 1]
  if (oldest) {
    historyCursors[sessionId] = {
      beforeTime: parseTimestamp(oldest.createdTime),
      beforeMessageId: oldest.messageId != null ? String(oldest.messageId) : undefined
    }
  }
}
```

第一页和每个后续页都从**后端降序结果页尾**记录游标。显示列表已经重排，还可能混入实时气泡或待发消息，所以显示列表的第一条不能直接代表服务端页尾。`loadMoreHistory` 使用上面写入的游标、固定 `limit: 20` 和会话代次检查。服务端以时间和 ID 共同确定边界。当前页返回满 20 条时继续展示加载按钮，最后一个满页之后可能多请求一次空页。按时间和 ID 排序并去重的后端实现见 [MessageServiceImpl.java](../../PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java)。

#### 会话切换的竞态

摘自 [src/stores/chat.ts](../src/stores/chat.ts) 第 352 行起。

```ts
const seq = ++activeFetchSeq
loadingMessages.value = true
try {
  const rawList = await getHistoryMessages({
    sessionId,
    beforeTime: Date.now() + 60000,
    limit: 20
  })
  if (seq !== activeFetchSeq || activeSessionId.value !== sessionId) {
    return
  }
```

这是 `selectSession` 发请求的核心。`seq` 是这次动作的快照。`beforeTime` 以当前时间加 60 秒为上界，首次最多查 20 条。返回后的两个条件分别检查是否仍是最新请求、目标会话是否仍选中。旧响应在写入消息和游标之前退出。

**实时摘要**。`handleIncomingChatMessage` 根据 `sessionId` 找到对应会话，更新最后一条的预览和时间。当前未打开该会话，且发送者并非自己，才增加本地未读。`sortSessions` 用 `lastTimestamp` 降序，主布局把所有会话的未读加总。未读徽标属于客户端状态，普通聊天没有对端已读回执。收到未知会话的消息会尝试重新聚合。

### 7.4 消息发送、渲染、去重与重发

从 [MessageInput.vue](../src/components/chat/MessageInput.vue) 的 `submit` 读起。它排除空文本和短时间重复点击，通过 `emit('sendText', text)` 通知父级。点击表情会把字符追加到草稿，提交仍走文字发送。`ChatWindow.handleSendText` 调用 [useMessage.ts](../src/composables/useMessage.ts) 的 `sendText`，后者修剪文本并传入 `MessageType.TEXT`。草稿组件的 150 ms `sending` 是按钮节流状态，气泡的 `sendStatus` 由 Chat Store 管理。

在 [stores/chat.ts](../src/stores/chat.ts) 的 `sendChatMessage` 中，`session` 提供会话 ID、类型及可选对方，`type` 决定正文类别，`content` 是消息内容，`replyId` 缺失时转为 `null`。没有当前用户则早退。`clientMessageId` 在客户端生成，构成乐观气泡的 `localKey`，请求保存在 `rawPayload`。气泡先写入对应会话，再尝试向 socket 发送。发送未开始时改为 `failed`，普通消息收到自身回推才进入 `sent`，AI 问句则在本地发出后先标为 `sent`。

#### 合并乐观气泡和服务端回推

摘自 [src/stores/chat.ts](../src/stores/chat.ts) 第 138 行起。

```ts
function upsertMessageIntoList(sessionId: string, incoming: ChatMessage) {
  const list = messagesMap.value[sessionId] ? [...messagesMap.value[sessionId]] : []
  const existingIdx = list.findIndex(
    (m) =>
      (incoming.messageId && m.messageId === incoming.messageId) ||
      (incoming.clientMessageId &&
        m.clientMessageId &&
        m.clientMessageId === incoming.clientMessageId &&
        String(m.senderId) === String(incoming.senderId))
  )
  if (existingIdx >= 0) {
    const existing = list[existingIdx]
    list[existingIdx] = {
      ...existing,
      ...incoming,
      localKey: existing.localKey
    }
  } else {
    list.push(incoming)
  }
  list.sort(compareMessages)
  messagesMap.value = {
    ...messagesMap.value,
    [sessionId]: list
  }
}
```

入口按会话取数组并浅复制。`existingIdx` 先比服务端 ID，再比客户端 ID 和发送者。命中时用新字段覆盖旧字段，保留 `localKey`。未命中才追加。最终排序并替换映射中本会话的数组。Vue 也能跟踪响应式数组的原地更新，此处复制使单次替换范围更易检查。

以下是 [Chat Store](../src/stores/chat.ts) 的重发动作。

源码摘录自 [src/stores/chat.ts](../src/stores/chat.ts) 第 490 行起。

```ts
function retryMessage(msg: ChatMessage): boolean {
  const current = messagesMap.value[msg.sessionId]?.find((item) => item.localKey === msg.localKey)
  if (current?.sendStatus !== 'failed' || !current.rawPayload) return false
  const wsStore = useWebSocketStore()
  const ok = wsStore.sendJson(current.rawPayload)
  const session = sessions.value.find((s) => s.sessionId === msg.sessionId)
  const updated: ChatMessage = {
    ...current,
    sendStatus: ok ? (session?.sessionType === SessionType.ROBOT ? 'sent' : 'sending') : 'failed'
  }
  upsertMessageIntoList(msg.sessionId, updated)
  return ok
}
```

1. 用 `msg.sessionId` 和 `localKey` 找当前记录，避免根据点按钮时残留的旧对象重复发送。
2. 只有 `failed` 且保留原始载荷才继续。`sendJson(current.rawPayload)` 复用原 ID、会话与正文。
3. 成功时普通会话转为 `sending`，机器人按已有规则转为 `sent`。断线时仍为 `failed`。更新后再交给统一合并方法。
4. 消息正常回推后，`normalizeMessage` 把时间和 ID 变成组件易用的形式，并标为 `sent`。`upsertMessageIntoList` 先比 `messageId`，没有匹配时也能用同一发送者和 `clientMessageId` 识别乐观记录。合并保留旧 `localKey`，让 Vue 保留同一个气泡组件。AI 回答可能复用提问的客户端 ID，因此发送者条件不可省。

**展示路径**。`ChatWindow` 用 `v-for` 渲染 `MessageBubble`，通过 `senderId === userStore.userId` 决定气泡方向。时间分隔由 `shouldShowTimeDivider` 判断，消息时间由 `formatDividerTime` 转成可读文本。同一发送者连续发言时可压缩头像与留白。长度或会话变化触发 `watch`，DOM 更新后滚到底部。主动加载更早消息另有高度差补偿，滚动竞争的排查见第十三章。收到双格式时间时，`parseTimestamp` 将 Redis/实时的本地日期和 MySQL 的毫秒字符串转为毫秒。

### 7.5 图片、群聊、红包与 AI 的业务分支

| 功能 | 真实执行链 |
| --- | --- |
| 图片 | 输入组件检查文件大小并向上发 `sendImage`。`sendImageMessage` 申请上传地址，用预签名 PUT 上传字节，再经 WS 发送稳定对象引用。`MessageBubble` 用 `useMediaUrl` 请求短期 GET 地址。实时回推早于落库时短暂重试解析 |
| 头像 | 设置页文件事件 → `userStore.changeAvatar` → 获取签名与 PUT → `POST /api/user/update/avatar` → 更新用户 Store 和本地资料。`MediaAvatar` 共享同一签名逻辑 |
| 创建群聊 | `CreateGroupDialog` 筛正常好友并调用 `createGroupSession` → `POST /api/group`。创建者用返回值写入新会话并选中。其他在线成员由 `103` 通知新增会话。`inviteGroup` 有 HTTP 封装，当前没有邀请成员页面入口 |
| 红包 | `RedPacketDialog` 等待父级 `onSubmit`。Chat Store 走 `POST /api/chat/redPacket/send`，同一业务经后端推送形成红包气泡。点击详情时 `RedPacketDetailDialog` 先尝试领取，再查详情与领取记录 |
| AI | 聊天窗口问答走 `sessionType=2` 的实时消息，Java 侧调用 AiService 再推回复。普通或群聊的「AI 总结记录」用 `POST /api/message/summary`。`sendAiChat` 同步 HTTP 封装尚未接入主聊天入口 |

**综合练习**。双账号观察一个标签页未打开对话时的未读，以及打开对话后未读的变化。再断开实时连接发一条文本，对比 `rawPayload`、`sendStatus`、网络帧和对端列表。每一步记录 `sessionId`、`clientMessageId` 与服务端 `messageId` 分别来自哪一层。

---

## 第八章：WebSocket 实时通信

### 8.1 为什么这套 IM 使用 WebSocket

HTTP 请求适合登录、资料和历史查询，由浏览器访问接口等待响应。实时聊天需要在用户没有发起新请求时接收服务端事件。轮询实现简单，代价是每个周期都会发请求。SSE 也能做服务端到客户端推送，客户端上行需独立的 HTTP。WebSocket 握手成功后可以在一个连接里双向传文本帧。项目把一次性查询留给 HTTP，把普通发送、回推、好友和群通知交给 Netty 实时通道。

浏览器发送标准的握手请求，Netty 在本地 `19101` 的 `/ws/netty` 接收。校验通过后完成 `101` Upgrade。开发期的 Vite `/api` 代理与 Netty WS 是不同的访问链路。`buildWsUrl` 优先用登录返回地址，缺失时用兜底。无协议地址按页面是否使用 HTTPS 补 `ws://` 或 `wss://`。

### 8.2 浏览器建连、Netty 握手与 JWT 鉴权突破口

#### 为什么不能直接给浏览器 `WebSocket` 传 `Authorization` 头？
后端 Netty 服务端原本通过 HTTP 握手头 `Authorization: <accessToken>` 鉴权，但 **浏览器原生 `WebSocket` 构造函数不提供自定义请求头选项**；若把 JWT 直接拼在 URL 参数（`?token=xxx`）里，又会在浏览器历史、代理日志和控制台暴露敏感凭证。

**本项目的真实双端协同解决方案**：
1. **前端建连代码**（`src/stores/websocket.ts` 第 127 行）：
   ```ts
   const ws = new WebSocket(targetUrl, ['pulsetalk', `auth.${token}`])
   ```
   浏览器会在 HTTP Upgrade 握手请求自动带上请求头：
   `Sec-WebSocket-Protocol: pulsetalk, auth.<jwt>`
2. **后端 Netty 兼容解析**（`PulseTalk/RealTimeService/.../WebSocketAuthHeader.java` & `NettyService.java`）：
   - 先优先读取 `Authorization` 请求头（兼容 App/脚本测试客户端）；若不存在，则从 `Sec-WebSocket-Protocol` 解析 `auth.<jwt>` 取出 JWT。
   - 校验 JWT 签名并核对 Redis `access:token:{userId}` 后，把通道注册到 `ChannelManager`（建立 `userId ↔ Channel` 映射），并将请求头归一化为 `"pulsetalk"`，使 `WebSocketServerProtocolHandler("/ws/netty", "pulsetalk", true)` 返回 `101 Switching Protocols` 时**仅回显 `Sec-WebSocket-Protocol: pulsetalk`**，从而在响应中只协商应用子协议。

### 8.3 `src/stores/websocket.ts` 逐行剖析（连接维护、心跳、重连与事件分发）

#### 1. 地址拼接 `buildWsUrl`（第 30–38 行）
- 优先使用登录返回的一致性哈希节点地址 `userInfo.nettyUri`（例如 `127.0.0.1:19101/ws/netty`）；根据当前页面是 `http:` 还是 `https:` 自动拼接 `ws://` 或 `wss://`。
- 若未返回 `nettyUri`，退回环境变量 `import.meta.env.VITE_WS_FALLBACK_URL || 'ws://127.0.0.1:19101/ws/netty'`。

#### 2. 连接防重入与陈旧实例防护（第 107–166 行）
源码摘录自 [src/stores/websocket.ts](../src/stores/websocket.ts) 第 130 行起。

```ts
ws.onopen = () => {
  if (socket !== ws) return
  status.value = 'connected'
  reconnectAttempt.value = 0
  lastError.value = ''
  startHeartbeat()
}
```
- **防陈旧闭包守卫 (`if (socket !== ws) return`)**：如果快速断线重连先后创建了 `ws1` 和 `ws2`，万一旧的 `ws1` 延迟触发了 `onclose` 或 `onerror`，该守卫能直接丢弃旧实例事件，避免错误修改新连接 `ws2` 的状态或错误触发重连！

#### 3. 四个核心回调事件与生命周期管理
- **`onopen`**：连接握手成功，状态置为 `'connected'`，清零重连计数 `reconnectAttempt`，立即启动 25 秒心跳定时器。
- **`onmessage`**：收到服务端文本帧时调用 `handleRawMessage(event.data)`：
  - 若为 `"pong"`（心跳回应），直接 `return` 忽略；
  - 否则用 `parseBigIntJson`（`json-bigint`）无损解析为对象，读取 `Number(parsed.type)` 进行**消息类型识别与分发**：
    - `101 / 102 / 103 / 104`（系统通知）→ 遍历触发 `notificationListeners` 集合中的回调；
    - 其余（`0/1/2/3` 聊天消息）→ 遍历触发 `chatListeners` 集合中的回调（跨组件/多会话通知由 `chatStore` 按 `parsed.sessionId` 分发入对应桶 `messagesMap[sessionId]`）。
- **`onerror`**：记录友好错误提示 `'WebSocket 连接异常'`（浏览器安全策略不会暴露详细网络错给 `onerror`，随后可在 `onclose` 查看关闭码，部分握手失败仍只有通用异常信息）。
- **`onclose`**：清空 `socket` 引用与定时器；若 `manualClose === true`（用户主动退出或调用 `disconnect()`），停在 `'disconnected'` 不再重连；否则非正常断开时调用 `scheduleReconnect()`。

#### 4. 心跳与指数退避重连（第 40–77 行）
- **心跳保活（`startHeartbeat`）**：每 `25000ms`（25 秒）检查 `socket.readyState === WebSocket.OPEN` 后发送纯文本 `"ping"`，后端 `WebSocketHandel` 返回 `"pong"`，防止被网关或 NAT 闲置超时（后端 `IdleStateHandler`）回收。
- **指数退避重连（`scheduleReconnect`）**：
  - 无 Token 或已有 `reconnectTimer` 时直接忽略，避免重复调度。
  - 重连等待时间按 `Math.min(2000 * Math.pow(2, reconnectAttempt.value - 1), 30000)` 增长（`2s → 4s → 8s → 16s → 最大 30s`），防止服务端重启瞬间被海量客户端同时打爆（惊群效应）。
  - **动态重查节点路由**：第 74 行重连前先执行 `await userStore.getLatestNettyUri()` 请求 `GET /api/user/refresh/uri`，重新查询服务发现分配的地址。请求失败时 User Store 会回退到已有地址。多节点消息路由并未在本地单实例回归中验证。

#### 5. 连接关闭与全局唯一监听注册（`disconnect` & `src/composables/useWebSocket.ts`）
- 主动调用 `disconnect()` 时先置 `manualClose = true`、调用 `clearTimers()` 清理心跳和重连定时器、再用 `socket.close(1000, 'client logout')` 正常关闭。
- `useWebSocket.ts` 用模块级单例变量 `stopChatSub` 和 `stopNoticeSub` 在 `setup()` 前先执行 `teardownListeners()`，使常规再次 `setup` 前会先取消旧订阅。查看重复收包时仍要区分订阅次数和 Java 回推帧数。

#### 6. 两类业务事件的分发代码

摘自 [src/stores/websocket.ts](../src/stores/websocket.ts) 第 79 行起。

```ts
function handleRawMessage(raw: string) {
  if (raw === 'pong') {
    return
  }
  let parsed: Record<string, unknown>
  try {
    parsed = parseBigIntJson<Record<string, unknown>>(raw)
  } catch {
    return
  }
  if (!parsed || typeof parsed !== 'object') return

  const msgType = Number(parsed.type)
  if (
    msgType === MessageType.SYSTEM_NEW_APPLY ||
    msgType === MessageType.SYSTEM_NEW_SESSION ||
    msgType === MessageType.SYSTEM_NEW_GROUP_SESSION ||
    msgType === MessageType.SYSTEM_GROUP_KICK
  ) {
    const notice = parsed as unknown as SystemNotificationMessage
    notificationListeners.forEach((fn) => fn(notice))
    return
  }

  const chatMsg = parsed as unknown as MessageResponse
  chatListeners.forEach((fn) => fn(chatMsg))
}
```

`pong` 直接结束处理。无损 JSON 解析失败时也结束本帧分发。对象检查之后，`Number(parsed.type)` 统一处理数字与数字字符串。四类通知进入通知集合，`return` 阻止继续进入聊天回调。其余对象交给聊天集合。双重类型断言不会执行运行时校验，调试时应从实际帧核对必要字段。

### 8.4 用户 A 发消息到用户 B 收消息全链路剖析

```mermaid
flowchart LR
    A["用户 A 在 MessageInput 按 Enter"] --> B["ChatWindow -> chatStore.sendChatMessage (乐观消息进 messagesMap)"]
    B --> C["wsStore.sendJson (JSON.stringify 发出 MessageRequest)"]
    C --> D["RealTimeService (Netty WebSocketHandel)"]
    D --> E["分配 Snowflake messageId 并发往 Kafka push-topic & store-topic"]
    E --> F["RealTimeService ConsumerMessageService 消费 push-topic"]
    E --> G["OfflineDataService 消费 store-topic 写入 MySQL (+ Canal 写入 Redis)"]
    F --> H["ChannelManager 查找发送方和接收方 Channel 并写回 TextWebSocketFrame"]
    H --> I["用户 B 浏览器 ws.onmessage -> parseBigIntJson"]
    I --> J["chatStore.handleIncomingChatMessage (归一化/去重/排序/未读+1/会话置顶)"]
    J --> K["Vue 3 Proxy 触发 ChatWindow & SessionList 自动重绘界面"]
```

### 8.5 消息字段与前后端边界

下面是普通文本的协议示意。ID 为教学样例。字段对应 [前端消息类型](../src/types/message.ts) 与 [Java MessageRequest](../../PulseTalk/Common/src/main/java/com/shanyangcode/common/model/dto/MessageRequest.java)。

```json
{
  "sessionId": "2000000000000000101",
  "senderId": "2000000000000000102",
  "receiverId": "2000000000000000103",
  "type": 0,
  "sessionType": 0,
  "body": { "content": "你好", "replyId": null },
  "clientMessageId": "msg_example_1"
}
```

- `type` 决定内容与分发。`0` 文本、`1` 图片、`2` Emoji、`3` 红包。可见的选表情按钮把字符追加到草稿，提交走 `0`，而 `useMessage.sendEmoji` 本身支持 `2`。红包创建走 HTTP，气泡消费后端推送。
- `sessionType` 决定后端按单聊、群聊还是 AI 消费。`0`、`1`、`2` 分别对应这三种类型。群聊构建请求时 `receiverId` 为 `undefined`，JSON 序列化省略该字段，接收者从会话成员关系取得。
- 发送方提供 `clientMessageId`。Netty 赋 `messageId` 和创建时间，Java 回推形成 [MessageResponse](../../PulseTalk/Common/src/main/java/com/shanyangcode/common/model/vo/MessageResponse.java)。实时日期是上海时区的秒级文本，历史冷数据可以是毫秒数字字符串。发送请求与回推不是同一个对象。普通单聊中发送者和接收者都可能收到同一条回推。
- `101` 好友申请、`102` 单聊建立、`103` 群聊通知走通知订阅。`104` 被前端分类为系统通知，但 `handleIncomingSystemNotification` 目前只处理 `101` 至 `103`。项目尚未接入 `104` UI 行为。
- AI 回复生成新的服务端消息 ID，回推会复用请求的 `clientMessageId` 并将发送者设为 AI。普通单聊的自回推不适用于这条分支。前端的发送者条件防止问答合并为一条。红包历史或推送的 `body.content` 可能为嵌套 JSON 字符串，前端同时兼容外层已分字段与从正文解析的形式。
- 本项目用**文本帧** `ping`、`pong` 做应用层心跳。后端响应后前端直接返回。浏览器端没有看见 `pong` 即主动超时判死的计时器。`onerror` 记录异常，退避通常由 `onclose` 调度。
- `WebSocket.OPEN` 表示可写入当前连接，`socket.send` 返回后只表示客户端调用完成。`sent` 是界面收到自身回推后的状态，无法推出接收者已阅读或 MySQL 已经写入。当前没有客户端回执超时转失败或后台持久化发送队列。

### 8.6 从实时推送追到存储的时序

```mermaid
sequenceDiagram
    participant A as A ChatWindow 和 Chat Store
    participant WA as A websocket.ts
    participant N as Netty WebSocketHandel
    participant K as Kafka
    participant P as ConsumerMessageService
    participant O as ConsumerOfflineService
    participant DB as MySQL message
    participant C as CanalClient
    participant R as Redis 会话 ZSet
    participant WB as B websocket.ts
    participant B as B Chat Store 和 Vue
    A->>A: sendChatMessage 生成 clientMessageId 与本地气泡
    A->>WA: sendJson 传入 MessageRequestPayload
    WA->>N: WebSocket 文本 JSON
    N->>N: 分配 messageId 和 createdTime
    N->>K: 发往 store-topic 和 push-topic
    par 存储路径
        K->>O: 消费 store-topic
        O->>DB: MessageServiceImpl 保存消息
        DB-->>C: Canal 读取 INSERT binlog
        C->>R: 写入会话 ZSet 热数据
    and 普通单聊实时路径
        K->>P: 消费 push-topic
        P->>P: signalMessage 查询 A 和 B 的 Channel
        P-->>WA: 同一消息回推给 A
        WA->>A: 按客户端 ID 与发送者合并
        P-->>WB: MessageResponse 文本帧
        WB->>WB: onmessage 与 parseBigIntJson
        WB->>B: useWebSocket 回调分发消息
        B->>B: 归一化后更新会话分桶与未读
        B->>B: Vue 更新气泡和会话摘要
    end
```

读代码时，从 [WebSocketHandel.java](../../PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketHandel.java) 的 `sendMessageKafka` 分两路走。存储路到 [ConsumerOfflineService](../../PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/consumer/ConsumerOfflineService.java) 和 [CanalClient](../../PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/client/CanalClient.java)。推送路到 [ConsumerMessageService](../../PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/ConsumerMessageService.java)。两个主题异步消费，无法把执行图读成数据库先写后推的固定顺序。握手从 [WebSocketAuthHeader](../../PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketAuthHeader.java) 开始，再进入 [NettyService](../../PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/NettyService.java) 配置的协议 Handler。

**练习**。用两个本地独立账号看 WS Messages。先识别一次 `101` 和普通聊天帧，再确认发方回推字段、接收方气泡和刷新后历史。断开再恢复实时服务后记录暂停时长与尝试次数，解释为什么 `onerror` 的错误状态不等于重连的触发点。

---

## 第九章：前端组件设计

先看组件的公开契约，再读内部事件和状态。表中的 `v-model` 指父组件绑定的 `modelValue` 与 `update:modelValue`。浏览器点击或键盘事件属于 DOM 事件，表中的 Emits 指组件主动向父组件发出的事件。`—` 表示该组件未声明对应的业务契约。

| 组件与位置 | 职责 | Props / Emits | Store 或 API | 父子关系 |
| --- | --- | --- | --- | --- |
| [MainLayout](../src/layouts/MainLayout.vue) | 登录后骨架和实时初始化 | — / — | User、Friend、Chat，WS 经 `useWebSocket` | 根 RouterView 的父路由组件，自身还有子路由出口 |
| [侧边导航](../src/layouts/MainLayout.vue) | 标记当前页、连接状态、两类未读和退出入口 | 内嵌模板 / — | 读 Chat 和 Friend 的未读，读 WS 状态 | `MainLayout` 的 `aside.nav-rail`，没有独立的 Sidebar 文件 |
| [Chat 页面](../src/views/Chat/index.vue) | 装配列表、窗口和弹窗 | — / — | 页面本身无 Store 和 API 调用 | 内层 RouterView 下，父级拥有两种弹窗显隐 |
| [SessionList](../src/components/chat/SessionList.vue) | 显示和筛选会话摘要 | — / `addFriend`、`createGroup` | Chat，选会话经 Store 查历史 | Chat 页左列，向它发打开弹窗事件 |
| [Contact 页面](../src/views/Contact/index.vue) | 好友列表、好友详情和关系操作 | — / — | Friend、Chat，好友筛选/详情/删好友/拉黑经 Store | 内层 RouterView 下，列表与资料均在本页实现 |
| [ChatWindow](../src/components/chat/ChatWindow.vue) | 聊天顶栏、滚动、发送和红包窗口协调 | — / — | User、Chat、WS，历史、总结、发送经 Store/`useMessage` | Chat 页右列，向气泡传状态并监听输入组件 |
| [MessageBubble](../src/components/chat/MessageBubble.vue) | 按类型绘制单条消息 | `message`、`isSelf`、`compact`、`showTimeDivider`、`showSenderName`、`senderName`、可选 `senderAvatar` / `retry`、`openRedPacket` | 无直接 Store，图片经 `useMediaUrl` 签发 | ChatWindow 的子项，嵌入 MediaAvatar 与 Element Plus 图片 |
| [MessageInput](../src/components/chat/MessageInput.vue) | 草稿、快捷键、图片和工具按钮 | `isAiSession`、`wsConnected`、可选 `uploadingImage` / `sendText`、`sendImage`、`openRedPacket` | — | ChatWindow 底部，当前父级未传 `uploadingImage` |
| [FriendApply 页面](../src/views/FriendApply/index.vue) | 申请列表和处理状态 | — / — | Friend、Chat，申请与未读走 Store | 内层 RouterView 下，可打开 AddFriendDialog |
| [AddFriendDialog](../src/components/contact/AddFriendDialog.vue) | 全站查用户和发送申请 | 显隐模型 / `update:modelValue` | User、Friend，查找与申请经 Store | Chat、Contact、FriendApply 复用 |
| [Settings 页面](../src/views/Settings/index.vue) | 个人资料、头像、连接状态和手动重连 | — / — | User、WS、Chat、Friend，上传和路由刷新经 User Store | 内层 RouterView 下，使用 MediaAvatar |
| [Login 页面](../src/views/Login/index.vue) | 登录、注册、表单校验和错误显示 | — / — | User，登录/注册经 Store | 根 RouterView 下，使用 Element Plus 表单 |
| [CreateGroupDialog](../src/components/chat/CreateGroupDialog.vue) | 勾选好友并创建群聊 | 显隐模型 / `update:modelValue` | Friend、Chat，建群经 Friend Store | Chat 和 Contact 打开，创建后写回 Chat Store |
| [RedPacketDialog](../src/components/chat/RedPacketDialog.vue) | 收集红包金额、数量与祝福语 | `sessionType`、`onSubmit`、显隐模型 / `update:modelValue` | 无直接调用，提交交给父级 | ChatWindow 打开并传异步回调 |
| [RedPacketDetailDialog](../src/components/chat/RedPacketDetailDialog.vue) | 尝试领取并展示详情 | `redPacketId`、显隐模型 / `update:modelValue` | User、`receiveRedPacket`、`getRedPacketDetail` | 聊天气泡发事件后由 ChatWindow 打开 |
| [MediaAvatar](../src/components/MediaAvatar.vue) | 解析头像、传递样式与插槽 | 可选 `src` / 无声明事件 | 无直接 Store，签名经 `useMediaUrl` | 资料、消息气泡、导航、列表等共同使用 |

### 9.1 主布局与侧栏

在 [MainLayout.vue](../src/layouts/MainLayout.vue) 看 `onMounted` 和 `handleLogout`。`ws.setup` 建立订阅，随后三个初始化请求可以并行。切换子路由不需要销毁主布局。侧栏每个按钮在点击时调用 `router.push`，`route.path.startsWith` 推导高亮类。消息角标读 `chatStore.totalUnreadCount`，申请角标读 `friendStore.unreadApplyCount`，零时隐藏。头像的点取 `ws.status.value`，表示**本页实时连接**，不代表某好友在线。挂载代码见第二章生命周期小节。扩展导航时先加具体路由，再在这里接入按钮和高亮条件。

### 9.2 Chat 页面与会话列表

[Chat 页面](../src/views/Chat/index.vue) 的两个 `ref(false)` 属于页面局部状态。`SessionList` 的两个事件只告诉父页面用户要打开哪类弹窗，父页面把布尔值传给实际的 Dialog。这样可以增加弹窗规则，同时保持列表的筛选逻辑独立。

源码摘录自 [src/components/chat/SessionList.vue](../src/components/chat/SessionList.vue) 第 82 行起。

```ts
const filteredSessions = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  if (!q) return chatStore.sessions
  return chatStore.sessions.filter(
    (s) => s.name.toLowerCase().includes(q) || s.lastMessage.toLowerCase().includes(q)
  )
})

function handleAction(cmd: string) {
  if (cmd === 'addFriend') emit('addFriend')
  if (cmd === 'createGroup') emit('createGroup')
}
```

`keyword` 先去空白并统一小写，空关键字复用原列表。有值时只匹配会话名与最后一条消息。`handleAction` 由 Element Plus 的菜单命令触发，分别向父级提交两个无参事件。变更筛选应在 computed 里保留纯计算。调试时顺便看模板点击会话的 `selectSession`，那条路径直接操作 Store。

### 9.3 好友列表、详情与申请页

联系人列表的 `handleFilter` 和 `selectFriend` 已在第七章展开。选中项高亮使用本地 `selectedId`，详情用 `computed` 读取共享 `selectedFriendDetail`。布局左侧负责选择，右侧的 `v-if="detail"` 控制卡片。扩展详情字段时按 `FriendDetailVO → API 返回 → Store → 模板` 的顺序核对。没有详情字段时先做正确占位。

[FriendApply](../src/views/FriendApply/index.vue) 用 `item.userId` 和 `item.time` 组合成列表键。仅在自己是接收方且状态允许时展示按钮。`accept` 等待处理动作，再在返回值里检查 `sessionId`，源码见第七章。若加过滤标签，先派生新的显示数组，保留 Store 中的原始申请和未读数量。

### 9.4 聊天窗口

源码摘录自 [src/components/chat/ChatWindow.vue](../src/components/chat/ChatWindow.vue) 第 137 行起。

```ts
function scrollToBottom() {
  nextTick(() => {
    const el = msgScrollRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

watch(
  () => [session.value?.sessionId, messages.value.length],
  () => {
    scrollToBottom()
  },
  { flush: 'post' }
)
```

`msgScrollRef` 绑定的是滚动容器。`nextTick` 等待 DOM 更新，存在容器才写 `scrollTop`。`watch` 每次跟踪会话 ID 和消息个数，在渲染后调用该方法。加「定位某条消息」时按同一规则先等待节点出现，并区分切换会话、实时追加和加载更早消息三个滚动来源。

### 9.5 消息气泡

源码摘录自 [src/components/chat/MessageBubble.vue](../src/components/chat/MessageBubble.vue) 第 112 行起。

```ts
const isAiSender = computed(() => props.message.senderId === AI_ASSISTANT_ID)

const { url: imageUrl, retrySignedUrl, refreshIfExpired } = useMediaUrl(
  () => props.message.type === MessageType.IMAGE ? props.message.body?.content : undefined,
  () => ({ sessionId: props.message.sessionId, messageId: props.message.messageId })
)
```

第一行根据 AI 用户 ID 派生文字占位与样式。第二段仅让图片消息提供媒体引用，给签名器的作用域同时包含会话 ID 与消息 ID。重试事件把整条 `ChatMessage` 交回父级，红包点击提交红包 ID。加一种显示类型时先核对协议与 `MessageType`，再扩展互斥模板分支。既有回退分支用 Vue 文本插值呈现正文。

### 9.6 消息输入

源码摘录自 [src/components/chat/MessageInput.vue](../src/components/chat/MessageInput.vue) 第 106 行起。

```ts
function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    submit()
  }
}

function submit() {
  if (sending.value) return
  const text = draft.value.trim()
  if (!text) return
  sending.value = true
  try {
    emit('sendText', text)
    draft.value = ''
  } finally {
    window.setTimeout(() => {
      sending.value = false
    }, 150)
  }
}
```

`handleKeydown` 区分 Enter 和 Shift+Enter，前者取消默认换行。`submit` 过滤重复点击和空文本后向上发事件并清草稿。`finally` 的 150 ms 只处理按钮节流。调整键盘快捷键时，可把中文输入法的组合输入与真正提交列为两种验收场景。扩大文件选择范围时，同时确认后端可接收的数据类型和大小。

### 9.7 用户资料与连接诊断

源码摘录自 [src/views/Settings/index.vue](../src/views/Settings/index.vue) 第 90 行起。

```ts
async function handleAvatarChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return

  uploading.value = true
  try {
    await userStore.changeAvatar(file)
    ElMessage.success('头像更新成功')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '头像更新失败')
  } finally {
    uploading.value = false
  }
}
```

事件对象转换成文件输入后读第一项。清空 DOM 输入允许下一次重新选择同一个文件。没有文件时提前返回。`uploading` 绑定按钮加载态，上传结果通过 Store 传播到其他头像。`reconnectWs` 先关闭当前连接，再在新路由地址上调用 `setup`。成功提示表示发起连接，连接是否建立看 Store 的 `status`。

### 9.8 好友与建群弹窗

源码摘录自 [src/components/contact/AddFriendDialog.vue](../src/components/contact/AddFriendDialog.vue) 第 82 行起。

```ts
async function handleSearch() {
  if (!keyword.value.trim()) {
    ElMessage.warning('请输入对方邮箱或手机号')
    return
  }
  searching.value = true
  searched.value = false
  foundUser.value = null
  try {
    foundUser.value = await friendStore.searchUserByKeyword(keyword.value)
  } catch {
    foundUser.value = null
  } finally {
    searching.value = false
    searched.value = true
  }
}
```

空关键字直接提示。每次搜索把旧结果清掉，再把查询结果赋给 `foundUser`。Promise 拒绝时置空，最后打开「已搜索」标记。若需要区分「未找到」和「网络失败」，可在页面状态中增加明确结果，并保留统一拦截器的提示含义。

源码摘录自 [src/components/chat/CreateGroupDialog.vue](../src/components/chat/CreateGroupDialog.vue) 第 52 行起。

```ts
const normalFriends = computed(() =>
  friendStore.friends.filter((f) => f.status === FriendStatusEnum.NORMAL)
)

watch(visible, (open) => {
  if (open) {
    selectedIds.value = []
    friendStore.fetchFriends()
  }
})
```

`normalFriends` 从共享好友列表过滤正常关系。弹窗每次打开都会清掉上一次的选择，并刷新候选数据。`submit` 使用建群返回值写入并选中新群。要展示部分失败信息，可从现有响应的 `failedMemberIds` 开始核对。

### 9.9 红包弹窗与复用组件

[红包表单](../src/components/chat/RedPacketDialog.vue) 的 `onSubmit` 是可等待的 prop。`await props.onSubmit(...)` 让弹窗在请求完成后才关闭，并用 `finally` 恢复按钮。单聊时传普通红包、数量 1，群聊才开放类型与数量。调整校验要同时核对服务端接口的限制。

源码摘录自 [src/components/chat/RedPacketDetailDialog.vue](../src/components/chat/RedPacketDetailDialog.vue) 第 58 行起。

```ts
watch(
  () => [visible.value, props.redPacketId] as const,
  async ([open, rpId]) => {
    if (!open || !rpId) return
    loading.value = true
    detail.value = null
    receiveMessage.value = ''
    receivedAmount.value = null
    try {
      const uid = userStore.userId
      if (uid) {
        try {
          const recv = await receiveRedPacket({ userId: uid, redPacketId: rpId })
          receiveMessage.value = recv.message
          receivedAmount.value = recv.amount
        } catch {
          // 自己发的或不可领取时仅展示详情
        }
      }
      detail.value = await getRedPacketDetail(rpId)
    } finally {
      loading.value = false
    }
  }
)
```

监听器同时读弹窗开关和红包 ID。两个条件满足后，先清上次记录，当前用户存在时尝试领取，再请求详情。领取失败时仍读取详情，`finally` 清加载。观看详情本身会触发一次领取动作。如果新增纯查看入口，必须在界面流程中区分「查询」与「领取」，避免把这段 watch 原封不动放进去。

[MediaAvatar](../src/components/MediaAvatar.vue) 的完整代码见第二章。其根组件支持 `size` 和 `class` 透传，`src` 自己消费，默认插槽提供字母或文字回退。若要更改所有头像的加载失败逻辑，应先查 `useMediaUrl`，只改某个页面的占位文字则从该页面传入的槽内容入手。

---

## 第十章：CSS 与页面布局

### 10.1 盒模型、SCSS 变量与组件样式隔离（`<style scoped>`）

1. **盒模型（`src/assets/styles/global.scss`）**：
   ```scss
   * {
     box-sizing: border-box;
   }
   ```
   标准盒模型（`content-box`）中，`width: 296px` 加上 `padding` 和 `border-right: 1px` 会实际占用超过 `296px` 导致横向溢出滚动条；本项目全局统一设为 `border-box`（IE 盒模型），保证设定的宽高即元素最终外边距以内的总尺寸。
2. **SCSS 预处理器（`src/assets/styles/variables.scss`）**：
   定义了全站统一的设计 Token——如 `$bg-sidebar: #22262e`、`$bg-list: #f7f8fa`、`$bg-chat: #f2f4f7`、`$brand-primary: #1677ff`、`$bubble-self: #d9ebff`、`$bubble-peer: #ffffff`。各组件内通过 `@use '@/assets/styles/variables.scss' as *;` 按现代 Sass 模块语法引入，改一处变量即可全局换肤。
3. **样式隔离原理（`<style scoped>`）**：
   项目含组件样式的 SFC 采用 `<style scoped lang="scss">`，`App.vue` 和 `MediaAvatar.vue` 没有自身样式块。Vue 编译器会在构建时给组件内所有 DOM 加上唯一属性（如 `data-v-7ba5bd90`），并自动把 `.session-item` 编译成 `.session-item[data-v-7ba5bd90]`——同名类通常通过生成的作用域选择器区分。父组件可给子组件根元素布局样式，第三方内部结构需要判断是否用 `:deep()`。

### 10.2 Flex 布局、Grid 布局、定位与响应式设计

- **Flex 布局（项目骨架主力）**：用于一维主轴排列。整个桌面端 IM 从左到右（`display: flex`）、从上到下（`flex-direction: column`）全部由 Flex 构建。
- **Grid 布局（二维网格主力）**：
  - `Login/index.vue` 第 320 行登录壳容器：`.login-shell { display: grid; grid-template-columns: 1.05fr 1fr; }` 实现左右比例分栏。
  - `MessageInput.vue` 第 195–197 行 Emoji 选择器：`.emoji-grid { display: grid; grid-template-columns: repeat(6, 1fr); gap: 6px; }` 自动排成整齐的 6 列矩阵。
- **定位（`position: relative / absolute`）**：
  - `MainLayout.vue` `.ws-dot`（绿点）和 `SessionList.vue` `.unread-badge`（红点）均采用“父级设 `relative`，角标设 `absolute; top: -4px; right: -4px`”实现精准悬浮角标。
  - `Login/index.vue` 第 506–515 行 Tab 下划线利用 `::after` 伪元素配合 `position: absolute; bottom: -1px` 对齐底部边框。
- **响应式设计**：
  `Login/index.vue` 第 324–326 行通过 `@media (max-width: 780px) { grid-template-columns: 1fr; }` 让小屏窗口下双栏登录自动堆叠成上下单栏；主聊天界面的 `.chat-window` 采用 `flex: 1` 随窗口宽度自适应伸缩，并把消息内容限制在 `max-width: 70%`。

### 10.3 经典微信风三栏布局与独立滚动区域实现原理

打开 `MainLayout.vue` → `Chat/index.vue` → `SessionList.vue` / `ChatWindow.vue`，三栏布局实际由 4 个 Flex 容器接力完成：

1. **全屏锁死防整页滚动**（`MainLayout.vue` 第 165–171 行）：
   `.main-layout { width: 100vw; height: 100vh; display: flex; overflow: hidden; }`
   浏览器外框不出现滚动条，只允许内部指定面板各自独立滚动。
2. **固定左侧 + 自适应右侧**：
   - `.nav-rail { width: 68px; flex-shrink: 0; }`：加 `flex-shrink: 0` 防止窄屏下导航栏被挤压变形。
   - `.main-stage { flex: 1; min-width: 0; }`：**`min-width: 0` 是 Flex 布局防撑破的灵魂**！没有它，子元素内部出现长字符串（`white-space: nowrap` 的预览文本）时会自动把 Flex 子项撑宽超出屏幕！
3. **中间会话栏固定宽度 + 内部独立滚动**（`SessionList.vue` 第 99–122 行）：
   - `.session-panel { width: 296px; flex-shrink: 0; display: flex; flex-direction: column; height: 100%; }`
   - 顶部搜索框固定高度不缩，中间消息列表设 `.session-list { flex: 1; overflow-y: auto; }` 即可在列表内独立上下滚动。
4. **右侧聊天窗三段式纵向 Flex**（`ChatWindow.vue` + `MessageInput.vue`）：
   - 顶栏 `.chat-header { height: 62px; flex-shrink: 0; }`
   - 中部消息视口 `.message-viewport { flex: 1; overflow-y: auto; }`（唯一滚动区）
   - 底部输入区 `.input-container { height: 158px; flex-shrink: 0; }`

### 10.4 聊天气泡左右反转与文本排版技巧

查看 `src/components/chat/MessageBubble.vue` 第 156–248 行：
- 别人的消息默认 `.message-row { display: flex; align-items: flex-start; }`（头像在左，`.content-col` `align-items: flex-start` 气泡靠左）。
- 自己的消息只需要加上 `.is-self { flex-direction: row-reverse; }` 瞬间把头像翻到右侧，并配合 `.content-col { align-items: flex-end; }`、`background: $bubble-self (#d9ebff)` 与 `border-top-right-radius: 4px`（微信风小尖角）完成区分。
- 长文本排版关键两条：`white-space: pre-wrap;`（保留用户输入与 AI 回复的 `\n` 换行符）+ `word-break: break-word;`（遇到超长英文 URL 自动换行，不撑破 70% 最大宽度容器）。

### 10.5 如何快速调整布局宽度、间距与配色？

- **调整导航栏或会话列表宽度**：改 `MainLayout.vue` `.nav-rail` 的 `width: 68px`，或改 `SessionList.vue` `.session-panel` 与 `Contact/index.vue` `.contact-list-panel` 的 `width: 296px`。
- **调整全局配色**：直接修改 `src/assets/styles/variables.scss` 中的品牌主色 `$brand-primary`、自己气泡色 `$bubble-self` 或侧边栏深色 `$bg-sidebar`。
- **调整输入区高度**：修改 `MessageInput.vue` `.input-container` 的 `height: 158px`。

---

## 第十一章：前端工程化

### 11.1 npm 与依赖版本

`package.json` 描述依赖范围和运行脚本，`package-lock.json` 锁定安装对应的完整依赖树。依赖变更时核对两者。已有锁文件的环境可用 `npm ci` 安装。下表是当前锁文件与工作区安装一致的直连依赖版本，可用 `npm ls --depth=0` 检查。

| 用途 | 包 | 声明范围 | 锁定并已安装 |
| --- | --- | --- | --- |
| 渲染 | Vue | `^3.5.13` | `3.5.47` |
| 路由 | Vue Router | `^4.5.0` | `4.6.5` |
| 共享状态 | Pinia | `^2.3.1` | `2.3.1` |
| HTTP | Axios | `^1.7.9` | `1.22.0` |
| UI | Element Plus、图标 | `^2.9.5`、`^2.3.1` | `2.14.9`、`2.3.2` |
| 大整数 JSON | json-bigint | `^1.0.0` | `1.0.0` |
| 开发与构建 | Vite、Vue 插件 | `^6.1.0`、`^5.2.1` | `6.4.6`、`5.2.4` |
| 静态检查 | TypeScript、vue-tsc、Node 类型 | `^5.7.3`、`^2.2.0`、`^22.13.4` | `5.9.3`、`2.2.12`、`22.20.7` |
| 样式编译 | Sass | `^1.85.0` | `1.108.2` |

来源见 [package.json](../package.json) 与 [package-lock.json](../package-lock.json)。

### 11.2 Vite 配置与三类访问地址

| 变量 | 当前开发配置 | 实际读取位置与职责 |
| --- | --- | --- |
| `VITE_API_PROXY_TARGET` | `http://127.0.0.1:10011` | `vite.config.ts` 用 `loadEnv(mode, process.cwd(), '')` 读取，在开发服务器侧转发 `/api` |
| `VITE_API_BASE_URL` | 空字符串 | `request.ts` 读 `import.meta.env`。留空时 API 为页面同源上的相对路径，指定网关 URL 会直接请求该来源 |
| `VITE_WS_FALLBACK_URL` | `ws://127.0.0.1:19101/ws/netty` | `websocket.ts` 在没有可用 `nettyUri` 时读取。登录返回的绝对 WS 地址会原样使用 |

`vite.config.ts` 的 `@` 别名负责实际模块解析，`tsconfig.app.json` 的 `paths` 让 TypeScript 找到对应类型。开发模式编译 SFC 和 SCSS 并支持 HMR。生产构建输出 `dist`，常见 JS/CSS 文件名包含内容哈希。前端引用的 `VITE_` 值会随构建进入可见产物，数据库密码和私钥应留在后端环境。静态部署设置变更通常需要重建或提供额外的运行时配置机制，当前前端从构建注入读取。实际配置见 [vite.config.ts](../vite.config.ts)、[开发环境模板](../.env.development.example)。

### 11.3 启动、检查与本地预览

从 `PulseTalk-Web` 运行。启动所需的后端与本地测试注意事项可以参见 [Windows 启动手册](../../PulseTalk/README-WINDOWS.md)。

```powershell
npm ci
npm run dev -- --strictPort

.\node_modules\.bin\vue-tsc.cmd --noEmit -p tsconfig.app.json
.\node_modules\.bin\vue-tsc.cmd --noEmit -p tsconfig.node.json
npm run build
npm run preview
```

- 开发地址默认 `127.0.0.1:5173`，预览脚本默认端口 `4173`。预览用于看构建产物，真实联调时核对 API 转发与 WebSocket 地址是否可达。
- `npm run type-check` 当前是 `vue-tsc --noEmit`。根 `tsconfig.json` 只列项目引用，`files` 为空。本次用 `--listFilesOnly` 核对发现默认脚本没有列出业务输入。请用上面的显式项目检查验证应用与 Vite 配置。`npm run build` 中的 `vue-tsc -b` 使用构建模式处理两项引用，随后执行 `vite build`。
- 代码组织依靠目录边界、TypeScript `strict` 与构建检查。当前未配置 ESLint 或 Prettier 的项目脚本与配置文件。前端工程配置见 [根 tsconfig](../tsconfig.json)、[应用 tsconfig](../tsconfig.app.json)、[工具 tsconfig](../tsconfig.node.json)。

### 11.4 部署需要验证的路由与连接

发布 `dist` 至静态服务器，为 `createWebHistory()` 做 SPA 回退。例如直接刷新 `/chat` 时返回 `index.html`，供 Vue Router 解析。把 `/api/**` 交给网关。开发服务器的 `server.proxy` 无法随静态文件上线。WebSocket 需要代理放行 Upgrade，并让登录返回的 `nettyUri` 对浏览器可达。HTTPS 页面应使用 `wss://`，同时核对 MinIO 签名使用浏览器可达的地址。网关、Netty 与存储的代理属于部署配置，项目目录提供的是 Vite 前端构建和本地开发配置。

**练习**。在刚构建的产物上对比从登录页进入 `/chat` 和直接刷新 `/chat` 的 Doc 请求。再打开 Network，分别确认页面静态文件、`/api` 请求、WebSocket 和 MinIO 资源走的地址。

---

## 第十二章：项目完整运行流程

### 12.1 从打开网站到退出登录的 13 步真实闭环

1. **打开网站**：浏览器请求 `http://127.0.0.1:5173`，Vite 返回 `index.html`，加载 `src/main.ts`，注册 Pinia / Router / Element Plus 并触发 `router.beforeEach`，检查 `sessionStorage` 无凭证后跳转 `/login`。
2. **用户登录**：用户在 `Login/index.vue` 点击预设账号或输入账密点登录，校验通过后调用 `userStore.login()` → `POST /api/user/login/password` → `GateWay` 放行 → `UserService` 校验密码并按一致性哈希返回 `nettyUri`。
3. **保存认证信息**：`userStore` 把 `accessToken`、`refreshToken` 与 `userInfo` 同步存入 Pinia 内存与 `window.sessionStorage`，随后 `router.replace('/chat')` 通过路由守卫进入 `MainLayout.vue`。
4. **加载用户信息**：`MainLayout.onMounted()` 调用 `userStore.refreshProfile()`（`GET /api/contact/{userId}/friend/{userId}`），更新本地昵称、头像、个性签名等最新资料。
5. **加载好友列表**：同时在 `MainLayout.onMounted()` 中，`chatStore.initSessions()` 调用 `friendStore.fetchFriends()`（`GET /api/contact/{userId}/friend`）获取好友 DTO 列表，并并行调用 `friendStore.fetchUnreadCount()` 填充未读申请红点。
6. **加载会话列表**：`chatStore.initSessions()` 结合 `getUserSessionIds`、`getSessionReceivers`、`getSessionNicknames` 组装单聊、AI 机器人、群聊三类 `ChatSession`，并发拉取每个会话的最新一条历史消息，再按 `offlineTime` 条件补拉离线消息，按时间倒序排好并默认选中第一条会话。
7. **建立 WebSocket**：`MainLayout.onMounted()` 调 `useWebSocket().setup(nettyUri)`，连接尝试与加载数据可同时进行。在 `useWebSocketStore` 内通过子协议 `['pulsetalk', 'auth.<jwt>']` 与 `RealTimeService` Netty 完成握手鉴权并开启 `25s` `ping/pong` 心跳。
8. **搜索好友**：用户打开 `AddFriendDialog.vue` 输入邮箱或手机号，调 `friendStore.searchUserByKeyword()` → `GET /api/contact/{userId}/user/search` 返回 `FriendDetailVO`。
9. **发送好友申请**：用户填写附言点发送，调 `friendStore.applyFriend()` → `POST /api/contact/{userId}/friend/{receiverId}`；后端入库并通过 Kafka 推送 `type=101` 通知给对方（对方浏览器收到后自动刷新 `unreadApplyCount` 与申请列表）。
10. **对方同意好友申请**：接收方在 `FriendApply/index.vue` 点击「同意」，调 `friendStore.handleApplication([senderId], ACCEPTED)` → `POST /api/contact/{userId}/application/1`；后端建立双向好友关系与共享单聊 `sessionId`，并下推 `type=102` 系统通知给申请人。
11. **建立会话**：同意方调用 `chatStore.initSessions()` 并切换到新 `sessionId`；申请方前端在 `handleIncomingSystemNotification` 收到 `type=102` 后自动调用 `upsertSession()` 把新好友会话插到左中列表顶部并刷新 `friendStore.fetchFriends()`。
12. **双方实时聊天**：用户 A 在 `MessageInput.vue` 按 Enter，`chatStore.sendChatMessage` 写入乐观气泡并经 `wsStore.sendJson` 发出 → `RealTimeService` 投递 Kafka `push-topic` 与 `store-topic` → `RealTimeService` 消费者推回 A 和 B 的 Netty Channel → 双方前端解析 JSON、去重/更新状态并响应式重绘气泡；刷新页面则由 `OfflineDataService` `/api/message/history` 从 Redis/MySQL 恢复记录。
13. **退出登录**：点击左下角退出，触发 `ws.disconnect()` 关掉长连接并停掉心跳，调 `userStore.logout(true)` 清理后端 Redis Token 与本地 `sessionStorage`，再调用 `chatStore.reset()` 与 `friendStore.reset()` 清空内存状态，最后 `router.replace('/login')`。

### 12.2 完整业务时序图（前后端职责对照）

```mermaid
sequenceDiagram
    actor A as 用户 A 浏览器
    actor B as 用户 B 浏览器
    participant GW as GateWay 网关 (10011)
    participant US as UserService (8104)
    participant RT as RealTimeService Netty (19101)
    participant K as Kafka 消息队列
    participant OD as OfflineDataService (8101)

    A->>GW: 1. POST /api/user/login/password
    GW->>US: 转发登录校验与路由计算
    US-->>GW: 返回用户资料和双 Token
    GW-->>A: 登录响应含 nettyUri 与 offlineTime
    A->>A: 存 sessionStorage 进 MainLayout

    par 初始化首页数据
        A->>GW: 好友、会话 ID、未读申请与个人资料
        GW->>US: 查询关系与会话元信息
        US-->>GW: 返回关系和会话数据
        GW-->>A: 转发相应响应
        A->>GW: POST /api/message/history (limit=1)
        GW->>OD: 查 Redis/MySQL 最新摘要
        OD-->>GW: 返回最近消息列表
        GW-->>A: 转发历史响应
    and 建立实时通道
        A->>RT: WS Upgrade (Sec-WebSocket-Protocol: pulsetalk, auth.jwt)
        RT-->>A: 101，协商 pulsetalk
        A->>A: onopen 启动 25 秒文本心跳
    end

    A->>GW: 2. GET /api/contact/A/user/search
    GW->>US: 按邮箱或手机号查用户
    US-->>GW: FriendDetailVO
    GW-->>A: 展示搜索结果
    A->>GW: POST /api/contact/A/friend/B
    GW->>US: 保存申请并投递系统通知
    US->>K: system-notification-topic
    K->>RT: 推送 type=101 给在线用户 B
    RT-->>B: 实时收到新申请 -> 刷新角标

    B->>GW: 3. POST /api/contact/B/application/1
    GW->>US: 建立好友与单聊会话
    US->>K: 推送 type=102 新会话通知
    K->>RT: 转发 type=102 给用户 A
    RT-->>A: handleIncomingSystemNotification 自动插入会话

    A->>RT: 4. 发送聊天 JSON (type=0, clientMessageId)
    RT->>K: 同时投递 push-topic 与 store-topic
    par 异步双链路
        K->>RT: push-topic -> 查 ChannelManager 推送 A 和 B
        RT-->>A: 确认回推 (localKey 保留，状态 sending -> sent)
        RT-->>B: 实时收信 -> 渲染新气泡 + 未读数更新
    and
        K->>OD: store-topic -> 写 MySQL (Canal 同步 Redis)
    end

    A->>A: 5. 点击退出登录 -> ws.disconnect()
    A->>GW: GET /api/user/logout
    GW->>US: 清除 Redis Token
    A->>A: 清空 sessionStorage + reset 所有 Store -> /login
```

---

## 第十三章：常见问题与调试

### 13.1 从现象定位到模块

先分清异常出现在导航、HTTP、实时收帧还是渲染。再按下表定位。

| 序号 | 问题现象 | 可能原因 | 排查方法 | 解决方案 |
|---|---|---|---|---|
| 1 | **页面白屏** | `main.ts` 或组件引入路径报错、全局 SCSS 编译失败、运行期 `undefined` 读取异常 | 打开 Chrome F12 `Console` 看红色报错栈；检查 Vite 终端是否报 Sass 错 | 核对 `@/` 别名与相对路径；执行第十一章的应用项目显式类型检查 |
| 2 | **Vue 响应式失效（数据变了界面不动）** | 解构了 `reactive` 对象（丢失 `Proxy`）；直接修改了普通非 `ref` 变量；或忘记 `.value` | 在关键函数 `console.log(isRef(x))` 或用 Vue Devtools 查看组件状态实时值 | 对象整体替换用 `ref`；需要解构 `reactive`/Store State 时使用 `storeToRefs` 或 `toRefs` |
| 3 | **API 404** | 漏写 `/api` 前缀，或网关及 Controller 路径不匹配。服务未启动更常表现为连接或代理错误 | 看浏览器 F12 `Network` 请求的完整 URL；看 Vite 终端是否有 `http proxy error` | 核对 `vite.config.ts` 的 `proxy['/api']` 与 `.env.development` 中 `VITE_API_PROXY_TARGET=http://127.0.0.1:10011` |
| 4 | **CORS 跨域报错** | `.env` 错误设置了 `VITE_API_BASE_URL=http://127.0.0.1:10011` 导致绕过 Vite 代理直连；或预签名上传 MinIO 域名跨源配置缺失 | 看报错响应头是否缺少 `Access-Control-Allow-Origin`；查看 `VITE_API_BASE_URL` | 开发环境保持 `VITE_API_BASE_URL` 为空走同源 Vite `/api` 代理；直连网关时核对网关 CORS。直传失败时单独看 MinIO 的 OPTIONS 与存储端配置 |
| 5 | **Token 无效（`40100`/`40104`）** | Redis 凭证记录丢失、过期、注销或被同账号的新登录替换 | 看 `Network` 返回体的 `code`；在 Application → Session Storage 检查 `pulsetalk_*` | 清空 `sessionStorage` 后重新登录即可签发新双 Token |
| 6 | **登录后又瞬间跳回 `/login`** | 登录接口返回的 `userId` 未存入 `sessionStorage`；或随后 `initSessions` 首个受保护请求返回了 `401` 触发拦截器 `redirectToLogin` | F12 看 `/login` 提交后接下来几个请求谁先返回了 `401`/`40100`；检查 `Application -> Session Storage` 字段是否齐全 | 确认 `GateWay` 和 `UserService` 使用**同一个 Redis DB 2**；检查 `setTokens` 与 `setStoredUser` 是否成功写入 |
| 7 | **WebSocket 连接失败** | `RealTimeService` 未启动；`nettyUri` 端口不是 `19101`；Nacos 注册了错误内网 Docker IP 而非 `127.0.0.1` | 看 `Settings` 页「WebSocket 实时通信状态」显示的 `connectedUrl` 与 `lastError`；PowerShell 查端口 `19101` | 启动 `RealTimeService` 并确认 `.env.local` 中 `LOCAL_SERVICE_IP=127.0.0.1`、`NETTY_PORT=19101` |
| 8 | **WebSocket 鉴权失败（握手未得到 101 或连接关闭）** | 后端未启用 `WebSocketAuthHeader` 解析 `Sec-WebSocket-Protocol`；或携带的 `Access-Token` 已与 Redis 不一致 | F12 `Network -> WS` 查看握手 Request/Response Headers 中是否有 `Sec-WebSocket-Protocol: pulsetalk` | 确认后端已编译含子协议支持的 `RealTimeService` 代码；刷新页面或重新登录后建连 |
| 9 | **消息收不到** | 浏览器 WS 中断、推送消费者未处理或接收者没有活动通道 | 看 `RealTimeService.log` 是否有 `消息发送成功` 或 `channel 不存在`；确认 Kafka `push-topic` 正常运行 | 点击设置页「刷新路由并重连 WebSocket」；排查 `docker ps` 中 Kafka 与 Redis 是否在线 |
| 10 | **消息重复** | `useWebSocket.ts` 未清理监听器导致重复绑定；或 64 位长整型 `messageId` 被原生 `JSON.parse` 截断导致匹配失效 | 检查 `wsStore` 收消息日志，打印 `msg.messageId` 与 `typeof msg.messageId` | 确保全链路解析走 `parseBigIntJson`；`useWebSocket.setup()` 内必须先 `teardownListeners()` |
| 11 | **会话切换后消息错乱或被旧请求覆盖** | 快速连续点击不同会话，先发出的慢响应历史请求后回来覆盖了新会话的列表/Loading 状态 | 在 `Network` 面板开启 Slow 3G 限速后快速在两个会话间来回切换 | 查 `selectSession` 与 `loadMoreHistory` 在响应后使用代次判断 `seq !== activeFetchSeq || activeSessionId.value !== sessionId` |
| 12 | **页面滚动异常（发消息不滚底 / 翻页跳回顶部 / 页面出现双滚动条）** | 修改数据后没等 `{ flush: 'post' }` 就读 `scrollHeight`；父级 Flex 容器缺少 `min-width: 0` 或 `height: 100%` | F12 Elements 审查 `.message-viewport` 与父容器实际计算高度是否超出 `100vh` | 检查发送与历史的滚动路径分别是否触发，比较更新前后的高度，核对外层尺寸和滚动范围 |
| 13 | **Pinia 状态丢失（刷新页面消息/红点归零）** | 这是 SPA 内存特性：**刷新浏览器必定清空全部 JS 运行内存中的 Pinia Store**，并非 Bug | 刷新前后对比 `sessionStorage`（仍在）与 Pinia（重置并由 `MainLayout.onMounted` 重拉） | 需要持久化的数据要么放后端，要么在 `MainLayout.onMounted` 重新拉取；不要指望内存 Store 自动跨刷新保存 |
| 14 | **前端构建失败（`vue-tsc` 或 `vite build` 报错）** | TS 严格模式类型不匹配；Windows 宿主机 `E:\Temp` 目录下 `esbuild` 临时文件访问被拒 | 看报错信息是 `TSxxxx` 还是 `EPERM/Access is denied (esbuild)` | `TSxxxx` 错误先用显式项目检查定位业务文件；`esbuild` 拒绝访问则临时设置 `$env:TEMP` / `$env:TMP` 到项目本地临时目录后再运行 `npm run build` |

### 13.2 本轮发现的问题和源码风险

**已核实的工程问题**。默认 `npm run type-check` 对应根项目，`--listFilesOnly` 输出 0 个输入文件。改用 `-p tsconfig.app.json` 能看到 `src/main.ts`，改用 `-p tsconfig.node.json` 能看到 `vite.config.ts`。两项显式检查均通过。见 [package.json](../package.json) 与 [tsconfig.json](../tsconfig.json)。

| 待回归场景 | 代码证据 | 本地验证与改造方向 |
| --- | --- | --- |
| 联系人快速点击后详情可能与选中项错开 | `selectFriend` 先改 `selectedId`。`fetchFriendDetail` 等待请求后直接写共享详情，缺少请求代次 | 用本地限速使较早选中项的 GET 后返回，比较高亮 ID 与资料卡 ID。可加代次检查或取消前一个请求 |
| 加载老消息或阅读旧消息时卷动可能改变 | `ChatWindow.watch` 对消息数量变化滚到底部。`handleLoadMore` 另一次写 `scrollTop`，只用高度差 | 在距底部较远时追加一条消息，再复验顶部加载。分别处理实时追加和向上分页，并记录原始滚动位置 |
| 自动鉴权失效与手动退出的清理不对称 | `request.ts/redirectToLogin` 清认证存储后跳路由。`MainLayout.onUnmounted` 关实时连接，显式 reset 在手动退出动作中 | 用本地短会话验证自动回登录后重新登录，检查好友、会话和当前 ID 是否为新账号状态。可统一会话清理入口 |
| 重复回推合并后可能重复加未读 | `handleIncomingChatMessage` 先 upsert，后续非当前会话的未读增加没有用插入结果做判断 | 在页面级受控测试重复分发同一普通消息，比较气泡数量与未读徽标。可以考虑由 upsert 返回新增或合并结果 |
| 未回推时普通气泡可能长时间发送中 | `sendChatMessage` 在已连接时把消息留为 `sending`。当前只在收到正常回推或本地发送失败时改变状态 | 在本地受控测试延迟普通消息回推，观察状态与退出恢复。做应答超时练习前先确定服务端的去重语义，避免把超时直接等同于未送达 |

除类型检查入口外，表中条目来自静态路径分析，作为独立回归候选。当前可见界面尚未接入群成员邀请、`104` 通知处理、普通聊天已读回执和服务端聚合会话接口。后端 API 封装与页面是否已经支持功能要分别确认。

---

## 第十四章：源码阅读与实战练习

> 遵循“由浅入深、小步修改、真实验证”原则设计 10 道循序渐进的工程实战题，每完成一题建议执行一次 `npm run type-check`。

### 练习 1：修改登录页面（定制品牌介绍与默认提示）
- **练习目标**：熟悉 SFC 模板、样式变量与静态配置读取。
- **涉及文件**：`src/views/Login/index.vue`、`src/config/demoAccounts.ts`。
- **前置知识**：Vue 模板基础、SCSS、Element Plus 表单提示。
- **具体要求**：在登录页右侧表单底部提示区追加当前连接的环境说明（如读取 `import.meta.env.VITE_WS_FALLBACK_URL` 展示当前实时服务端口），并将 `demo1` 卡片的 `roleHint` 改为更具个人特色的说明文字。
- **验收标准**：访问 `/login` 看到更新后的文案且不破坏双栏响应式布局；点切演示账号功能正常。
- **思考问题**：为什么演示账号没有直接写死在 `Login/index.vue` 模板里，而是单独抽成 `src/config/demoAccounts.ts`？

### 练习 2：修改用户头像展示（在线状态气泡增强）
- **练习目标**：掌握自定义组件 `MediaAvatar.vue` 与 Props 属性透传。
- **涉及文件**：`src/components/MediaAvatar.vue`、`src/layouts/MainLayout.vue`、`src/components/chat/MessageBubble.vue`。
- **前置知识**：`<slot />` 默认插槽、CSS 边框与圆角。
- **具体要求**：为 `MediaAvatar.vue` 增加一个可选 prop `shape?: 'circle' | 'square'`，默认圆角改为微信风微圆角方形（`shape="square"`，圆角 `8px`），并在聊天窗与联系人页面统一应用。
- **验收标准**：通过 `npm run type-check`；气泡头像与会话头像同步变成圆角方形，图片缺失时首字母占位正常居中。
- **思考问题**：给 `MediaAvatar.vue` 加外层 `<div>` 包裹会影响父组件传下来的 `:size` 和 `class` 吗？为什么？

### 练习 3：调整会话列表（增加“仅看未读 / 全部会话”切换过滤）
- **练习目标**：掌握 `computed` 派生过滤状态与本地 UI 状态设计。
- **涉及文件**：`src/components/chat/SessionList.vue`。
- **前置知识**：`ref`、`computed`、Pinia 只读消费。
- **具体要求**：在搜索框下方增加「全部 / 未读」小标签切换，当处于「未读」模式时 `filteredSessions` 仅保留 `unreadCount > 0` 的会话。
- **验收标准**：收到新消息后切换到「未读」Tab 能准确筛出未读会话；点击进入会话未读清零后该条自动从「未读」筛选中移出。
- **思考问题**：这个“当前处于全部还是未读 Tab”的开关应该放进 `chatStore` 还是留在 `SessionList.vue` 局部 `ref`？依据是什么？

### 练习 4：增加消息时间展示（悬停显示精确到秒的发送时间）
- **练习目标**：熟悉工具函数复用与 DOM 事件 / `title` / Tooltip 展示。
- **涉及文件**：`src/utils/format.ts`、`src/components/chat/MessageBubble.vue`。
- **前置知识**：`Date` 格式化、Vue 属性绑定。
- **具体要求**：在 `src/utils/format.ts` 新增导出函数 `formatFullDateTime(ts: number): string`（返回 `YYYY-MM-DD HH:mm:ss`），绑定到 `MessageBubble.vue` 气泡容器的 `:title` 属性或时间副标题上。
- **验收标准**：鼠标悬停在任意一条历史或实时消息气泡上，都能看到精确到秒的发送时间。
- **思考问题**：如果列表里有 200 条消息，每条气泡都用 `<el-tooltip>` vs 用原生 `title` 属性，在 DOM 节点数与渲染性能上有什么区别？

### 练习 5：修改消息气泡样式（增加选中高亮与长消息折叠提示）
- **练习目标**：深入理解 `<style scoped>`、CSS 伪类与样式变量。
- **涉及文件**：`src/assets/styles/variables.scss`、`src/components/chat/MessageBubble.vue`。
- **前置知识**：Flex 布局、`variables.scss` 导入机制。
- **具体要求**：修改自己发出气泡的背景渐变与阴影质感，并为 `.text-bubble` 添加鼠标悬停微浮起效果及右键复制消息纯文本的快捷按钮/交互。
- **验收标准**：双账号聊天界面美观无遮挡，长英文与多行中文换行正常，不破坏时间分割线间距。
- **思考问题**：为什么在 `<style scoped>` 中修改第三方库 `<el-avatar>` 内部样式有时不生效，需要了解什么选择器（如 `:deep()`）？

### 练习 6：增加消息发送中的状态提示与超时自动判失败兜底
- **练习目标**：掌握异步超时控制与 Pinia 状态变更链路。
- **涉及文件**：`src/stores/chat.ts`、`src/components/chat/MessageBubble.vue`。
- **前置知识**：`window.setTimeout`、乐观 UI 生命周期。
- **具体要求**：当前单聊发出后 `optimistic.sendStatus` 停留在 `'sending'`，如果 Netty 连接看似 `OPEN` 但因网络黑洞 10 秒内一直未收到回推确认，自动将其状态转为 `'failed'` 以便用户点击「重发」（注意避开本来就不回推原消息的 `SessionType.ROBOT`）。
- **验收标准**：用前端测试替身延迟普通单聊的回推，10 秒后气泡旁自动出现红色「重发」按钮；正常在线时秒级变为 `'sent'` 且超时器被清理或安全忽略。
- **思考问题**：如果超时定时器触发时消息早已被合并成 `'sent'`，直接无脑改 `'failed'` 会出什么 Bug？该如何判断？

### 练习 7：增强好友搜索体验（联系人侧边搜索支持“找不到本地好友时提示去全站搜用户”）
- **练习目标**：掌握事件联动与弹窗跨组件唤起。
- **涉及文件**：`src/views/Contact/index.vue`、`src/components/contact/AddFriendDialog.vue`。
- **前置知识**：`defineModel`、Props 预设默认值。
- **具体要求**：在 `Contact/index.vue` 筛选好友为空且 `searchKey` 非空时，在空状态下方渲染「在全站搜索 "{{ searchKey }}" 并添加好友」按钮，点击后打开 `AddFriendDialog` 并自动预填刚才输入的关键字发起搜索。
- **验收标准**：输入一个陌生邮箱，本地列表无结果后点按钮，一键弹窗并展示后端全站搜索到的对方用户卡片。
- **思考问题**：给 `AddFriendDialog` 传入 `initialKeyword?: string` prop 时，应该在 `watch(visible, ...)` 里的哪个时机把值同步给内部的 `keyword` ref？

### 练习 8：修改好友资料展示（补充编辑本地备注名或快速复制用户 ID）
- **练习目标**：训练结合“后端能力边界”设计稳健前端交互的能力。
- **涉及文件**：`src/views/Contact/index.vue`。
- **前置知识**：Browser Clipboard API（`navigator.clipboard.writeText`）、`ElMessage`。
- **具体要求**：在 `Contact/index.vue` 好友详情卡片的 `ID: {{ detail.userId }}` 和「邮箱」行旁增加一键复制按钮，点击后调用剪贴板 API 复制 19 位 `userId` 并提示「已复制用户 ID」。
- **验收标准**：粘贴出来的文本为完整的 19 位 `string`，末尾 3 位未变成 `000`。
- **思考问题**：为什么后端没有提供修改好友备注名或修改个人签名的接口时，不应该在前端做一个假的“点击保存提示成功但刷新丢失”的表单？

### 练习 9：增加消息类型和对应渲染
- **练习目标**：熟悉消息内容解析与可扩展渲染架构。
- **涉及文件**：`src/components/chat/MessageBubble.vue`。
- **前置知识**：正则表达式安全渲染、`v-for` 文本切片或安全 DOM（禁止未过滤直接 `v-html` 导致 XSS 漏洞！）。
- **具体要求**。用本地夹具定义一条新增的链接提示消息，为它增加类型、气泡分支和会话预览。真实联调前先约定前后端共同的消息类型。下面用链接文本练习呈现。当文本消息包含以 `http://` 或 `https://` 开头的链接时，将普通文本片段与可点击 `<a target="_blank" rel="noopener noreferrer">` 超链接切片分开渲染（**不借助 `v-html`**），防止恶意 `<script>` 注入。
- **验收标准**：发送 `"请访问 https://vuejs.org 学习"` 与 `"<strong>文字</strong>"`，前者链接可点击打开新标签页，后者原样显示为文字。
- **思考问题**：如果在 IM 聊天气泡里图省事直接把用户输入丢给 `v-html`，会带来什么严重的安全隐患？

### 练习 10：独立实现一个完整 IM 新功能（群聊邀请好友入群）
- **练习目标**：打通“API 复用 → 类型对齐 → Pinia Action → 弹窗组件 → 视图入口”全链路实战，完成从“看懂”到“能独立扩展”的蜕变。
- **涉及文件**：`src/api/group.ts`（**`inviteGroup` API 与 `InviteGroupRequest`/`InviteGroupResponse` 类型已就绪**）、`src/stores/friend.ts`、`src/stores/chat.ts`、`src/components/chat/ChatWindow.vue`、`src/components/chat/InviteGroupDialog.vue`（新建）。
- **前置知识**：前 13 章全部内容（Element Plus Dialog/Checkbox、Pinia Action、TypeScript 接口契约）。
- **具体要求**：
  1. 在 `src/stores/friend.ts` 新增 Action `inviteToGroup(sessionId: string, inviteeIds: string[])` 调用 `inviteGroup`；
  2. 在 `src/components/chat/` 新建 `InviteGroupDialog.vue`，过滤掉**已经在当前群内（`session.memberIds`）**的好友，仅允许勾选未入群的正常好友；
  3. 在 `ChatWindow.vue` 群聊会话顶栏右侧增加「邀请成员」按钮挂载该弹窗；
  4. 邀请成功后提示成功人数与失败 ID，刷新该群的 `getSessionReceivers` / `getSessionNicknames` 更新群成员缓存。
- **验收标准**：使用 `demo1` 建群拉 `demo2` 后，再点击「邀请成员」成功把 `demo3` 邀入同一群聊；`demo3` 端通过 `type=103` 系统通知收到新群聊入口且三人可实时群聊；应用与 Vite 配置的显式类型检查通过。
- **思考问题**：如果当前 `session.memberIds` 因为是刚从历史/通知插入还没拉取最新值，打开弹窗前应该先调用哪个 API 刷新群成员列表才不会把已在群里的好友重复列出来？
