# 脉语 PulseTalk

[个人 AI 模型设置与密钥管理](docs/model-settings.md)

基于 **Spring Cloud、Netty WebSocket 和 Vue 3** 的即时通信系统。支持好友与群组聊天、图片、红包、全文搜索，以及能连续看图的通义千问助手。

[快速启动](#快速启动windows-本地开发) · [Kafka 异步投递](#kafka-异步投递流程图) · [消息冷热存储](#消息冷热存储流程图) · [设计方案](docs/PulseTalk-core-plan.md) · [升级、协议与实测结果](docs/messaging-verification.md) · [复跑压测](docs/messaging-load.md)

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
- **消息可靠性**　以发送者、会话和客户端请求编号联合去重，校验重试内容。消息、搜索索引和事件一起提交。

---



</div>

## Kafka 异步投递流程图

### 聊天消息 · 提交后再推送

V2 客户端用 `clientMessageId` 标识一次发送。[实时服务](PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketHandel.java)以 `sessionId` 为分区键向 `store-topic` 投递存储命令。事务提交后，`push-topic` 才会收到新消息事件。

**发送方何时看到“已发送”？** [推送服务](PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/CommittedPush.java)向在线发送方返回 `msg.ack`（`PERSISTED`），并向在线成员（含发送方）推送 `msg.created`。回执确认消息已入库，接收方此时可能仍然离线。

```mermaid
flowchart LR
    accTitle: V2 聊天消息的 Kafka 异步投递流程
    accDescr: 实时服务将存储命令写入 store-topic，离线服务提交 MySQL 事务后经 push-topic 发布会话事件，实时服务向发送方确认并推送给在线成员。
    subgraph Write["①　写入聊天消息"]
        direction TB
        Client("发送方<br/>WebSocket") --> Edge["RealTimeService<br/>校验发送请求"]
        Edge --> Queue(["Kafka<br/>store-topic"])
        Queue --> Store["OfflineDataService<br/>查重、验指纹"]
        Store -->|新消息| DB[("MySQL 事务<br/>写消息与索引<br/>写会话事件")]
        Store -.->|重试耗尽| DLT(["store-topic.DLT"])
    end
    subgraph Dispatch["②　发布会话事件"]
        direction TB
        Poll["CommittedEvents<br/>扫描待发事件"] --> Push(["Kafka<br/>push-topic"])
        Poll -.->|发布失败| Retry["退避重试"]
        Retry -.-> Poll
        Push --> Live["RealTimeService<br/>查消息和成员"]
        Live --> Ack("发送方<br/>msg.ack")
        Live --> Peers("在线成员<br/>msg.created")
    end
    Write -->|提交后| Dispatch

    classDef topic fill:#eaf2ff,stroke:#4977c0,color:#143d78
    classDef done fill:#e6f6ef,stroke:#298466,color:#125644
    classDef recovery fill:#fff5e3,stroke:#c38229,color:#774304
    classDef svc fill:#f3f6fa,stroke:#8295ab,color:#24394e
    class Queue,Push topic
    class DB,Ack,Peers,Client done
    class Retry,DLT recovery
    class Edge,Store,Poll,Live svc
    style Write fill:transparent,stroke:#91a2b7
    style Dispatch fill:transparent,stroke:#91a2b7
```

<details>
<summary>重复发送、存储失败和断线分别怎么处理？</summary>

| 情况 | 处理方式 |
| --- | --- |
| 同一请求再次到达 | [存储服务](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/MessageJournal.java)按发送者、会话和请求编号查重。指纹一致时经 `push-topic` 返回原消息 ID 和序号，冲突时返回 `msg.rejected`。 |
| 存储消费异常 | [失败处理器](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/consumer/StoreRecovery.java)对可重试异常每隔 1 秒重试，最多 4 次，耗尽后转入 `store-topic.DLT`。 |
| 入库后发布失败 | [事件发布器](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/consumer/CommittedEvents.java)保留 `message_event` 中的待发布记录，退避重试。Kafka 确认后才批量标记已发布。 |
| 回执丢失或连接中断 | 客户端调用[同步接口](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/controller/SyncController.java)，按原请求编号查回执，按会话序号补拉事件。事件不连续时用近期快照恢复。 |

</details>

### 红包领取 · 分配后异步入账

[领取接口](PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java)用 Redis Lua 分配份额，发起 Kafka 异步投递后即可返回领取结果。

- **领取事件** `topic-redpacket-receive` 由[领取消费者](PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/consumer/RedPacketConsumer.java)处理，在同一事务内写入领取记录、更新余额并写入流水。
- **领完事件** `topic-redpacket-completed` 仅在最后一份被领取时发出。消费者用 CAS 将红包从“未领完”改为“已领完”，避免覆盖已过期状态。

```mermaid
flowchart TB
    accTitle: 红包领取与 Kafka 异步入账
    accDescr: Redis 分配份额后发起异步投递，接口无需等待入账。领取事件触发余额和流水更新，最后一份还会触发领完事件。
    Lua["Redis Lua<br/>鉴权与判重<br/>分配领取金额"] -->|领取成功| Send["RedPacketService<br/>异步投递事件"]
    Send --> Reply("返回领取金额<br/>无需等待入账")
    Send --> Receive(["Kafka<br/>领取事件"])
    Send -->|仅最后一份| Complete(["Kafka<br/>领完事件"])
    Receive --> Consumer["RedPacketConsumer<br/>检查领取记录"]
    Consumer -->|无记录| Tx[("MySQL 事务<br/>写入领取记录<br/>更新余额<br/>写入流水")]
    Consumer -->|已有记录| Skip("跳过重复入账")
    Complete --> Final["CAS 更新<br/>标记为已领完"]

    classDef topic fill:#eaf2ff,stroke:#4977c0,color:#143d78
    classDef done fill:#e6f6ef,stroke:#298466,color:#125644
    classDef svc fill:#f3f6fa,stroke:#8295ab,color:#24394e
    class Receive,Complete topic
    class Tx,Reply,Final done
    class Lua,Send,Consumer,Skip svc
```

**如何避免重复入账？** Redis 拦截重复领取，消费者入账前查重，[数据库联合唯一索引](PulseTalk/docker/mysql/init/01-schema.sql)保证同一红包、同一领取人只写入一条领取记录。若 Redis 已登记领取而事件未送达 Kafka，仍需通过对账发现并补偿遗漏的入账。

## 消息冷热存储流程图

MySQL 保存完整的聊天记录。[Canal 客户端](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/client/CanalClient.java#L247-L343)订阅消息表的 binlog，按会话将新消息写入 Redis ZSet，用创建时间戳作为 `score`。每次写入只保留最近 **7 天**的消息，并将会话键的有效期重置为 **8 天**，让不活跃的会话缓存自动过期。

```mermaid
flowchart LR
    accTitle: 消息冷热存储与历史消息分页
    accDescr: Canal 订阅 MySQL 的消息表变更，维护近七天的会话缓存。翻页时按时间和消息 ID 从 Redis 与 MySQL 选取消息，去重排序后返回，并保存页尾游标。
    subgraph Write["①　同步热消息"]
        direction TB
        Db[("MySQL<br/>全量消息")] -->|binlog| Canal["Canal<br/>解析消息变更"]
        Canal -->|新增| Score["创建时间<br/>作为 score"]
        Score --> Add[("Redis ZSet<br/>按会话写入")]
        Add --> Trim["裁剪旧消息<br/>保留近 7 天"]
        Trim --> Hot("会话键 TTL<br/>重置为 8 天")
        Canal -->|更新或删除| Drop["删除会话缓存"]
    end
    subgraph Read["②　查询历史消息"]
        direction TB
        Ask("校验会话成员<br/>读取分页游标") -->|近 7 天| Fetch["Redis ZSet<br/>取齐同分消息"]
        Ask -->|更早| Sql[("MySQL<br/>按游标查询")]
        Fetch -->|缓存结果| Merge["按 ID 去重<br/>时间、ID 降序"]
        Fetch -.->|按需补查| Sql
        Sql --> Merge
        Merge --> Page["截取一页<br/>核对消息状态"]
        Page --> Next("保存页尾游标<br/>时间 + ID")
    end
    Write ~~~ Read

    classDef cache fill:#eaf2ff,stroke:#4977c0,color:#143d78
    classDef data fill:#e6f6ef,stroke:#298466,color:#125644
    classDef check fill:#fff5e3,stroke:#c38229,color:#774304
    classDef svc fill:#f3f6fa,stroke:#8295ab,color:#24394e
    class Add,Fetch cache
    class Db,Hot,Sql,Next data
    class Drop,Trim check
    class Score,Canal,Ask,Merge,Page svc
    style Write fill:transparent,stroke:#91a2b7
    style Read fill:transparent,stroke:#91a2b7
```

**翻页时如何合并冷热数据？**

- **选择数据源**　[历史消息查询](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java#L210-L237)先看游标时间。距今已满 7 天就直接查 MySQL，近 7 天内先查 Redis。
- **补齐候选消息**　缓存不足一页、未传 `beforeMessageId` 或游标位于最近 60 秒内，满足任一条件就用同一游标补查 MySQL，减少 Canal 同步延迟造成的漏读。
- **合并并返回**　按消息 ID 去重，再按创建时间、消息 ID 依次降序取一页。返回前[按 ID 核对可见性、撤回和引用状态](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/MessageAccess.java#L65-L83)。

### 同一秒的消息怎样跨页？

假设 `12:00:00` 有三条消息，ID 为 `104`、`103`、`102`，上一秒还有 `101`。每页取两条。若第二页只查早于 `12:00:00` 的消息，就会跳过 `102`。

| 请求 | 游标 `(beforeTime, beforeMessageId)` | 返回的消息 ID |
| --- | --- | --- |
| 第一页 | `12:00:01`，未传 ID | `104`、`103` |
| 第二页 | `(12:00:00, 103)` | **`102`**、`101` |

`beforeTime` 在请求中使用毫秒时间戳，表中简写为时分秒。

Redis 中同分消息按成员字符串的字典序排列，顺序可能与消息 ID 不同。[分页逻辑](PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java#L239-L289)会先取齐页尾同分的消息，再按 ID 排序截取。[客户端](PulseTalk-Web/src/stores/chat.ts#L335-L343)保存页尾消息的时间和 ID，下一页先取**同一时间且 ID 更小**的消息，再取更早的消息。

## License

MIT
