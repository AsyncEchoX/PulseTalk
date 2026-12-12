# 11 · 开发指南

本文面向需要修改或扩展 PulseTalk 的开发者：编码约定、扩展步骤、测试方式与已知风险。

---

## 1. 编码约定

### 1.1 包与命名

- 所有模块的包根为 `com.shanyangcode.{module}`，公共代码在 `com.shanyangcode.common`。
- 各服务启动类必须 `scanBasePackages = {"com.shanyangcode.{module}", "com.shanyangcode.common"}`，否则公共异常处理、MyBatis 分页等不生效。
- 分层：`controller` → `service`(+`impl`) → `mapper`；DTO/VO 与实体分离。

### 1.2 响应与异常

- Controller 统一返回 `BaseResponse<T>`，成功用 `ResultUtils.success(data)`。
- 业务校验用 `ThrowUtils.throwIf(condition, ErrorCode, message)`，抛 `BusinessException`。
- 新增错误码：

  1. 在 `ErrorCode` 中按号段新增（40xxx 认证、50xxx 系统、70xxx 用户、90xxx 消息/WS、91xxx 校验、92xxx 红包）。
  2. 前端如需特殊处理，同步 `types/common.ts`。

### 1.3 大整数

- 所有 ID 用 `Long` / 雪花 ID，**不要**用 `int`。
- 前端所有 ID 使用 `string`；接口返回不要用 JS 数值运算 ID。
- 新增接口若返回 `Long`，前端 `transformResponse` 会自动转字符串，无需特殊处理。

### 1.4 金额

- 数据库与内部计算统一「分」（`Long`）。
- 仅在 VO 层转「元」（`BigDecimal`，`HALF_UP` 保留 2 位）。

### 1.5 配置

- 所有可变配置放 `application-{profile}.yml` 并通过 `${ENV:default}` 引用环境变量。
- 禁止在代码中硬编码密钥；`prod` 配置中的明文凭据必须替换（见第 7 节）。

### 1.6 日志

- 使用 Lombok `@Slf4j`。
- 禁止打印 Token、密码、图片 base64；`ChatRequest.image` 已用 `@ToString.Exclude`。
- 关键链路打印 `userId/sessionId/messageId/redPacketId`，便于排查。

---

## 2. 常见扩展任务

### 2.1 新增一个业务微服务

1. 在 `PulseTalk` 下新建 Maven 模块，`pom.xml` 继承父 POM 并依赖 `Common`。
2. 启动类扫描 `common` 包；配置 `spring.application.name`、端口、Nacos、MySQL/Redis/Kafka。
3. 在 `GateWay/application-{local,prod}.yml` 增加路由：

   ```yaml
   - id: NewService
     uri: lb://NewService
     predicates:
       - Path=/api/new/**
   ```

