# 脉语 PulseTalk

基于 **Spring Cloud 微服务 + Netty WebSocket + Vue 3** 的分布式即时通信（IM）系统，支持单聊/群聊、红包、AI 智能助手、图片消息、离线消息同步等完整即时通讯能力。

## 界面预览

以下截图来自本地演示环境，点击图片可查看原图。

| 桌面端 · 登录与演示账号 | 桌面端 · AI 助手对话 |
| :---: | :---: |
| [![登录页与演示账号选择](docs/screenshots/login.png)](docs/screenshots/login.png) | [![会话列表与脉语 AI 助手对话](docs/screenshots/assistant.png)](docs/screenshots/assistant.png) |

| 移动端 · 会话列表 | 移动端 · 好友聊天 | 移动端 · 群红包 |
| :---: | :---: | :---: |
| [![搜索和切换会话](docs/screenshots/sessions.png)](docs/screenshots/sessions.png) | [![好友聊天与表情面板](docs/screenshots/emoji.png)](docs/screenshots/emoji.png) | [![设置群红包类型、金额和个数](docs/screenshots/packet.png)](docs/screenshots/packet.png) |

## 功能特性

- **账号与鉴权**：邮箱注册/登录、JWT 双 Token（Access + Refresh）自动续期、网关统一鉴权
- **好友体系**：好友申请/通过/拒绝、好友列表、单聊会话自动建立
- **实时消息**：Netty WebSocket 长连接、心跳保活、断线重连、失败重发、消息去重
- **离线消息**：Kafka 异步落库（MySQL），Canal 订阅 binlog 同步 Redis 热数据，冷热数据合并分页（游标支持同秒多消息）
- **红包**：普通/拼手气红包、Redis Lua 原子领取防超发、24 小时过期自动退款、领取幂等
- **AI 助手**：LangChain4j + 通义千问（Qwen）流式对话、RAG 知识库（pgvector）、工具调用（邮件等）
- **媒体消息**：MinIO 私有桶 + 预签名 URL、成员权限校验、签名过期自动刷新
- **群聊**：创建群、邀请成员、群红包（人数上限校验）

## 系统架构

```
PulseTalk-Web (Vue 3 + TypeScript + Vite)
   │  HTTP / WebSocket
   ▼
GateWay (Spring Cloud Gateway, 10011)        Netty WebSocket (RealTimeService, 19101)
   │
   ├── UserService        8104   用户/好友/会话/媒体签名
   ├── RealTimeService    8102   WS 连接管理、消息推送、雪花 ID
   ├── OfflineDataService 8101   消息落库、历史/离线消息、Canal 同步
   ├── RedPacketService   8103   红包收发/过期退款（Redis Lua）
   └── AiService          8105   AI 对话、RAG、工具调用

中间件：MySQL 8 · Redis 7 · Nacos · Kafka(KRaft) · Canal · MinIO · pgvector
```

## 目录结构

```
PulseTalk/           后端 Maven 多模块工程（Java 17 + Spring Boot 3.5）
  ├── Common/             公共常量、DTO、工具（JWT、雪花 ID、加解密）
  ├── GateWay/            统一鉴权与路由
  ├── UserService/        用户、好友、会话、MinIO 媒体签名
  ├── RealTimeService/    Netty WebSocket、消息推送
  ├── OfflineDataService/ 消息存储、历史分页、Canal binlog 同步
  ├── RedPacketService/   红包全生命周期
  ├── AiService/          AI 对话与 RAG
  ├── docker/             MySQL 初始化脚本等
  ├── docker-compose-local.yml   本地中间件栈
  └── start-backend.ps1 / start-infrastructure.ps1 / stop-backend.ps1
PulseTalk-Web/       前端工程（Vue 3 + Pinia + Element Plus + SCSS）
```

## 快速启动（Windows 本地开发）

前置依赖：JDK 17、Maven 3.9、Node.js 20+、Docker Desktop。

```powershell
# 1. 配置环境变量（含 MySQL/Redis/PG 密码、QWEN_API_KEY 等）
cd PulseTalk
cp .env.local.example .env.local   # 然后编辑填入真实配置

# 2. 启动中间件（MySQL 3307 / Redis 16379 / Nacos 8848 / Kafka 19092 / MinIO 19000 / Canal 11112 / pgvector 54328）
.\start-infrastructure.ps1

# 3. 编译并启动 6 个微服务（网关 http://127.0.0.1:10011）
.\start-backend.ps1

# 4. 启动前端（http://127.0.0.1:5173）
cd ..\PulseTalk-Web
npm install
npm run dev
```

演示账号（本地初始化数据）：`demo1@pulsetalk.local` / `Demo123456`（另有 demo2、demo3 可用于双窗口对聊与红包测试）。

停止后端：`PulseTalk\stop-backend.ps1`。

## 测试

```powershell
# 后端：全部单元测试 + Spring 上下文集成测试（需先启动中间件并加载 .env.local）
cd PulseTalk
mvn -B -fae clean package "-Dspring.profiles.active=local"

# 前端：类型检查与生产构建
cd PulseTalk-Web
npm run type-check
npm run build
```

