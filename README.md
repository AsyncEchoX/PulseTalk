# 脉语 PulseTalk

[个人 AI 模型设置与密钥管理](docs/model-settings.md)

基于 **Spring Cloud、Netty WebSocket 和 Vue 3** 的即时通信系统。支持好友与群组聊天、图片、红包、全文搜索，以及能连续看图的通义千问助手。

[快速启动](#快速启动windows-本地开发) · [设计方案](docs/PulseTalk-core-plan.md) · [升级、协议与实测结果](docs/messaging-verification.md) · [复跑压测](docs/messaging-load.md)

## 界面预览

在聊天记录中按日期和图片附言找回一张图，点结果回到原文，再长按图片选择「针对这张图提问」。下一条消息会带上同一张原图，无需重新上传。下图来自本地演示环境，点击可查看原图。

| 筛选聊天记录 | 长按打开图片菜单 | 连续追问同一张图 |
| :---: | :---: | :---: |
| [![按日期、图片类型和关键词筛选聊天记录](docs/screenshots/message-search.png)](docs/screenshots/message-search.png) | [![针对图片提问、复制附言、转发与收藏](docs/screenshots/image-actions.png)](docs/screenshots/image-actions.png) | [![先识别背景颜色，接着追问图形和颜色](docs/screenshots/vision-followup.png)](docs/screenshots/vision-followup.png) |

<details>
<summary>桌面端 · AI 回答中的 Markdown 表格与代码复制</summary>

[![AI 助手生成配色表格和可一键复制的 CSS 代码块](docs/screenshots/assistant-markdown.png)](docs/screenshots/assistant-markdown.png)

</details>

<details>
<summary>更多界面 · 登录、会话列表、好友聊天和群红包</summary>

| 桌面端 · 登录与演示账号 | 桌面端 · AI 助手对话 |
| :---: | :---: |
| [![登录页与演示账号选择](docs/screenshots/login.png)](docs/screenshots/login.png) | [![会话列表与脉语 AI 助手对话](docs/screenshots/assistant.png)](docs/screenshots/assistant.png) |

| 移动端 · 会话列表 | 移动端 · 好友聊天 | 移动端 · 群红包 |
| :---: | :---: | :---: |
| [![搜索和切换会话](docs/screenshots/sessions.png)](docs/screenshots/sessions.png) | [![好友聊天与表情面板](docs/screenshots/emoji.png)](docs/screenshots/emoji.png) | [![设置群红包类型、金额和个数](docs/screenshots/packet.png)](docs/screenshots/packet.png) |

</details>

## 功能特性

- **账号与鉴权**：邮箱注册/登录、JWT 双 Token（Access + Refresh）自动续期、网关统一鉴权
- **好友体系**：好友申请/通过/拒绝、好友列表、单聊会话自动建立
- **可靠发送**　消息入库后才显示已发送。断线后先查回执、按会话序号补拉。重试复用同一请求编号。
- **聊天记录**　从会话列表搜索全部聊天，或在聊天窗口搜索当前会话。支持关键词、日期、消息类型组合筛选，点结果定位原文并向前后翻页。
- **消息操作**　桌面端右键或点击气泡旁的更多按钮，移动端长按。可引用、复制、转发和收藏。单聊和群聊支持两分钟内撤回自己发送的文本、图片和表情。会话列表中的星标打开个人收藏。
- **离线消息**：Kafka 异步落库（MySQL），Canal 订阅 binlog 同步 Redis 热数据，冷热数据合并分页（游标支持同秒多消息）
- **红包**：普通/拼手气红包、Redis Lua 原子领取防超发、24 小时过期自动退款、领取幂等
- **AI 助手**　默认使用 `qwen4-max`，支持流式输出、停止、重试、Markdown 表格和代码复制，保留 RAG 知识库与工具调用。
- **连续看图**　在助手中选择、拖入或粘贴一张图片。选图条保留时，下一次提问会再读同一张原图。点击叉号可取消，也可从历史图片的菜单中选择「针对这张图提问」。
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
   ├── RealTimeService    8102   WS 连接管理、消息确认与推送、AI 生成任务
   ├── OfflineDataService 8101   消息事务、事件补拉、历史搜索、消息操作、Canal 同步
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

需要 JDK 17、Maven 3.9、Node.js 22+ 和 Docker Desktop。以下命令从仓库根目录开始。

**已有数据的环境**请先备份 MySQL，保留现有 `.env.local` 与数据卷。新版基础设施脚本会自动应用可重复执行的 [02-messaging.sql](PulseTalk/docker/mysql/init/02-messaging.sql)。自管 MySQL 8 需在更新服务前手动执行此文件。离线消息服务会分批为旧记录建立索引。

```powershell
# 1. 配置环境变量（含 MySQL/Redis/PG 密码、DASHSCOPE_API_KEY 等）
Set-Location PulseTalk
if (-not (Test-Path .env.local)) { Copy-Item .env.local.example .env.local }
# 首次启动前编辑 .env.local。如需服务器默认模型，可设置 DASHSCOPE_API_KEY，非空的 QWEN_API_KEY 优先。

# 2. 启动中间件（MySQL 3307 / Redis 16379 / Nacos 8848 / Kafka 19092 / MinIO 19000 / Canal 11112 / pgvector 54328）
.\start-infrastructure.ps1

# 3. 编译并启动 6 个微服务（网关 http://127.0.0.1:10011）
.\start-backend.ps1

# 4. 启动前端（http://127.0.0.1:5173）
Set-Location ..\PulseTalk-Web
npm ci
npm run dev
```

演示账号（本地初始化数据）：`demo1@pulsetalk.local` / `Demo123456`（另有 demo2、demo3 可用于双窗口对聊与红包测试）。

停止后端：`PulseTalk\stop-backend.ps1`。

## 测试

```powershell
# 后端单元测试和打包。完整的 Spring 上下文测试应使用独立的测试环境
Set-Location PulseTalk
mvn -B -pl AiService,RealTimeService,OfflineDataService,UserService,GateWay,RedPacketService -am package "-Dtest=!*ApplicationTests" "-Dsurefire.failIfNoSpecifiedTests=false"

# 前端状态测试、类型检查与生产构建
Set-Location ..\PulseTalk-Web
npm test
npm run type-check
npm run build

# 仅在本地演示环境执行，需要已启动的服务、MinIO 和 demo1、demo2 账号
npm run test:messaging
```

双账号联调会登录演示账号并发送测试文本和图片，完成后撤回测试消息。真实模型测试需要单独选择执行，可能产生费用。详见[验收说明](docs/messaging-verification.md)。

## 技术要点

- **资金安全**：红包领取使用 Redis Lua 脚本原子完成「权限校验 + 幂等 + 取钱 + 记录」，过期结算与销毁原子化，数据库唯一约束兜底防重复入账
- **消息可靠性**　以发送者、会话和客户端请求编号联合去重，校验重试内容。消息、搜索索引和事件一起提交。历史使用时间和消息 ID 双游标，重连按会话事件序号补拉。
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
    V2 客户端协商协议 → 校验通道身份和会话 → 分配候选消息 ID → <b>Kafka store-topic</b><br/>
    ⇓ OfflineDataService 去重并提交消息、索引和事件 → 发布事件到 <b>push-topic</b><br/>
    ⇓ RealTimeService 按有效成员推送，向发送方确认正式消息 ID。掉线后按序号补拉。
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
