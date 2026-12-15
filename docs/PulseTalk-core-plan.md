# PulseTalk 四项核心能力实施方案

本文记录 2026-12-15 基于 `main@07eb518` 制定的设计和验收目标。代码链接指向设计时的基线，建议值和发布策略保留供对照。已交付的功能、升级步骤、实测结果和限制见[实施与验收记录](messaging-verification.md)。

**首个交付目标**　用两台设备验证断网重发。甲发送图片后在收到确认前断网，乙能看见图片。甲重连并点击重试后，双方和数据库都只有一条消息。后续搜索、引用、撤回和 AI 追问都通过这条消息的正式 ID 工作。

| 使用场景 | 用户可见的结果 | 项目中能复用的能力 |
| --- | --- | --- |
| 发送时突然断网 | 能分辨「正在确认」「已发送」「发送失败」，重试不会多发 | WebSocket、`clientMessageId`、Kafka、MySQL、重连回调 |
| 找上周发过的图片 | 关键词、日期和类型可组合，点结果回到原文 | MySQL 8、会话成员校验、历史双游标、图片附言 |
| 对某条消息操作 | 桌面右键或手机长按，可引用、撤回、复制、转发、收藏 | `message.reply_id`、MinIO 私有对象、Element Plus |
| 与 AI 连续看图 | 边生成边阅读，能对同一张图连续追问，可停止 | `qwen4-max`、`VisionChat.stream`、Redis 对话记忆 |

## 1. 消息可靠性

### 1.1 先统一“已发送”的含义

