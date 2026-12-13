# LiteERP 接入 FAQ Platform

LiteERP 通过 FAQ Platform 的 OpenAPI 接入智能问答，为系统使用者提供「悬浮栏 + 流式问答 + 使用手册」帮助能力。本文件说明接入方式与知识库运营方法。

## 1. 接入架构

```
LiteERP 前端（悬浮栏 / 使用手册）
        │  同源 /api/faq/**
        ▼
LiteERP 后端（FaqClient：HMAC-SHA256 签名 + 转发）
        │  /openapi/v1/qa/*
        ▼
FAQ Platform（检索 + 兜底 + 反馈）
```

- AppSecret 只放在 LiteERP 后端，前端不接触密钥。
- LiteERP 的 FAQ 接口挂在登录态下（需 Bearer Token），且不写审计日志。
- FAQ Platform 侧通过 appId 绑定租户，签名头见下文。

## 2. 后端配置

配置分两层，**运行时以数据库为准**：

1. **数据库（首选，热生效）**：`sys_faq_config` 表，按租户一行。ERP 后台**不提供接入配置页**（智能客服页只维护常用对话与敏感词），这一行由运维写入；改完下一个请求即用新配置，**不需要重启**。AppSecret 落库前由 `FaqSecretCipher` 加密，接口只回掩码；读写走 `GET/PUT /api/system/faq/config`（需 `sys:setting`），`POST /api/system/faq/config/test` 可当场验证连通性，供运维脚本或接口调试用。
2. **yml / 环境变量（兜底）**：仅当库里没有该租户的配置行时生效（全新部署、老环境升级）。

| 配置 | 环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `enabled` | `LITEERP_FAQ_ENABLED` | `true` | 兜底开关，仅在库中无配置行时生效 |
| `base-url` | `LITEERP_FAQ_BASE_URL` | `http://localhost:8080` | FAQ Platform 地址 |
| `app-id` | `LITEERP_FAQ_APP_ID` | `demo-app` | 接入应用标识 |
| `app-secret` | `LITEERP_FAQ_APP_SECRET` | `demo-secret-please-change` | 签名密钥（生产必须覆盖） |
| `secret-key` | `LITEERP_FAQ_SECRET_KEY` | 由 JWT secret 派生 | AppSecret 落库加密的根密钥，开始写密文后必须固定 |
| `title` | `LITEERP_FAQ_TITLE` | `智能助手` | 悬浮栏标题 |
| `greeting` | `LITEERP_FAQ_GREETING` | — | 欢迎语 |
| `timeout-ms` | `LITEERP_FAQ_TIMEOUT_MS` | `8000` | 单次请求超时 |
| `max-attempts` | `LITEERP_FAQ_MAX_ATTEMPTS` | `2` | 普通问答重试次数 |

### 2.1 线上接通四步（推荐）

1. 用管理员登录 LiteERP，拿到 Bearer Token（或直接用运维脚本调接口）：`POST /api/auth/login`。
2. 服务地址填 FAQ Platform 的服务根：`http://www.nohub.site/faq`
   （**不带尾部斜杠，不要写到 `admin.html`**——那是管理端页面，不是 API 根）。
3. `PUT /api/system/faq/config` 提交 `baseUrl` / `appId` / `appSecret`（appId / appSecret 取自 FAQ Platform 管理端 `http://www.nohub.site/faq/admin.html`）。
4. `POST /api/system/faq/config/test`：返回 `ok=true` 与耗时即通；401 说明凭据对不上；`ConnectException` 说明地址填错或不可达。

保存后立即生效，无需重启。`GET /api/faq/status` 里 `source=DB`、`remoteReady=true` 表示走的是库里这套配置。

### 2.2 排障：问答不通时看什么

| 现象 | 首先查 |
| --- | --- |
| 点开只有本地话术，没有流式回答 | `source` 是否为 `NONE`（库中无配置且 yml 缺凭据） |
| 提示「智能助手服务暂时不可用」 | 启动日志里是否出现「兜底地址仍指向本机」的 WARN |
| 「测试连接」返回 401 | appId / appSecret 与 FAQ Platform 管理端不一致 |
| 请求超时 | `base-url` 是否可达（`curl <base-url>/actuator/health`） |

### 2.3 环境变量兜底示例

FAQ Platform 通常与 LiteERP 部署在同一域名下的子路径（例如 `http://www.nohub.site/faq/`），此时 `base-url` 写 FAQ Platform 的服务根（**不含尾部斜杠**，也不要写到 `admin.html`）：

```bash
LITEERP_FAQ_ENABLED=true
LITEERP_FAQ_BASE_URL=http://www.nohub.site/faq
LITEERP_FAQ_APP_ID=<FAQ Platform 管理端签发的 appId>
LITEERP_FAQ_APP_SECRET=<对应的 appSecret>
```

`app-id` / `app-secret` 必须在 FAQ Platform 管理端（`/faq/admin.html`）签发并保持一致。仓库里的默认值 `demo-app / demo-secret-please-change` 仅用于本地联调，线上不生效。

代理接口：

