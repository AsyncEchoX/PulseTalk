# 02 · Common 与 GateWay

本文覆盖两个「横切」模块：`Common` 提供所有微服务共用的基础设施；`GateWay` 是所有 HTTP 请求的统一入口。

---

# 一、Common 模块

路径：[PulseTalk/Common](file:///workspace/PulseTalk/Common)，包根 `com.shanyangcode.common`。被除前端外的所有服务依赖（各模块 pom 以 `compile` 作用域引入）。

## 1. 包结构总览

| 包 | 作用 | 关键类 |
| --- | --- | --- |
| `common` | 统一响应与错误码 | `BaseResponse`、`ErrorCode`、`ResultUtils` |
| `exception` | 业务异常与全局处理 | `BusinessException`、`GlobalExceptionHandler`、`ThrowUtils` |
| `config` | 公共自动配置 | `MybatisPlusConfig` |
| `constant` | 全局常量 | `CommonConstant`、`MessageTypeConstant`、`SessionTypeConstant`、`SnowflakeConstant`、`UserStateConstant`、`ValidationRedisKey` |
| `enums` | 状态枚举 | `FriendStatusEnum`、`UserSessionStatusEnum`、`ValidationError` |
| `model.dto` | 跨服务传输对象 | `MessageRequest`、`MessageBody`、`ChatRequest`、`PageRequest/PageResponse`、`validation/*` |
| `model.vo` | 跨服务响应对象 | `MessageResponse`、`UserInfosResponse` |
| `model.entity` | 消息实体（部分服务复用） | `Message` |
| `security` | 用户身份防越权过滤器 | `UserIdentityFilter` |
| `utils` | 工具 | `JwtUtil`、`SnowflakeUtil`、`ImageMessageStorage`、`FormatDateUtil` |
| `aop` | 请求日志 | `LogInterceptor` |

## 2. 统一响应与错误码

### 2.1 BaseResponse

[BaseResponse.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/common/BaseResponse.java#L13-L35)

```java
public class BaseResponse<T> implements Serializable {
    private int code;
    private T data;
    private String message;
}
```

所有 Controller 返回 `BaseResponse<T>`（少数历史接口直接返回 Map/List/字符串）。

### 2.2 ErrorCode

[ErrorCode.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/common/ErrorCode.java#L15-L74) 按号段划分：

| 号段 | 含义 | 示例 |
| --- | --- | --- |
| `40xxx` | 通用/认证 | `40100 未登录`、`40103 令牌已过期`、`40104 令牌无效`、`40300 禁止访问`、`40003 敏感词` |
| `50xxx` | 系统/操作 | `50000 系统内部异常`、`50001 操作失败`、`50003 参数校验失败`、`50005 账号已在其他地方登录` |
| `70xxx` | 用户 | `70001 用户已存在`、`70002 用户不存在`、`70005 登录失败`、`70006 两次密码不一致` |
| `90xxx` | WebSocket/参数 | `90000 单聊消息必须指定接收者`、`90001 群聊消息不需要指定接收者`、`90003 无效 token` |

`ResultUtils` 提供 `success(data)`（code=200, message="ok"）与多种 `error(...)` 构造。

### 2.3 异常体系

- `BusinessException`：携带 `code` 与 `message`，业务层通过 `ThrowUtils.throwIf(condition, ErrorCode)` 抛出。
- `GlobalExceptionHandler`（`@RestControllerAdvice`）捕获：
  - `BusinessException` → 原样返回业务码；
  - `HttpMessageNotReadableException` → `50003 请求体格式错误或为空`；
  - `MethodArgumentNotValidException` / `ConstraintViolationException` / `MissingServletRequestParameterException` → 参数校验错误；
  - `RuntimeException` → `50000 系统错误`；
  - `InputGuardrailException`（LangChain4j 输入护栏）→ `40003 敏感词`。

## 3. 鉴权基础设施

### 3.1 JwtUtil

[JwtUtil.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/utils/JwtUtil.java#L19-L69)

- 算法：`HS256`。
- `generate(userId, timeout, unit)`：`subject = userId`，设置签发时间与过期时间。
- `parse(token)`：空 token、过期、签名无效均返回 `null` 并记录日志。
- 密钥来源：`CommonConstant.TOKEN_SECRET_KEY`（Base64 解码后作为 HMAC Key）。
- **注意**：密钥目前硬编码在 [CommonConstant.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/constant/CommonConstant.java#L7)，生产环境应改为配置中心/环境变量。

### 3.2 Token 策略常量

[CommonConstant.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/constant/CommonConstant.java#L9-L19)：

| 常量 | 值 | 说明 |
| --- | --- | --- |
| `ACCESS_TOKEN_EXPIRE_TIME` | 30 | 单位分钟 |
| `REFRESH_TOKEN_EXPIRE_TIME` | 7 | 单位天 |
| `ACCESS_TOKEN_PREFIX` | `access:token:` | Redis Key 前缀 |
| `REFRESH_TOKEN_PREFIX` | `refresh:token:` | Redis Key 前缀 |

### 3.3 UserIdentityFilter

[UserIdentityFilter.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/security/UserIdentityFilter.java#L32-L126)

目的：防止客户端篡改 `userId/senderId/creatorId/inviterId` 横向越权。

处理逻辑：

1. `shouldNotFilter` 放行：`OPTIONS`、`/actuator*`、`/error*`、`/api/internal/**`、注册/登录/刷新白名单、无 `Access-Token` 的请求（交给网关）。
2. 解析 `Access-Token` 取 `subject`。
3. 收集请求中声明的用户 ID：
   - 路径：`/api/contact/{userId}/**`；
   - 查询参数：`userId`；
   - JSON Body：`userId`、`senderId`、`creatorId`、`inviterId`（`CachedBodyHttpServletRequest` 缓存 Body，保证 Controller 仍可读）。
4. 任一声明 ID 与 Token 主体不一致 → 直接返回 HTTP 403，Body 为 `{"code":40300,...}`。

> 该过滤器是「网关之后」的第二道防线：网关只验证「登录有效」，这里验证「身份与操作对象一致」。

## 4. 其他公共能力

### 4.1 雪花 ID

- `SnowflakeConstant`：`WORKER_ID=1`、`DATA_CENTER_ID=1`。
- [SnowflakeUtil.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/utils/SnowflakeUtil.java#L12-L27)：静态 `Snowflake`，供 `RedPacketService`、`UserService` 通知等使用。
- `RealTimeService` 另有 `SnowflakeDynamicUtil`，通过配置注入 workerId（见 [04](04-realtime-offline.md#4-雪花-id)）。

### 4.2 ImageMessageStorage

[ImageMessageStorage.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/utils/ImageMessageStorage.java#L7-L34)

图片消息兼容层：

- `encode(body)`：无 `caption` 时直接存 URL；有 `caption`（AI 图片提问）时存 `{"content": "...", "caption": "..."}`。
- `decode(type, stored)`：图片类型且以 `{` 开头时尝试解析，失败则按旧 URL 原样返回，避免整页历史加载失败。

### 4.3 MybatisPlusConfig

[MybatisPlusConfig.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/config/MybatisPlusConfig.java#L15-L41)：注册 `PaginationInnerInterceptor`（MySQL，最大 500 条/页，溢出不做处理）。各服务通过 `scanBasePackages` 包含 `com.shanyangcode.common` 生效。

### 4.4 LogInterceptor

[LogInterceptor.java](file:///workspace/PulseTalk/Common/src/main/java/com/shanyangcode/common/aop/LogInterceptor.java#L20-L51)：`@Around("execution(* com.shanyangcode..controller.*.*(..))")`，打印 requestId、path、ip、参数与耗时。注意参数直接 `toString`，大对象日志量较大。

### 4.5 消息 DTO

| 类 | 字段 | 用途 |
| --- | --- | --- |
| `MessageRequest` | `sessionId, receiverId, senderId, type, sessionType, createdTime, messageId, body, clientMessageId` | WebSocket/Kafka 传输的消息请求 |
| `MessageBody` | `content, caption, replyId, redPacketId, redPacketWrapperText` | 消息体；红包/图片扩展字段 |
| `MessageResponse` | `sessionId, senderId, type, sessionType, createdTime, messageId, clientMessageId, nickname, avatar, role, body` | 推送给前端/历史消息返回 |
| `ChatRequest` | `sessionId, userId, prompt, image` | RealTimeService → AiService |
| `PageRequest` / `PageResponse` | 分页参数/统一分页结构 | 好友、申请列表 |

### 4.6 常量与枚举速查

| 常量/枚举 | 关键值 |
| --- | --- |
| `MessageTypeConstant` | `0 文本`、`1 图片`、`2 表情`、`3 红包`、`101 新好友申请`、`102 新会话`、`103 新群聊`、`104 群踢人`；`0-99` 聊天、`100-199` 系统通知 |
| `SessionTypeConstant` | `0 单聊`、`1 群聊`、`2 机器人/AI` |
| `UserStateConstant` | `0 正常`、`1 封禁`、`2 注销` + `getStateName()` |
| `FriendStatusEnum` | `-1 非好友（缓存标记）`、`0 好友`、`1 拉黑`、`2 删除` |
| `UserSessionStatusEnum` | `0 正常`、`1 已删除` |
| `ValidationRedisKey` | `msg:validate:friend:status:{userId}:{friendId}`，TTL 5 分钟，非好友缓存值 `-1` |
| `CommonConstant` | Kafka Topic、`nettyUri`、`/ws/netty`、`pulsetalk` 桶、图片 URL 有效期 3000s、离线 Key、会话 Key、AI 用户 ID `111111111` |

---

# 二、GateWay 模块

路径：[PulseTalk/GateWay](file:///workspace/PulseTalk/GateWay)。

## 1. 启动与依赖

[GateWayApplication.java](file:///workspace/PulseTalk/GateWay/src/main/java/com/shanyangcode/gateway/GateWayApplication.java#L7-L12)：

```java
@SpringBootApplication(
    exclude = {DataSourceAutoConfiguration.class},
    scanBasePackages = {"com.shanyangcode.gateway", "com.shanyangcode.common"})
```

- 排除数据源（网关无 DB）。
- 关键依赖：`spring-cloud-starter-gateway-server-webflux`、`spring-cloud-starter-loadbalancer`、`Common`。
- `spring.main.web-application-type: reactive`（`application.yml`）。

## 2. AuthorizeFilter 鉴权

[AuthorizeFilter.java](file:///workspace/PulseTalk/GateWay/src/main/java/com/shanyangcode/gateway/filter/AuthorizeFilter.java#L43-L130)，实现 `GlobalFilter, Ordered`，`getOrder() = -1`。

### 2.1 白名单

```java
/api/user/register
/api/user/login/password
/api/user/refresh
```

使用 `List.contains(path)` **精确匹配**，防止 `/api/user/login/password/xxx` 之类前缀绕过。

### 2.2 校验流程

```mermaid
flowchart TB
    A["读取 path"] --> B{"白名单精确匹配?"}
    B -->|是| P["放行"]
    B -->|否| C["读取 Access-Token / Refresh-Token"]
    C --> D{"Access-Token 可解析<br/>且等于 Redis access:token:{uid}?"}
    D -->|是| P
    D -->|否| E{"Refresh-Token 可解析<br/>且等于 Redis refresh:token:{uid}?"}
    E -->|是| F["401 + code=40103 令牌已过期<br/>（前端触发刷新）"]
    E -->|否| G["401 + code=40100 未登录"]
    D -->|异常| H["401 + code=50000 登录状态确认失败"]
```

要点：

- Redis 中 token 值与 JWT 必须**同时**有效；退出登录/异地登录只需删除 Redis Key 即可撤销。
- 返回 HTTP 401，Body 为 `{"code":...,"message":"..."}`，由前端拦截器识别 `40103` 后刷新 Token 并重放请求。
- 网关**不**把用户信息写入下游请求头；下游通过 `UserIdentityFilter` 自行解析 `Access-Token`。

## 3. 路由与 CORS

[application-local.yml](file:///workspace/PulseTalk/GateWay/src/main/resources/application-local.yml#L2-L55)：

| 路由 id | 目标 | Path 断言 |
| --- | --- | --- |
| `UserService` | `lb://UserService` | `/api/user/**`、`/api/contact/**`、`/api/group/**` |
| `OfflineDataService` | `lb://OfflineDataService` | `/api/message/**` |
| `AiService` | `lb://AiService` | `/api/ai/**` |
| `RedPacketService` | `lb://RedPacketService` | `/api/chat/redPacket/**` |

- 全局 CORS：`allowedOriginPatterns: *`、方法 `GET/POST/PUT/DELETE/PATCH/OPTIONS`、`allowCredentials: true`、`maxAge: 36000`。
- HTTP 客户端连接/响应超时均为 60s（AI 流式接口在服务内部另有更长超时）。
- Redis：`database: 2`（与 UserService/RealTimeService/OfflineDataService 一致）。
- Nacos：`server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}`，注册 IP 由 `LOCAL_SERVICE_IP` 控制。

## 4. 端口与 Profile 差异

| 文件 | 端口 | 说明 |
| --- | --- | --- |
| `application.yml` | `10010` | 默认激活 `prod` |
| `application-local.yml` | `${GATEWAY_PORT:10011}` | 本地隔离端口 |

启动脚本会把 `.env.local` 注入进程环境，因此本地实际使用 `10011`。

## 5. 常见问题

1. **改了网关路由不生效**：确认启动的是 `local` profile，且 Nacos 中服务名与 `lb://` 一致。
2. **刷新 Token 循环**：确认 `/api/user/refresh` 在白名单中，且 UserService 的 Redis 与网关注入的是同一个 Redis DB。
3. **CORS 预检失败**：`add-to-simple-url-handler-mapping: true` 已开启；若自定义域名，检查 `allowedOriginPatterns`。