4. 在 `docker-compose-service.yml` 增加服务与 Dockerfile。
5. 在 `start-backend.ps1` 的 `$ServiceDefs` 中追加启动项（注意顺序）。
6. 更新本 Wiki 的 [模块表](README.md#3-模块与端口) 与 [跨服务依赖](01-architecture.md#5-跨服务依赖矩阵)。

### 2.2 新增消息类型

以「语音消息」为例：

1. 后端 `MessageTypeConstant` 增加 `VOICE_MESSAGE = 4`（0–99 为聊天消息）。
2. `OfflineDataService.saveMessageToMySQL` 增加 content 编码分支（可复用 `ImageMessageStorage` 思路）。
3. `RealTimeService` 无需改动：未知类型按原样透传。
4. 前端：
   - `types/message.ts` 的 `MessageType` 增加 `VOICE = 4`；
   - `utils/format.ts` 的 `formatMessagePreview` 增加预览文案；
   - `MessageBubble.vue` 增加渲染分支；
   - `MessageInput.vue` 增加入口。
5. 若涉及私有媒体，需在 `MediaReadService.canRead` 增加对象名前缀与权限规则。

### 2.3 新增 Kafka Topic

1. 常量集中定义（`CommonConstant` 或模块内 `KafkaTopicConstant`）。
2. 如需固定分区/副本，用 `NewTopic` Bean 声明（参考 `RedPacketService/config/KafkaConfig`）。
3. 生产者使用 `KafkaTemplate<String,String>`，消息体 JSON 字符串。
4. 消费者使用 `@KafkaListener(topics=..., groupId=...)`，为每个业务语义使用**独立 groupId**。
5. 保证幂等：以业务主键做 DB 唯一键或先查后插。
6. 更新 [08 · Kafka Topic 清单](08-data-model.md#3-kafka-topic-清单)。

### 2.4 新增前端页面

1. `src/views/Xxx/index.vue`。
2. `router/index.ts` 在 `MainLayout` children 中增加路由（`meta.requiresAuth: true`、`meta.title`）。
3. `MainLayout.vue` 增加导航入口（如需）。
4. 接口放 `src/api/xxx.ts`，类型放 `src/types/xxx.ts`。
5. 复用 `useMessage` / `useMediaUrl` / `chatStore`，不要在组件内直接 `new WebSocket`。

### 2.5 调整红包规则

- 金额算法：`RedPacketAlgorithm`（纯静态方法，已有单测 `RedPacketAlgorithmTest`）。
- 权限：`RedPacketValidationServiceImpl`。
- 并发/幂等：`RedisConfig` 中的 Lua（修改 KEYS 顺序时务必同步 `receiveRedPacket` 的 `Arrays.asList`）。
- 过期时间：`RedPacketConstant.EXPIRE_TIME_MS` 与 `REDIS_CACHE_EXPIRE_HOURS` 需保持「缓存 > 业务过期」。
- 任何 `state` 写入顺序（先墓碑后删池）不要调换，否则并发下会出现「无碑 + 池空」误判为刚抢完。

### 2.6 调整 AI 人设

- 修改 `AiService/src/main/resources/system-prompt/chat-bot.txt`（对话）与 `chat-summary.txt`（摘要）。
- 修改后重启 AiService 生效。
- 若新增工具，实现 `@Tool` 方法并加入 `AiChatService` 的 `.tools(...)`；生产环境应评估工具的外部副作用。

---

## 3. 测试

### 3.1 现有测试

后端共 14 个测试类（Maven surefire）：

| 模块 | 测试类 | 覆盖点 |
| --- | --- | --- |
| GateWay | `AuthorizeFilterTest` | 白名单、Token 校验、错误响应 |
| RealTimeService | `ChannelManagerTest` | 双向映射、条件删除 |
| | `AiImageReaderTest` | 图片引用校验、大小限制 |
| | `SnowflakeDynamicUtilTest` | 唯一性与初始化 |
| RedPacketService | `RedPacketAlgorithmTest` | 均分/随机金额边界 |
| OfflineDataService | `MessageServiceImplTest` | 离线/历史合并排序 |
| | `CanalClientTest` | binlog 行解析 |
| AiService | `VisionChatTest` | MIME 识别、图片限制、记忆裁剪 |
| 各模块 | `*ApplicationTests` | Spring 上下文加载 |

运行：

```bash
cd PulseTalk
mvn test                              # 全部
mvn -pl RedPacketService test         # 单模块
mvn -pl GateWay test -Dtest=AuthorizeFilterTest
```

> `*ApplicationTests` 需要中间件可达，否则会失败；CI 中可跳过或使用 Testcontainers（当前未接入）。

前端暂无自动化测试脚本（`package.json` 无 `test`），依赖 `npm run build` 的 `vue-tsc` 类型检查与手工回归。

### 3.2 手工回归清单

1. 注册 → 登录 → 自动进入 AI 会话 → 发送消息收到回复。
2. 双标签页登录 demo1/demo2 → 加好友 → 通过 → 互发消息。
3. 刷新页面 → 历史消息完整；关闭一个标签页再发消息 → 重新登录收到离线消息。
4. 发图片 → 双方可见；AI 会话发图片 + 提问 → 收到图片分析。
5. 群聊：建群 → 邀请 → 多人消息 → 发拼手气红包 → 多人领取。
6. 红包 24h 过期退款（可临时改短 `EXPIRE_TIME_MS` 验证）。
7. 好友申请 24h 过期（可临时改短过期任务时间）。
8. Token 过期：等待 30 分钟或手动删除 Redis Access Token，验证无感刷新。

---

## 4. 调试技巧

| 场景 | 方法 |
| --- | --- |
| 看 WebSocket 帧 | 浏览器 DevTools → Network → WS → Messages |
| 确认用户是否在线 | Redis `EXISTS user:offline:{userId}`；或看 RealTimeService 日志 |
| 看消息是否落库 | MySQL `SELECT * FROM message WHERE session_id=? ORDER BY created_time DESC` |
| 看热数据 | Redis `ZRANGE session:{sessionId} 0 -1 WITHSCORES` |
| 看红包状态 | Redis `TYPE redpacket:{id}:pool`、`HGETALL redpacket:{id}:records`、`GET redpacket:{id}:state` |
| 看 Kafka 消费 | `kafka-consumer-groups.sh --bootstrap-server localhost:19092 --describe --group pulse-talk-store-group` |
| 看 Canal | `docker logs -f pulsetalk-canal` |
| 看 AI 指标 | `curl http://127.0.0.1:8105/actuator/prometheus | grep ai_model` |
| 服务启动失败 | `PulseTalk/logs/{Service}.log` 与 `.err.log` |

---

## 5. 代码走读路线（新人）

1. 从 [GateWay/AuthorizeFilter](file:///workspace/PulseTalk/GateWay/src/main/java/com/shanyangcode/gateway/filter/AuthorizeFilter.java) 理解鉴权。
2. 读 [UserServiceImpl](file:///workspace/PulseTalk/UserService/src/main/java/com/shanyangcode/userservice/service/impl/UserServiceImpl.java) 的注册/登录/Token。
3. 读 [NettyService](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/websocket/NettyService.java) → `WebSocketAuthHeader` → `WebSocketHandel`。
4. 读 [ConsumerMessageService](file:///workspace/PulseTalk/RealTimeService/src/main/java/com/shanyangcode/realtimeservice/consumer/ConsumerMessageService.java) 与 [MessageServiceImpl](file:///workspace/PulseTalk/OfflineDataService/src/main/java/com/shanyangcode/offlinedataservice/service/impl/MessageServiceImpl.java)。
5. 读 [RedPacketServiceImpl](file:///workspace/PulseTalk/RedPacketService/src/main/java/com/shanyangcode/redpacketservice/service/impl/RedPacketServiceImpl.java) 与 `RedisConfig` 的 Lua。
6. 最后看前端 `stores/websocket.ts` 与 `stores/chat.ts`，把端到端链路串起来。

---

## 6. 扩展时的注意事项

1. **不要在 `Common` 中引入具体业务依赖**（如 MinIO、Kafka），保持公共模块轻量。
2. **`UserIdentityFilter` 会影响所有带 `userId` 字段的请求**：新接口若允许操作他人数据（如管理员），需在 `shouldNotFilter` 或校验逻辑中显式豁免。
3. **新增 Feign 客户端要设置超时/降级**：当前 RedPacketService 有 `UserServiceClientFallbackFactory`，其他客户端直接调用，下游不可用时会阻塞。
4. **Kafka 消费异常默认不重试**：Spring Kafka 默认 `DefaultErrorHandler` 会重试 9 次后丢弃并记录；关键业务应显式配置 `@RetryableTopic` 或死信队列。
5. **雪花 workerId 必须唯一**：`RealTimeService` 与 `UserService`/`Common` 的 workerId 当前分别为 `(1,1)` 与 `(1,1)`，同机多实例部署会产生 ID 冲突风险，建议改为按实例动态分配。
6. **时区**：消息时间统一 `Asia/Shanghai`；前端解析 `yyyy-MM-dd HH:mm:ss` 时手工补 `+08:00`（见 `utils/format.ts`）。
7. **ID 精度**：任何新增的 JSON 序列化入口（如 SSE、文件导出）都要确保大整数以字符串输出。

---

## 7. 安全与已知风险

> 以下是代码审计中确认的问题，按优先级排列。生产部署前必须处理。

### 7.1 高危

| # | 问题 | 位置 | 建议 |
| --- | --- | --- | --- |
| 1 | `prod` 配置中含**明文数据库/Redis/SMTP 凭据与公网 IP** | 各模块 `application-prod.yml` | 立即轮换所有泄露凭据；改为环境变量/密钥管理；从 Git 历史中清除 |
| 2 | JWT 密钥硬编码在公共常量 | `CommonConstant.TOKEN_SECRET_KEY` | 改为配置中心注入，支持轮换 |
| 3 | 密码使用无迭代 MD5 + 固定盐 | `UserServiceImpl`、`UserConstant.PASSWORD_SALT` | 迁移至 BCrypt/Argon2，登录时透明升级 |
| 4 | `/api/internal/**` 无鉴权 | `UserIdentityFilter.shouldNotFilter` | 网关屏蔽该前缀；或加服务间签名（mTLS/HMAC） |
| 5 | AI `/insert` 可写服务器文件 | `AiChatController.insertKnowledge` | 增加管理员校验与路径白名单 |
| 6 | AI 工具 `EmailTool` 可被模型自主调用发邮件 | `tool/EmailTool.java` | 收件人白名单 + 人工确认 |

### 7.2 中危

| # | 问题 | 影响 | 建议 |
| --- | --- | --- | --- |
| 7 | 系统通知消费者未判空 Channel | 离线用户通知丢失 | 先判空，再异步持久化 |
| 8 | Kafka 生产失败仅打印日志 | 消息可能只推不存/只存不推 | 引入本地消息表/重试队列 |
| 9 | `push-topic` 多实例消费者组语义 | 消息可能被非目标节点消费 | 每实例独立 groupId + 路由，或改为 Redis 定向通道 |
| 10 | WebSocket 读空闲 600s，与 README 60s 不一致 | 死连接回收慢 | 统一配置并抽到 yml |
| 11 | Token 刷新后 WS 未重连 | 旧连接仍用过期 Token | 刷新成功后触发 WS 重连 |
| 12 | 红包「先响应后入账」 | 消费者失败导致余额不一致 | 增加对账任务与告警 |
| 13 | `synchronized(email.intern())` 仅单实例有效 | 多实例并发注册 | 依赖唯一键 + 捕获冲突 |
| 14 | 敏感词表仅两个单字 | 误伤高、绕过易 | 接入内容安全服务或词库 |

### 7.3 低危/体验

1. **好友列表在内存分页**：好友量大时全量查询，建议 SQL 分页。
2. **`initSessions` 每个会话一次请求**：可合并批量接口。
3. **AI 文档只在向量表为空时导入**：修改知识库后不会自动重建。
4. **`RagDataLoader` 与 `/insert` 多实例并发写文件**：`synchronized` 不跨进程。
5. **`RedPacketService` 与 `UserService` 的 `user_balance` 写操作分散**：建议统一到账户服务。
6. **无 API 文档生成（Swagger/OpenAPI）**：可引入 springdoc 提升协作效率。
7. **前端无单元测试与 lint 脚本**：建议补充 Vitest + ESLint。

---

## 8. 提交规范建议

- 提交信息：`feat|fix|refactor|docs|test(scope): 描述`。
- 涉及数据库变更：同步更新 `docker/mysql/init/01-schema.sql` 并说明迁移方式（当前无 Flyway/Liquibase）。
- 涉及接口变更：同步更新 [09 接口参考](09-api-reference.md) 与前端 `api/*.ts`。
- 涉及配置项：同步 `.env.local.example` 与 [10 环境变量](10-run-and-deploy.md#1-环境变量)。
- 提交前运行 `mvn -q test` 与 `npm run build`。