- `POST /api/faq/ask` 普通问答，返回 `Result<FaqAskResult>`
- `POST /api/faq/ask/stream` SSE 流式问答，透传 `start / delta / done / error`
- `POST /api/faq/feedback` 有用 / 无用反馈
- `GET /api/faq/status` 助手状态（前端据此决定是否展示入口、用哪套欢迎语）
- `GET /api/cs/status` 同上，带 `channel` 时额外返回该通道的围栏结论：`channelEnabled` 只看通道开关，`allowed` 表示此刻是否放行（时段、角色、频次都会影响它），`fenceReason` / `fenceReply` 给出原因与话术，`remainingToday` 是今日剩余次数。

`/api/cs/**` 是 `/api/faq/**` 的别名，请求与响应完全一致；新代码用 `/api/cs`，老链接继续可用。

## 2.4 通道围栏与敏感词（ERP 本地判定）

平台侧 `AskRequest` 只有 `question / topK / sessionId`，没有通道概念，管理面接口又走门户会话鉴权——ERP 不持有平台账号。所以**围栏、敏感词、话术全部在 ERP 本地判定**，平台只做召回、生成与自身词表的二次过滤。

- **通道**：`WEB_WIDGET`（站内悬浮窗）、`MOBILE_WEB`（移动端）、`OPENAPI`（对外接口，默认关闭）。后台页面入口只保留「系统设置 → 智能客服」下的常用对话与敏感词；围栏与对外凭据的管理走下列接口（运维/脚本调用）。
- **准入顺序**：通道开启 → 登录（OpenAPI 为凭据校验）→ 角色 → 服务时段 → 输入敏感词 → 个人频次（分钟 / 日）→ 会话轮次 → 本地话术 → 缓存 → 熔断 → 远程额度 → 远程 → 输出复检。任一步拒答即短路，**不发远程、不消耗平台额度**；被敏感词拦下的提问**不扣个人次数**，用户打错字不算一次咨询。
- **敏感词动作**：`BLOCK` 拒答并给自定义话术；`WARN` 只记录不拦人；`ALLOW` 显式豁免（优先级最高，连内置词表一起跳过）；`MASK` 把命中片段替换为 `***` 后继续作答，同步与流式都支持（流式按句/160 字切块，保留回看窗口防跨块漏词）。
- **落库**：`sys_cs_channel_fence`（每租户每通道一行，缺行按出厂值惰性补齐）、`sys_cs_sensitive_word`（只存租户自定义词，内置词在代码里）；`sys_faq_phrase` 的 `category` 用于列表分组，`channel_scope` 决定话术在哪个通道命中（空=全通道）。
- **管理接口**（需权限码 `cs:setting`，仅管理员默认持有）：

| 接口 | 用途 |
| --- | --- |
| `GET /api/cs/admin/fences` | 通道围栏列表（3 行，缺行补出厂值） |
| `PUT /api/cs/admin/fences/{channel}` | 整行保存，下一个请求生效 |
| `GET /api/cs/admin/sensitive-words` | 租户自定义词列表，可按 `category` / `keyword` 过滤 |
| `POST /api/cs/admin/sensitive-words` | 新增或修改；词条入库前归一化，同词同渠道不许重复 |
| `DELETE /api/cs/admin/sensitive-words/{id}` | 删除 |
| `POST /api/cs/admin/sensitive-words/check` | 发版前自测：全量返回命中的词、动作与来源（TENANT / BUILTIN），不改配置 |

出厂值：站内与移动端开放、必须登录、不限角色、7×24、每人每分钟 20 次、每天 300 次、单会话不限轮次；OpenAPI 默认关闭。围栏关掉时前端连悬浮窗入口都不显示，避免用户点了没反应。

### 2.4.1 对外接入（OpenAPI）

凭据表 `sys_cs_openapi_client`：明文只在新建/轮换响应里出现一次，库里只存 SHA-256，列表只展示前 11 位前缀。第三方调用：

```bash
curl -X POST http://<erp-host>/api/cs/openapi/ask \
  -H "Content-Type: application/json" \
  -H "X-CS-Key: cs_xxxxxxxx_yyyyyyyyyyyyyyyyyyyyyyyyyyyyyyyy" \
  -d '{"question":"如何创建采购订单？","sessionId":"ext-001"}'
```

- 只提供同步问答，不支持流式；鉴权失败返回 HTTP 401。
- 通过鉴权后写入租户上下文，后续仍走围栏、敏感词、话术、日额度与熔断；额度主体是 `OPENAPI:<凭据 id>`，不和登录用户共用。
- 凭据默认长期有效，可在新建时指定到期时间；轮换后旧密钥立即失效，吊销为软删。

| 管理接口 | 用途 |
| --- | --- |
| `GET /api/cs/admin/openapi-keys` | 凭据列表，只返回前缀与使用情况 |
| `POST /api/cs/admin/openapi-keys` | 新建，响应含一次性明文 `plainKey` |
| `POST /api/cs/admin/openapi-keys/{id}/rotate` | 轮换，旧密钥立即失效 |
| `DELETE /api/cs/admin/openapi-keys/{id}` | 吊销 |

