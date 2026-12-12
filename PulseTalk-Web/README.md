# 脉语（PulseTalk）· Web 前端

**脉语（PulseTalk）** 是基于 Spring Cloud + Netty 的分布式即时通信系统：提供用户管理、好友关系、会话管理、实时消息通信等功能，并通过消息队列、缓存及分布式通信机制提升系统的处理能力和可扩展性。后端项目介绍见 [`../PulseTalk/README.md`](../PulseTalk/README.md)。

本工程是脉语（PulseTalk）的桌面端 Web 客户端，基于 **Vue 3 + TypeScript + Vite + Pinia + Vue Router + Axios + Element Plus + SCSS** 构建，与当前工作区中的 `PulseTalk` Java 微服务后端真实联调。

---

## 一、环境要求

- **Node.js**：18+（当前验证环境：`v24.19.0`）
- **npm**：9+（当前验证环境：`11.17.0`）
- **后端服务**：需先启动 `PulseTalk` 后端（`GateWay`、`UserService`、`OfflineDataService`、`RealTimeService`、`RedPacketService`、`AiService` 及 Docker 中间件栈）

---

## 二、安装依赖

进入前端工程目录：

```powershell
cd c:\Users\Lenovo\Downloads\AI\PulseTalk-Web
npm install
```

> 若宿主机存在失效的全局代理导致 `npm install` 卡顿，可临时执行：
> `npm install --userconfig=NUL --registry=https://registry.npmmirror.com`

---

## 三、配置后端地址

复制环境变量模板（项目已内置 `.env.development`）：

```powershell
Copy-Item .env.development.example .env.development
```

主要配置项：
- `VITE_API_PROXY_TARGET`：Vite 开发代理目标，默认 `http://127.0.0.1:10011`（`GateWay` 端口）。若你未运行占用 `10010` 端口的旧容器并改回标准端口，请修改为 `http://127.0.0.1:10010`。
- `VITE_API_BASE_URL`：前端请求前缀，开发模式下保持为空，所有 `/api/**` 自动走 Vite 代理以消除跨域问题。
- `VITE_WS_FALLBACK_URL`：WebSocket 兜底地址，默认 `ws://127.0.0.1:19101/ws/netty`（正常登录后优先使用后端返回的 `nettyUri`）。

---

## 四、演示账号说明

所有演示账号均集中配置于 `src/config/demoAccounts.ts`，并已在本地 MySQL 注册完毕；**前后端均已停用短信与邮箱验证码**：

| 账号标签 | 昵称 | 邮箱账号 | 密码 | 说明 |
|---|---|---|---|---|
| 演示账号 1 | 林知夏 | `demo1@pulsetalk.local` | `Demo123456` | 登录页默认预填 |
| 演示账号 2 | 陈默 | `demo2@pulsetalk.local` | `Demo123456` | 对聊测试账号 B |
| 演示账号 3 | 苏晚晴 | `demo3@pulsetalk.local` | `Demo123456` | 群聊 / 抢红包测试账号 C |

此外，登录页还提供「快速注册」标签页，支持**无验证码**直接注册新账号。

---

## 五、启动前端

### 开发模式
```powershell
npm run dev
```
启动后访问：`http://127.0.0.1:5173`

### 类型检查与生产构建
```powershell
npm run type-check
npm run build
```

---

## 六、联调与双人实时聊天测试步骤

> 前端采用 `sessionStorage` 存储登录态（按浏览器标签页隔离），支持在同一浏览器开两个标签页分别登录不同账号进行双人实时聊天！

1. 确保后端基础设施与 6 个微服务已启动（参考 `..\PulseTalk\README-WINDOWS.md`）。
2. 启动前端 `npm run dev`，在浏览器标签页 A 打开 `http://127.0.0.1:5173`，使用默认的 `demo1@pulsetalk.local` 登录。
3. 新开无痕窗口或浏览器标签页 B 打开 `http://127.0.0.1:5173`，点击左侧「演示账号 2 (`demo2@pulsetalk.local`)」登录。
4. 在标签页 A 进入「联系人 / 好友申请」-> 点击「添加好友」-> 搜索 `demo2@pulsetalk.local` -> 发送好友申请。
5. 在标签页 B 切换到「申请」页面 -> 看到未读申请后点击「同意」-> 双方自动建立单聊会话。
6. 双方进入该单聊会话，互发文本消息、表情、图片（MinIO）或红包，验证消息实时到达；刷新浏览器页面后验证历史消息从后端正常加载。
7. 可在左侧会话列表点击「脉语 AI 助手」会话，直接通过 WebSocket 与后端 `AiService` 进行实时问答。