覆盖范围：红包分配算法（32 例）、网关鉴权白名单、雪花 ID 配置与唯一性、WebSocket 连接管理、离线消息冷热数据排序、Canal 异常重试，以及注册/登录/好友/红包/历史消息全链路 E2E。

## 技术要点

- **资金安全**：红包领取使用 Redis Lua 脚本原子完成「权限校验 + 幂等 + 取钱 + 记录」，过期结算与销毁原子化，数据库唯一约束兜底防重复入账
- **消息可靠性**：发送方雪花 ID 去重、失败重发不重复入库；历史分页使用 `(时间, 消息ID)` 双游标，同秒消息不漏页；冷热数据按真实时间戳排序合并
- **实时通道**：断线自动清理连接映射，条件删除防止旧连接误删新连接，异常 token 握手即拒绝
- **安全**：网关白名单精确匹配防前缀绕过、MinIO 预签名 URL 短时有效且校验会话成员、JWT 密钥与本地凭据不入库（`.env.local` 已 gitignore）

---


## ⚙️ Netty 核心处理流程图

<!-- 表格 + 箭头绘制请求处理链路与事件流转，bgcolor 保证 GitHub 可见，无外部依赖 -->
<div align="center">
<table border="0" cellspacing="0" cellpadding="6" width="100%">
  <tr><td align="center" bgcolor="#e8f0fe"><b>客户端（PulseTalk-Web）</b><br/>WebSocket 握手 <code>ws://host:19101/ws/netty</code> · 子协议 <code>pulsetalk</code> + <code>auth.&lt;token&gt;</code></td></tr>
  <tr><td align="center"><font size="5">▼</font> TCP 连接建立</td></tr>
  <tr><td align="center" bgcolor="#d2e3fc"><b>BossGroup（Acceptor 线程）</b><br/>接收连接 <code>bind(19101)</code> → 分配 Channel → 注册到 WorkerGroup</td></tr>
  <tr><td align="center"><font size="5">▼</font> Channel 注册</td></tr>
  <tr><td align="center" bgcolor="#d2e3fc"><b>WorkerGroup（NioEventLoopGroup）</b><br/>I/O 读写事件轮询 · 每个 Channel 绑定唯一 EventLoop（无锁串行化）</td></tr>
  <tr><td align="center"><font size="5">▼</font> 数据入站（Inbound）</td></tr>
  <tr><td align="center">
    <b>ChannelPipeline（Handler 责任链，数据依次流经）</b>
    <table border="0" cellspacing="0" cellpadding="6" width="100%">
      <tr align="center" bgcolor="#fce8b2">
        <td>① IdleStateHandler<br/><font size="2">读空闲 60s 心跳检测</font></td><td>▶</td>
        <td>② HttpServerCodec<br/><font size="2">HTTP 请求解码</font></td><td>▶</td>
        <td>③ ChunkedWriteHandler<br/><font size="2">分块写出</font></td><td>▶</td>
        <td>④ HttpObjectAggregator<br/><font size="2">聚合完整请求</font></td>
      </tr>
      <tr align="center" bgcolor="#f9cb9c">
        <td>⑤ WebSocketAuthHeader<br/><font size="2">Token 鉴权<br/>注册 userId↔Channel</font></td><td>▶</td>
        <td>⑥ WebSocketServer<br/>ProtocolHandler<br/><font size="2">握手升级为 WS</font></td><td>▶</td>
        <td colspan="2">⑦ WebSocketHandel（业务 Handler）<br/><font size="2">ping→pong · 文本消息处理 · 异常捕获</font></td>
      </tr>
    </table>
  </td></tr>
  <tr><td align="center"><font size="5">▼</font> 文本消息（业务处理）</td></tr>
  <tr><td align="center" bgcolor="#d9ead3">
    <b>消息业务链路</b><br/>
    解析 TextWebSocketFrame → <b>SnowflakeDynamicUtil</b> 生成 messageId（workerId=1）→ 序列化投递 <b>Kafka store-topic</b><br/>
    ⇓ OfflineDataService 消费落库 MySQL（去重）⇓ push-topic ⇐ RealTimeService 消费<br/>
    <b>ChannelManager</b> 按 userId 找到接收方 Channel → <code>writeAndFlush</code> 实时推送（离线则记离线时间）
  </td></tr>
  <tr><td align="center"><font size="5">▲</font> 响应返回（Outbound，Pipeline 反向写回）</td></tr>
  <tr><td align="center" bgcolor="#e8f0fe"><b>客户端</b> 接收推送 / pong 心跳应答 / 失败重发（clientMessageId 幂等）</td></tr>
</table>

<p><b>事件流转（连接生命周期）</b></p>
<table border="0" cellspacing="0" cellpadding="6" width="100%">
  <tr align="center" bgcolor="#ead1dc">
    <td>channelActive<br/><font size="2">连接建立</font></td><td>▶</td>
    <td>channelRead<br/><font size="2">消息读取与分发</font></td><td>▶</td>
    <td>userEventTriggered<br/><font size="2">心跳超时 → 关闭空闲连接</font></td><td>▶</td>
    <td>channelInactive / handlerRemoved<br/><font size="2">条件删除映射，防止误删重连新 Channel</font></td><td>▶</td>
    <td>exceptionCaught<br/><font size="2">异常统一清理并关闭</font></td>
  </tr>
</table>
</div>

## License

MIT