日额度默认内存计数；多实例部署时设 `liteerp.cs.quota.store=jdbc`，改用 `sys_cs_quota_day` 共享，扣减由带 `used < limit` 条件的 UPDATE 原子完成。分钟窗口与会话轮次仍为进程内近似限流。

## 2.5 对接协议对齐（FAQ Platform v1）

ERP 侧完全按平台《接入指南-外部系统》落地，不自定义协议：

| 项 | ERP 实现 |
| --- | --- |
| 签名 | 六段串 `appId\nPOST\npath\ntimestamp\nnonce\nbody`，HMAC-SHA256 小写 hex，放 `X-Signature` |
| 鉴权头 | `X-App-Id` / `X-Timestamp` / `X-Nonce` / `X-Signature`，每次请求（含重试）重算 nonce、timestamp 与签名 |
| 链路串联 | 透传本端 `X-Trace-Id`，ERP 日志与平台日志同一条链 |
| 幂等 | 普通问答与反馈带 `Idempotency-Key`（`ask-<traceId>` / `fb-<traceId>`，字符集与长度按平台约束）；同一次调用的重试沿用同一个键，平台只真算一次，超时重发不会重复扣额度；流式按平台说明不带 |
| 409 处理 | 平台还占着键在算时返回 `IDEMPOTENT409`，按官方建议等 1.5 秒用同一个键再试 |
| 错误矩阵 | `AUTH401/402/403`、`TENANT403` 不重试；`SYS500`、`PLUGIN503`、`RATE429` 退避重试；`NOT_CONFIGURED` 直接走降级话术 |
| 响应映射 | `data.source` 四值原样透传（`FAQ / FALLBACK / REJECTED / GENERATED`），`traceId` / `costMs` / `suggestion` 一并回前端 |

链路顺序固定为「准入围栏 → 输入敏感词 → 额度 → 本地话术/缓存/熔断 → 远程 ask → 输出复检」，被敏感词拦下的提问不会碰到平台接口。

## 3. 前端

- 右侧竖向悬浮栏（`FaqWidget.vue`）：耳机=智能问答、书本=帮助文档、云朵=下载手册、对话框=意见反馈。
- 右上角 header「使用手册」按钮，打开 `manual.html`。
- 使用手册为自包含 HTML，位于 `lite-erp-web/public/manual.html`，构建后随前端静态资源发布。

## 4. 知识库运营

FAQ Platform 的知识模型为「分类 → 标准问题 → 答案 → 同义问法」，通过租户管理端维护（`X-Admin-Token`，默认 `local-admin-token`）。

### 4.1 知识来源映射

| ERP 知识类型 | 录入方式 |
| --- | --- |
| 系统操作（如何创建采购订单等） | 从使用手册提炼为一条 FAQ，标题即「如何…」 |
| 业务规则（信用额度校验、最低售价等） | 写成概念类 FAQ，讲清规则与触发条件 |
| 字段含义 / 口径 | 写成概念类 FAQ |
| 用户常问的变体问法 | 填进同义词，提升召回命中 |

### 4.2 批量导入（推荐）

CSV 格式首行固定为：

```csv
question,answer,answerType,tags,synonyms,weight,status
```

- `tags`、`synonyms` 内部用竖线 `|` 分隔。
- `status` 写 `PUBLISHED` 直接发布，留空则落为草稿。
- 仓库内已提供样例 `docs/faq-knowledge-sample.csv`，可直接编辑。

先校验后导入：

```bash
# 校验（不写库）
curl -X POST "http://localhost:8080/api/v1/tenant/faq/import?dryRun=true" \
  -H "X-Admin-Token: local-admin-token" \
  -H "Content-Type: text/plain" \
  --data-binary @docs/faq-knowledge-sample.csv

# 正式导入
curl -X POST "http://localhost:8080/api/v1/tenant/faq/import?dryRun=false" \
  -H "X-Admin-Token: local-admin-token" \
  -H "Content-Type: text/plain" \
  --data-binary @docs/faq-knowledge-sample.csv
```

### 4.3 单条录入（带分类）

```bash
curl -X POST "http://localhost:8080/api/v1/tenant/faq" \
  -H "X-Admin-Token: local-admin-token" \
  -H "Content-Type: application/json" \
  -d '{
    "question": "如何创建采购订单",
    "answer": "进入「采购管理 → 采购订单」，点击新增……",
    "categoryId": 1,
    "tags": ["采购", "操作"],
    "synonyms": ["怎么下采购单"],
    "publish": true
  }'
```

### 4.4 分类维护

```bash
# 创建分类
curl -X POST "http://localhost:8080/api/v1/tenant/category" \
  -H "X-Admin-Token: local-admin-token" \
  -H "Content-Type: application/json" \
  -d '{"name": "采购管理", "sortNo": 10}'
```

> 注意：批量 CSV 导入不带分类，如需分类可在导入后逐条编辑，或用单条录入接口指定 `categoryId`。

## 5. 负反馈闭环

用户在悬浮栏点「无用」后，反馈进入 FAQ Platform 的待优化列表，运营可在管理端 `FeedbackController` 查看并补齐 FAQ 或同义词，形成「答不上 → 反馈 → 补知识 → 下次命中」的闭环。