[前端发送和重试](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk-Web/src/stores/chat.ts#L620)已复用请求编号，但 AI 会话当前在浏览器写入 WebSocket 后就标记成功。[服务端发送入口](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/WebSocketHandel.java#L164)每次生成新消息 ID，并分别投递存储和推送。现有[消息表](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/docker/mysql/init/01-schema.sql#L75)只按服务端 ID 唯一，无法识别两次来自客户端的同一请求。

| 界面状态 | 触发条件 | 用户操作 |
| --- | --- | --- |
| 发送中 | 已生成本地气泡，等待持久化确认 | 防止重复点击 |
| 正在确认 | 已写入连接后断网，或 5 秒内没收到确认 | 重连后先查原请求，可手动重试 |
| 已发送 | 收到落库确认，或查到自己的对应记录 | 可引用、收藏等。此状态不承诺对方已读 |
| 发送失败 | 明确被拒绝、发送前连接不可用，或多次查证仍无结果 | 保留原内容。可恢复错误允许重试，权限错误说明原因 |

对超时任务显示“暂未确认，可重试”，允许迟到的成功确认覆盖本地失败。AI 的“问题已发送”和“助手正在回答”分别展示。结果未知时不自动重传整张图片，不用新的请求编号反复发送。

### 1.2 将推送改为在提交后触发

```mermaid
sequenceDiagram
    participant U as Vue 客户端
    participant R as RealTimeService
    participant K as Kafka
    participant O as OfflineDataService
    participant D as MySQL
    U->>R: 原消息字段 + clientMessageId
    R->>R: 从连接取身份并校验会话
    R->>K: store-topic，按 sessionId 分区
    K->>O: 消费写入请求
    O->>D: 同一事务写消息、会话序号、待推送事件
    D-->>O: 提交成功
    O->>K: 发布已提交事件到 push-topic
    K->>R: 按事件类型分发
    R-->>U: 给发送者 msg.ack
    R-->>U: 给有权限的在线成员 msg.created
    opt 发送者没收到确认
        U->>O: 通过网关批量查原请求回执
        O-->>U: 返回原始 messageId 和状态
    end
```

1. **发送端**在首次点击时由 [createClientMessageId](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk-Web/src/utils/format.ts#L80) 生成稳定的 `clientMessageId`，建议改成带前缀的随机 UUID。同一操作从上传完成到重试都复用它。图片请求仅带对象引用和附言。上传失败时保留预览，上传成功而消息失败时复用引用。
2. **RealTimeService**沿用通道身份、会话成员、好友和拉黑校验。把同步 JDBC 调用移到有界业务线程池，同一连接按入站顺序处理。`store-topic` 使用 `sessionId` 作为 key。新协议请求由该入口只写存储主题。参数或权限错误以 `msg.rejected` 返回，投递结果不明时进入查证流程。
3. **OfflineDataService**在 [ConsumerOfflineService](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/consumer/ConsumerOfflineService.java#L17) 调用独立事务方法。先校验有效身份和会话权限，锁定对应会话的序号行，查询幂等键。首次写入才分配下一个序号，写入消息和事件。服务端生成的候选 `messageId` 只有在提交后才能成为正式 ID。关闭新链路消费者的自动提交，数据库提交后再确认消费位置。数据库异常回滚并有限重试，耗尽后进入可追踪的失败队列。
4. **重复请求**使用 `(sender_id, session_id, client_message_id)` 唯一约束兜底。相同键和相同内容返回原 ID，仅给发起者补确认。重复确认通过定向控制帧送达，不再增加会话序号。相同键但正文、类型、接收者、引用或图片变更，返回 `IDEMPOTENCY_CONFLICT`。与幂等无关的主键冲突必须单独处理。不能沿用捕获所有 `DuplicateKeyException` 后直接视作成功的做法。
5. **提交后推送**由 OfflineDataService 扫描待发布事件，按会话序号发布。收到 Kafka 成功回调后再标记已发布，失败退避重试。发送成功后服务崩溃可能令同一事件重投，消费端按 `(sessionId, seq)` 合并，AI 任务另按问题 ID 去重。通知事件只带必要标识，组装消息时复查当前状态，撤回后不能重放旧正文。

这里采用“允许重复投递，同一请求只产生一条业务消息”的策略。Kafka 的事务范围和外部数据库协作边界可见 [Apache Kafka 3.7 消息投递语义](https://kafka.apache.org/37/design/design/#semantics)。

### 1.3 最小数据改动

| 对象 | 建议字段和约束 | 约定 |
| --- | --- | --- |
| `message` | 新增 `client_message_id VARCHAR(96)`、`request_hash BINARY(32)`、`recalled_at DATETIME(3)`，三列均可空。建立唯一索引 `(sender_id, session_id, client_message_id)` | 历史记录保持空值。请求编号按大小写敏感的 ASCII 保存。哈希仅覆盖规范化后的不可变请求字段，排除时间戳和服务端生成的 ID |
| `session` | 新增 `last_event_seq BIGINT DEFAULT 0` | 在事务中锁定会话行递增，提交失败一起回滚。创建和撤回各占一个序号 |
| `message_event` | 主键 `(session_id, seq)`，含 `message_id, kind, created_at, published_at, attempts, next_retry_at`，索引覆盖待发布扫描 | 兼作事务事件表与增量同步日志。只清理已发布且超过保留期的记录，建议保留 30 天 |
| `message_search`、`message_favorite`、`ai_run` | 分阶段增加，见后文 | 第一阶段无需预先建立全部表 |

对已有库提供独立增量 SQL，建库脚本同时支持新环境。同步更新 Common 与 OfflineDataService 中各自的 Message 实体、请求响应 DTO、前端类型和 Canal 映射。浏览器中的雪花 ID 和序号一律用字符串传输，比较时按整数语义处理。

### 1.4 协议与重连补偿

沿用原消息体的 `type` 数字表示文本、图片、表情、红包。新增 `event` 表示控制帧并先于 `type` 分发，保留心跳与原有系统通知。连接鉴权和子协议保持不变，新客户端在认证成功后发送 `client.hello` 声明协议版本，收到服务端 `server.hello` 确认才启用新帧。未协商成功时保持原格式。以下均为协议示例，不是生产数据。

```json
{
  "event": "msg.ack",
  "sessionId": "12001",
  "clientMessageId": "msg_93d7",
  "messageId": "2200000000000000011",
  "seq": "381",
  "state": "PERSISTED"
}
```

所有新增公开 HTTP 路径统一挂到现有 `/api/message` 网关下，沿用 `BaseResponse`。从已认证身份取得用户 ID，缺失身份直接拒绝。请求体中的 `senderId` 和 `userId` 不参与决定访问权限。所有读取、写入、定位和媒体操作都要验证会话有效、成员有效及该消息对本人可见。

| 接口或事件 | 请求或关键字段 | 处理规则 |
| --- | --- | --- |
| `POST /receipts` | `items[{sessionId,clientMessageId}]` | 只查本人，返回 `PERSISTED / UNKNOWN` 及已落库的正式 ID，单次最多 50 条 |
| `POST /sync` | `cursors[{sessionId,afterSeq}], limit` | 每个会话返回按序排列的 `events, nextSeq, highWatermark, hasMore`。无权访问的会话清理本地状态 |
| `msg.created` | `sessionId, seq, message` | 先按正式 ID 去重，自己的临时气泡再按会话、发送者和请求编号合并 |
| `msg.recalled` | `sessionId, seq, messageId, recalledAt` | 原位换成撤回提示。与发送者 ACK 分离 |
| `msg.rejected` | `sessionId, clientMessageId, code, retryable` | 仅发送者可见。错误码区分无权限、引用失效、请求冲突和繁忙 |

**重连逻辑**　在 [syncAfterReconnect](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk-Web/src/stores/chat.ts#L771) 补上增量同步。先注册实时监听，重取会话成员关系，再批量拉取每个会话缺失的事件。若本地连续处理至 380，先收到 382，就暂存 382 并补拉 381。只有连续应用后才推进游标。ACK、流式片段均不单独推进游标。前台恢复、网络切换和周期性轻量校验也要检查最后一个丢失的事件，即使之后没有新消息。

- 首次进入或日志已过期时，服务端在同一个一致性快照中返回最新一页和水位。清理失效的本地历史后重新建基线，向上翻页仍用原 `(createdTime, messageId)` 双游标。老客户端继续使用 `/history` 和 `/offline`。
- 刷新页面后，只有本地同时保留了对应消息快照时才复用游标。未确认请求按账号隔离，在 IndexedDB 短期保存编号与必要元数据。恢复时先查证，只有原请求内容完整时才允许原样重发。退出登录清理本地状态，避免不同账号串数据。
- 当前 [ChannelManager](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/ChannelManager.java#L9) 维护进程内连接。首版按现有单实例验证。扩容时再加 Redis 在线节点路由和跨节点转发，保留事件补拉。用两实例分别连接甲、乙做独立验收。

## 2. 聊天记录全文搜索

### 2.1 用户路径

[会话列表](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk-Web/src/components/chat/SessionList.vue#L87)的原搜索继续快速筛选名称与最近一条消息。增加“搜索聊天记录”入口。会话标题栏的放大镜直接进入当前会话搜索，侧栏入口默认搜索所有有权限的会话。

1. 桌面端使用约 400 px 右侧抽屉，手机使用全屏面板。输入框下有“全部会话 / 当前会话”、日期区间和“全部 / 文本 / 图片 / 表情 / 红包”筛选。允许只筛日期或类型。
2. 输入停顿 300 ms 发起请求，取消旧请求并按查询版本丢弃迟到结果。每页 20 条，展示会话、发送人、时间、纯文本片段和关键词高亮。区分加载、无结果、权限变化和请求失败。
3. 点击结果获取目标及前后各 15 条消息，复用气泡并高亮 2 秒。上下双向加载，返回保留搜索词、筛选条件和滚动位置。浏览历史时新消息显示“回到最新”，不强制滚到底部，也不批量清空未读。

### 2.2 接口、索引与隐私

```json
{
  "sessionId": "12001",
  "keyword": "上线时间",
  "types": [0, 1],
  "from": "2026-12-01T00:00:00+08:00",
  "toExclusive": "2026-12-16T00:00:00+08:00",
  "cursor": null,
  "limit": 20
}
```

- `POST /api/message/search` 返回 `items[{sessionId,messageId,senderId,createdTime,type,snippet}], nextCursor, hasMore`。省略 `sessionId` 表示全局。日期以项目时区 Asia/Shanghai 的左闭右开区间计算。按 `created_time DESC, message_id DESC` 翻页，游标随筛选条件变化重置。
- `POST /api/message/context` 输入 `sessionId, messageId, before, after`，返回目标附近的消息、上下游标。向更新方向补充 `afterTime + afterMessageId` 分页能力，保留历史接口原行为。搜索定位和引用跳转复用这一个接口。
- 新建 `message_search(message_id PK, session_id, created_time, type, search_text)`，时间索引覆盖会话、时间和 ID，`search_text` 使用 `FULLTEXT ... WITH PARSER ngram`。先复用 [MySQL 8 的中文 ngram 全文索引](https://dev.mysql.com/doc/refman/8.0/en/fulltext-search-ngram.html)，验证实际分词长度与停用词。首版按中文双字索引设计。长度不足或无法索引的短词，在指定会话和最多 31 天的时间窗内启用转义后的参数化子串查询，超出范围提示缩小条件。
- 文本和 AI 最终回答提取可读正文，图片只索引附言，红包只索引封面文案。没有可索引正文的消息仍可按类型找到。原始对象地址、签名 URL、红包标识和内部 JSON 不参与索引或摘要。首版不做图片 OCR。
- 先启用新写入的同事务索引更新，再按主键分批回填存量，每批建议 500 条，记录进度并校验数量。回填时再次检查撤回状态，避免并发撤回后旧内容重新入索引。检索 SQL 必须在分页前关联有效的 `user_session`、`session` 和未撤回的 `message`。每次打开结果重新校验，失效时只提示“原消息已不可用”。高亮使用文本节点和 `<mark>`，不拼接来自服务端的 HTML。

## 3. 引用、撤回、复制、转发和收藏

桌面端气泡悬停显示更多按钮，右键和键盘也可打开。移动端长按约 450 ms 打开底部菜单，滚动时取消长按。操作菜单只渲染当前消息支持的操作，服务端独立校验。发送中的气泡、撤回占位符、红包和系统通知不提供普通消息的操作菜单，保留红包原有查看和领取入口。

| 操作 | 交互 | 写入和读取规则 |
| --- | --- | --- |
| 引用回复 | 输入框上方显示原作者、短摘要或“图片”，可取消。点击引用定位原文 | 沿用 `body.replyId → message.reply_id`，原消息必须属于同一会话。分页时批量补齐可见引用摘要，避免每条单独查询。原文撤回后改成“原消息已撤回” |
| 撤回 | 本人发出的普通文本、图片及表情，默认 2 分钟内开放，确认后原位显示提示 | `POST /api/message/recall`，传 `sessionId, messageId`。数据库按本人、会话、服务端时间和未撤回状态条件更新。重复撤回返回已有结果，只发一次事件 |
| 复制 | 文本复制正文，图片有附言可复制附言，AI 代码块单独提供复制按钮 | 调用剪贴板，成功再提示。被系统拒绝时允许选中文字。隐藏签名链接、对象路径和内部 JSON |
| 转发 | 选择一个可发言的单聊或群聊，预览并确认，成功可跳转 | `POST /api/message/forward`，传 `sourceSessionId, sourceMessageId, targetSessionId, clientMessageId`。服务端校验源和目标，再读取原文生成一条以转发者为发送人的新消息，复用发送幂等键 |
| 收藏 | 菜单切换收藏，会话列表提供“我的收藏”入口，点击回到原文 | `PUT /api/message/favorites/{messageId}` 添加，`DELETE` 取消，`GET /api/message/favorites?cursor=…` 分页。表 `message_favorite(user_id,message_id,created_at)` 以用户和消息为联合主键，只存引用 |

**建议的产品边界**　首版支持转发纯文本、表情和图片，AI 最终回答可以按文本转发。图片转发由服务端把已授权源文件复制到转发者的新私有对象，按请求编号设计确定的目标对象名。复制完成后再次核验权限与撤回状态，再提交目标消息。未提交的临时对象定期清理。已完成的转发是独立消息，原消息撤回时不级联删除。收藏和引用始终跟随原文可见性。AI 会话中的问题与回答先提供复制、收藏、转发和图片追问，暂不开放撤回已提交给模型的内容。

### 撤回必须覆盖的读取路径

1. 同一事务设置 `recalled_at`、清除对外正文和搜索记录、追加 `msg.recalled`。引用只保留 ID，事件表不留正文快照。聊天历史保留原位置。历史、离线、上下文、摘要、引用、收藏和会话预览共用同一可见性判断。
2. [CanalClient](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/client/CanalClient.java#L273) 现状只处理新增，且 ZSET 成员是整段消息 JSON。首版补充 UPDATE 处理，撤回后使对应会话热缓存失效，并在缓存命中后批量查撤回状态。即使 Canal 延迟、旧数据重放，也禁止原文覆盖撤回占位。缓存不完整时用 MySQL 补全。
3. [MediaReadService](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/MediaReadService.java#L53) 对已撤回消息拒绝新签名。收紧无消息 ID 的本地预览分支，只允许尚未绑定消息的短期本人上传记录。收到撤回推送后关闭大图预览，清理签名缓存、搜索结果及引用摘要。
4. 已签发且尚未过期的直连地址、对方已复制或下载的副本无法保证随撤回立即消失。界面只承诺撤回会话中的展示。若后续要求每次访问即时失效，再单独设计受控媒体代理。

## 4. AI 助手

### 4.1 一条问题、一条回复气泡

现有 [AiChatController](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/AiService/src/main/java/com/shanyangcode/aiservice/controller/AiChatController.java#L64) 已提供 `Flux<String>`，而 [RealTimeService](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/ConsumerMessageService.java#L168) 当前等待同步结果。建议保留 `qwen4-max` 和原同步接口，在服务之间采用流式 HTTP，浏览器仅维护现有 WebSocket。

1. **问题提交**。AI 问题和 `ai_run` 任务同事务创建。建议字段为 `run_id, session_id, user_id, question_message_id UNIQUE, image_message_id, state, lease_until, attempt, answer_message_id, error_code`。同一会话同时只运行一个任务，其他提问排队，界面明确提示。问题重发命中原任务。AI 回复使用独立的内部请求编号 `ai_<questionMessageId>`，并带明确的 `AI_ANSWER` 来源，不能因会话类型为 AI 再触发模型。
2. **启动生成**。RealTimeService 的专用工作线程通过受保护的内部接口领取排队任务，带任务版本和租约。已提交事件负责唤醒，定期扫描负责补偿漏通知。AiService 以流式响应适配原有 `aiChat.streamChat` 和 `visionChat.stream`，通过内网鉴权的 SSE 接口返回结构化分片。避免同步 Feign 把完整内容一次性读完。文本保留 RAG 和已有工具，图片沿用独立视觉路径。
3. **交付分片**。每隔约 50 ms 合并增量，前端按 `runId + part` 排序去重，更新同一个气泡。只有用户停留在底部时才自动滚动。分片不写消息表，不进入全文索引，不增加会话未读数。只发送对外回答。
4. **完成**。工作线程以 `runId + attempt` 提交结果。OfflineDataService 在一个事务中验证任务仍可完成，写入一条正式 AI 文本消息、更新任务并生成消息事件。落库后发送 `ai.done`，前端按 `runId / answerMessageId` 将流式气泡替换成正式消息。普通消息事件和完成通知无论谁先到都只渲染一次。
5. **停止和失败**。点击“停止生成”发送 `ai.cancel`，校验本人和会话后原子变更任务状态并尝试取消上游。终态先到者生效，丢弃迟到分片。保留本地可复制的部分回答，标注“已停止”，不当作完整历史写入。超时和上游错误显示“重新尝试”，沿用问题 ID，更新尝试编号。已触发邮件等外部操作的任务需独立确认执行结果，禁止盲目自动重放。
6. **断线恢复**。Redis 按任务和尝试编号短时保存累积文本、最后分片号和状态，建议 10 分钟。重连、切换会话返回或发现分片缺口时调用 `POST /api/message/ai/status`，按 `questionMessageId` 获取快照或正式消息。快照缺失但仍在执行则显示“正在恢复”，等待最终记录。断线本身不触发第二次模型调用。进程中断且上游状态不明时提示手动重试，无法保证供应商只计费一次。

| 服务端事件 | 必要字段 | 前端动作 |
| --- | --- | --- |
| `ai.start` | `sessionId, questionMessageId, runId, attempt` | 创建占位气泡，显示分析中 |
| `ai.delta` | `runId, attempt, part, text` | 同一次生成只追加连续分片 |
| `ai.done` | `runId, attempt, answerMessageId` | 关联正式消息，必要时补查 |
| `ai.error / ai.cancelled` | `runId, attempt, code, retryable` | 结束等待并显示下一步 |

**上下文一致性**　当前文本和图片路径都会更新记忆。实现时按任务隔离本轮临时记忆，成功提交后再按问题和答案 ID 合并一次。取消或失败的临时记忆丢弃，重建时从已完成的历史轮次恢复。数据库与 Redis 暂时不一致时以正式历史为准。

### 4.2 Markdown 阅读体验

新增 `AiMarkdown.vue`，只处理来自受信任的 AI 发送者且类型为文本的内容。普通聊天保持纯文本。建议按需加载 `markdown-it` 与 `DOMPurify`，关闭原始 HTML、远程图片和内嵌内容，限制链接协议，渲染后按白名单净化。代码复制按钮由 Vue 组件处理。安全渲染可参考 [DOMPurify 的 HTML 配置](https://github.com/cure53/DOMPurify#can-i-configure-dompurify)。

- 正在生成时按约 100 ms 合并视图更新，未闭合的代码围栏先以预格式文本展示。结束后完整解析一次，持久化 Markdown 源文。
- 支持标题、列表、引用、表格、链接、行内代码和带复制按钮的代码块。手机端表格和长代码在气泡内独立横向滚动。首版不引入整套语法高亮语言包。
- AI 模块按需加载失败时，仍能阅读原始纯文本。普通消息和搜索结果沿用原有安全文本展示。

### 4.3 连续图片追问

[VisionChat](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/AiService/src/main/java/com/shanyangcode/aiservice/ai/VisionChat.java#L103) 当前在记忆中保存图片提问与文字回答。若首次只问颜色、下一轮再问角落数字，文字记忆可能没有这个细节。需要在下一轮重新读取被选中的原图。

1. 发图成功拿到正式 `messageId` 后，在输入框上方显示缩略图和“正在追问这张图 ×”。用户可取消、换图，或在旧图片菜单中选择“针对这张图提问”。选择按账号和会话隔离，切换会话不带入另一个会话。
2. 首轮图片保持现有上传方式。后续发送文本时增加可选 `body.imageContextMessageId`，其含义与聊天引用 `replyId` 独立。没有选图就走普通文本，禁止静默复用其他会话的最后一张图片。
3. 服务端依据 ID 查询同一 AI 会话中由本人发送、当前可见且未撤回的图片。复用 [AiImageReader](https://github.com/jcp05204-sudo/PulseTalk/blob/07eb518e76d6be4164b258b46bda6002b79af47e/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/AiImageReader.java#L36) 的对象归属和成员校验，从 MinIO 重新读取，沿用 JPEG、PNG、WebP 和 10 MB 限制。模型接收必要的历史文字、原图和本轮问题，Redis 对话记忆与 Kafka 不存 Base64。
4. 原图不存在、权限变化或内容不可读时，提示“原图片已不可用，请重新上传”，不让模型凭文字猜图。每次追问会重新提交图片供模型处理，输入区要明确告知。首版每轮选择一张，后续再考虑并排比较多图。

## 5. 任务拆分、发布与验收

### 5.1 建议交付顺序

按一名熟悉仓库的全栈开发者、已有中间件可用、首版单个实时服务实例粗估。合计 **25–38 人日**，含功能自测和下表联调，未包含生产数据大规模迁移、多机扩容或等待外部审批。建议先完成第一个里程碑并实测写入延迟，再修订余下工期。

| 里程碑 | 开发范围 | 建议人日 | 可以独立演示的结果 |
| --- | --- | ---: | --- |
| M1 消息确认与恢复 | `Common` 协议、`WebSocketHandel`、`ConsumerOfflineService`、`MessageServiceImpl`、`ConsumerMessageService`、`websocket.ts`、`chat.ts` | 7–10 | 断网、刷新、重试后不多发，漏掉的消息可以补回 |
| M2 搜索与定位 | `MessageController`、搜索索引和回填程序、`SessionList.vue`、`ChatWindow.vue`、`ChatSearchPanel.vue` | 4–6 | 按关键词和日期找图，点结果定位并返回 |
| M3 消息操作 | `MessageActionService`、`CanalClient`、`MediaReadService`、`MessageBubble.vue`、`MessageInput.vue`、收藏和转发面板 | 5–8 | 两端验证引用、撤回、复制、转发、收藏 |
| M4 AI 对话 | `AiChatController`、`VisionChat`、`AiImageReader`、任务处理器、`AiMarkdown.vue`、图片上下文和流式状态 | 6–9 | 边生成边阅读，断线恢复，重新查看原图回答新问题 |
| M5 集成验收 | 契约测试、双账号浏览器测试、故障注入、构建、演练回退 | 3–5 | 提交测试报告、关键延迟和已知限制 |

依赖关系为 M1 提供稳定 ID 与补偿事件，M2 提供定位组件给 M3 复用。M4 的 Markdown 样式和 SSE 验证可以提前做，完整任务链路在 M1 之后接入。开发试点优先选一个普通单聊走通持久化、回执、断线重试，再推广到群聊和 AI。

### 5.2 发布与回退

- **先兼容再切换**。先做可空列和新表迁移，部署能识别旧消息与带 `protocolVersion=2` 标记的新消息的消费者。所有实例兼容后再切换生产者。新链路只发送存储命令，旧链路同时发送的存储和推送消息不得被新事件发布器二次推送。旧协议下没有请求编号的消息仅按原服务端 ID 去重。
- **保留红包边界**。现有红包走独立业务校验和扣款流程。普通聊天重试、转发和撤回不调用红包业务。红包展示消息在原存储路径按既有正式 ID 记录同步事件供补拉，避免重复实时推送。首版消息确认不替代资金交易结果。
- **回退**。按会话固定链路归属，独立控制新界面、全文搜索和 AI 流式开关。M4 的任务去重和状态恢复就绪前，AI 会话保留原有生成链路，先在单聊、群聊验证 M1。异常时先暂停扩大范围，排空在途命令，保留新版幂等写入和撤回过滤。AI 可切回现有同步接口处理新请求。已开始的生成任务先查状态。保留新增列和数据，避免回退到会暴露已撤回内容的读路径。
- **观测**。记录确认耗时、重复键命中数、待发布事件最老年龄、补拉缺口数、搜索耗时、AI 首字耗时及恢复成功数。按请求 ID 或任务 ID 排查，日志不输出聊天正文、图片、签名链接或模型密钥。第一轮测试报告注明机器配置、并发、消息体大小和网络条件。

### 5.3 可复现的验收用例

| 编号 | 操作 | 通过条件 |
| --- | --- | --- |
| R1 | 甲发送后丢弃 ACK 和本人回推，断开连接，重连后用同一键并发重试 10 次 | 数据库只有一条消息和一个创建事件，乙只见一条，甲拿到相同 ID。改正文复用键会被拒绝 |
| R2 | 分别模拟数据库回滚、提交后推送失败、发布后标记前崩溃 | 回滚时双方均无成功提示，提交后最终可补回，重复投递不产生重复气泡 |
| R3 | 设备离线期间多个会话新增 250 条消息，夹杂同秒消息及撤回，恢复时插入乱序和重复帧 | 所有会话补齐且顺序稳定，撤回不复活，未读只计算一次。过期游标可重建 |
| S1 | 搜索中文双字、单字、英文、特殊符号、只有日期或只有图片的条件，再跨午夜和同秒翻页 | 结果符合条件且不重不漏。可跳到原文、加载上下文、返回保留筛选 |
| S2 | 用户退群后访问旧搜索结果、原文、收藏、图片读取及跨会话引用 | 不返回原文、缩略图、签名或其他会话内容。直接请求接口也受相同限制 |
| A1 | 先引用、收藏和转发一张图，再撤回源消息，故意让 Canal 延迟 | 历史、引用、预览、总结、收藏和搜索均不再显示原内容。目标会话的独立转发仍可用 |
| A2 | 在撤回时限内、边界及超时分别尝试，同时测试撤回他人消息、重复收藏、复制失败、重复转发 | 按服务器规则生效，有明确反馈，红包和系统通知无法误操作 |
| I1 | 模拟流式片段乱序、断线、刷新、停止和超时，再模拟迟到完成通知 | 每个问题最多一条正式回答。未完成内容不进历史，重连不重复发起模型请求 |
| I2 | 测试图含蓝色圆形和角落随机数字。先只问形状，再问数字，然后取消选图或切到另一个会话 | 第二轮请求带同一原图并正确读数，后两种场景均不附带旧图。自动化用替身检查载荷，真实模型单独小样本验收 |
| I3 | 生成表格、超长代码、未闭合代码块及包含原始 HTML 和外部图片的 Markdown | 不执行嵌入内容，不自动请求外部图片，复制结果正确，窄屏不撑开聊天窗口 |
| B1 | 桌面 1440、平板 768、手机 390 和 320 px 宽度，覆盖键盘操作、长按、弹出软键盘、切换账号 | 菜单可关闭、输入框无遮挡、无整页横向溢出，不残留上个账号的内容 |

以自动化方式覆盖重投、序号缺口、撤回与流式状态合并。先用 Maven / JUnit 跑后端回归，在前端为 Pinia 合并逻辑补单测，用独立双浏览器上下文做端到端回归。保留 `npm run type-check` 和 `npm run build`。所有故障注入使用隔离测试环境，真实模型联调只发送无敏感内容的测试图。

建议首轮性能基线采用 10 万条测试消息、100 个在线连接、每秒 20 条普通文本。在同一台测试机上记录 10 分钟，目标为持久化确认 P95 在 500 ms 内、常用双字搜索第一页 P95 在 500 ms 内。另测图片上传时间与模型首字延迟，单独报告外部服务耗时。实测条件与结果见[本机压测口径](messaging-verification.md#本机压测口径)。
