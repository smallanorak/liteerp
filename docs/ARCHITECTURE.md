# LiteERP 技术设计方案

| 项 | 内容 |
| --- | --- |
| 版本 | v1.0 |
| 对应代码 | `D:\workspaces\liteerp`，9 个 Maven 模块 + 1 个前端工程 |
| 核心技术 | JDK 17 / Spring Boot 3.3.5 / MyBatis-Plus 3.5.7 / Flyway 10 / Vue 3.5 |
| 部署形态 | 单进程（可水平扩展）+ MySQL 8 |

---

## 一、设计目标与约束

技术方案的每一条选择，都服务于三个业务目标。脱离目标谈架构就是耍流氓。

| 业务目标 | 技术约束 | 落点 |
| --- | --- | --- |
| 10 分钟能跑起来 | 零/少依赖、单一进程、自带迁移 | H2 零依赖 dev、Flyway 版本化、单 jar |
| 一个人能改得动 | 模块边界清晰、无框架魔法 | 标准 Spring 分层、DTO 显式转换、注释写"为什么" |
| 账不能错 | 强一致、可追溯、防并发 | 本地事务 + 行锁 + 流水表 + 审计 |

**明确不追求**：极致 QPS、跨机房容灾、灰度发布、服务网格。中小企业一年 10 万张单据，单机足够。

---

## 二、架构总览

```
┌──────────────────────────────────────────────────────────────┐
│  前端 lite-erp-web（Vue3 + Element Plus + Pinia）                  │
│  登录 → 路由守卫 → Axios 拦截器（注入 JWT / 统一错误提示）        │
└───────────────────────────┬──────────────────────────────────┘
                            │ HTTP /api/**
┌───────────────────────────▼──────────────────────────────────┐
│  接入层  lite-erp-framework                                        │
│  ├ JwtAuthFilter      解析 token → SecurityContext + TenantContext │
│  ├ SecurityConfig     路径白名单 + 无状态 + CORS                │
│  ├ GlobalExceptionHandler  业务异常透出 / 系统异常收敛            │
│  └ AuditLogInterceptor  @AuditLog 拦截器 → sys_audit_log        │
├──────────────────────────────────────────────────────────────┤
│  业务域层（模块间单向依赖）                                       │
│  lite-erp-system  →  lite-erp-masterdata  →  lite-erp-inventory                │
│                 ↘              →  lite-erp-finance                   │
│                  lite-erp-purchase / lite-erp-sales（编排域）              │
├──────────────────────────────────────────────────────────────┤
│  数据访问层  MyBatis-Plus + 插件链                               │
│  TenantLineInnerInterceptor（租户）→ PaginationInnerInterceptor │
├──────────────────────────────────────────────────────────────┤
│  存储层  MySQL 8 / H2(MySQL 模式) + Flyway                      │
└──────────────────────────────────────────────────────────────┘
```

### 模块与职责

| 模块 | 职责 | 对外暴露 |
| --- | --- | --- |
| `lite-erp-common` | 统一响应 `Result`、分页 `PageResult`、`BizException`、`ErrorCode`、`BaseEntity`、`DocStatus`、`BizType`、`DocNoGenerator` | 纯契约，无业务 |
| `lite-erp-framework` | JWT、安全配置、多租户插件、审计拦截器、全局异常、OpenAPI | 技术能力 |
| `lite-erp-system` | 租户、用户、角色、登录 | `AuthService` |
| `lite-erp-masterdata` | 物料/客户/供应商/仓库/单位 | 各 `MdXxxService` |
| `lite-erp-inventory` | 库存余额、流水、**库存变动唯一入口** | `InventoryService` |
| `lite-erp-finance` | 应收应付、收付款、核销 | `ArApService`、`SettlementService` |
| `lite-erp-purchase` | 采购订单、采购入库（编排库存+财务） | `PurchaseReceiptService` |
| `lite-erp-sales` | 销售订单、销售出库（编排库存+财务） | `SalesShipmentService` |
| `lite-erp-assistant` | 智能助手：FAQ 中台客户端、本地兜底语料、限流、内容护栏 | `FaqAnswerService`、`/api/faq/**` |
| `lite-erp-server` | 启动、迁移脚本、运行时配置 | — |

**依赖规则（CI 可校验）**：

```
purchase / sales  →  inventory / finance  →  masterdata  →  framework  →  common
```

- 禁止反向依赖：`inventory` 不得引用 `purchase`。
- 禁止跨域直连 Mapper：`purchase` 只能调 `inventory` 的 Service，不能直接 `update inv_stock`。

---

## 三、关键设计决策（ADR）

### ADR-001：单体多模块，而不是微服务

**决策**：一个 Spring Boot 进程，Maven 多模块划分边界。

**理由**：
- 目标客户 5～50 人，日单据量千级，微服务带来的是运维负担而非收益。
- 跨域操作（入库同时改库存、改订单进度、生成应付）在单体里就是一个本地事务，天然 ACID；拆微服务立刻引入分布式事务或最终一致性，复杂度不可接受。
- 模块化 Maven 已经提供了"边界"这一核心价值，编译期就能阻止循环依赖。

**代价与缓解**：单模块热点不可独立扩容。缓解：按租户维度做分库/只读副本，而不是拆服务。

---

### ADR-002：租户隔离放在 SQL 层，而不是业务代码

**决策**：`TenantLineInnerInterceptor` 对所有表自动追加 `tenant_id = ?`，`tenant_id` 取自 `TenantContext`（ThreadLocal，由 JWT 过滤器写入）。

**理由**：
- 业务代码手写 `eq("tenant_id", ...)` 一定会漏（尤其是 join、子查询、自定义 SQL），漏一次就是数据泄露事故。
- 把隔离做成"默认行为"，让"忘记隔离"变成不可能，而不是靠 Code Review。

**关键细节**：

| 场景 | 处理 |
| --- | --- |
| 豁免表 | `sys_tenant`（自身无 tenant_id）、`sys_seq`（生成器自管）、`flyway_schema_history` |
| 登录时无租户上下文 | `SysUserMapper` 的登录方法加 `@InterceptorIgnore(tenantLine = "true")`，靠 `username` 全局唯一保证安全 |
| 登录后角色查询 | 先 `TenantContext.set(tenantId, ...)` 再查，保证插件生效 |
| 原生 `JdbcTemplate` 查询 | **插件不生效**，必须手写 `tenant_id` 条件（`ArApService#summaryByPartner`、`InventoryService#warningList` 均如此） |
| 线程复用 | `JwtAuthFilter` 在 `finally` 中 `TenantContext.clear()`，防串租户 |

**红线**：新增任何 `JdbcTemplate` / 原生 SQL，必须在 Code Review 中检查 `tenant_id`。

---

### ADR-003：库存只有唯一写入口 + 行锁

**决策**：库存变动只允许调用 `InventoryService.changeStock(StockChangeCommand)`。

```java
@Transactional(rollbackFor = Exception.class)
public StockChangeResult changeStock(StockChangeCommand cmd) {
    InvStock stock = lockOrCreate(material, warehouse);  // select ... for update
    // 出库校验：after >= 0，否则 STOCK_NOT_ENOUGH
    // 成本计算：入库移动加权，出库按当前均价结转
    // 写 inv_txn 流水（before / after / unitCost / amount）
}
```

**为什么必须这样**：
- 库存是 ERP 最容易出错、最难排查的地方。一旦多处可写，就必然出现"账实不符"。
- 锁粒度选"仓库×物料"一行，而不是整表或分布式锁。中小企业并发度低，行锁足够，且零外部依赖。
- 首次建账做惰性插入，靠 `uk_stock_wh_material` 唯一索引兜底并发重复插入。

**流水设计**：`inv_txn` 只追加不修改，是库存账的原始凭证；任一时点的库存都可以用期初 + 流水回放验证。

---

### ADR-004：成本用移动加权平均

**决策**：入库重算加权平均成本，出库按当前均价结转。

\[
avgCost_{new} = \frac{qty_{before} \times avgCost_{before} + qty_{in} \times price_{in}}{qty_{before} + qty_{in}}
\]

**对比**：

| 方法 | 准确度 | 实现成本 | 中小企业适配 |
| --- | --- | --- | --- |
| 移动加权平均 | 中高 | 低（一个字段） | ✅ 选中 |
| 先进先出（FIFO） | 高 | 高（需批次台账、跨批次拆分） | 过重 |
| 个别计价 | 最高 | 高（需序列号管理） | 仅限大宗/设备 |

**代价**：单价波动大时成本会滞后。缓解：留 `avg_cost` 字段可由财务月结时重估（后续版本）。

---

### ADR-005：统一单据状态机

**决策**：所有业务单据复用 `DocStatus`（DRAFT / CONFIRMED / CLOSED / REVERSED / CANCELLED），不各写各的。

**理由**：
- 用户心智一致："没确认的都能改，确认了都不能改"。
- 减少状态组合爆炸：4 个状态 → 5 条合法迁移，测试用例可控。
- 已确认单据不可编辑，从机制上杜绝"改了单子但库存没跟着改"的经典事故。

**违约处理**：已确认单据只能作废（未产生下游）或红冲（已产生下游，实现见 ADR-009）。

---

### ADR-006：跨域联动用本地事务，不用消息队列

**决策**：`确认入库` 在一个事务里完成"库存增加 + 订单进度回写 + 应付挂账"。

**理由**：
- 三者强相关，最终一致性会造成"库存有了但应付没有"的对账噩梦。
- 中小企业对"操作卡 200ms"无感，但对"账对不上"零容忍。
- 少一个中间件 = 少一个部署失败点 = 少一半的 issue。

**代价**：事务时长随明细行数线性增长。缓解：单张入库单限制 200 行（可在配置调整），超出走分批。

---

### ADR-007：单据号用数据库序列，不引入 Redis

**决策**：`DocNoGenerator` 用 `sys_seq(tenant_id, seq_key, seq_val)` 表 + `UPDATE ... SET seq_val = seq_val + 1` 行锁递增，格式 `前缀 + yyyyMMdd + 5 位流水`（如 `RK2026120400001`）。

**理由**：
- Redis 的 `INCR` 更快，但要多部署一个组件，且需考虑持久化与多实例一致性。
- DB 序列天然按租户隔离，且与业务数据同一事务边界。
- 并发插入用 `DuplicateKeyException` 兜底重试，逻辑简单。

**代价**：每次生成多 2 次 DB 往返。实测单机 2000 单/天场景完全无感。

---

### ADR-008：审计同步写入，不做异步

**决策**：`@AuditLog` 由 Spring MVC `HandlerInterceptor` 在请求完成后同步 `INSERT sys_audit_log`，失败只打日志不阻断业务。不采用方法级 `@Aspect` 切面：切面会包裹 Controller Bean，与 Spring Security 方法安全 advisor 竞争同一代理；拦截器只在请求链读写上下文、不包裹 Bean，两类横切解耦。

**理由**：审计的价值在于"出事时能查到"。异步队列在进程崩溃时会丢审计，恰恰是最需要它的时候没有。

**代价**：每次写操作多一次 DB 写入。实测增加 1～3ms。

---

### ADR-009：红冲在原单上打标记，不新建红字单据

**决策**：`POST /api/pur/receipts/{id}/reverse` 与 `/api/sal/shipments/{id}/reverse` 不生成红字单据，而是在原单写 `status=REVERSED`、`reversed_at`、`reverse_reason`，并生成一条反向库存流水；对应往来账置 `REVERSED`、余额清零（原金额保留供审计）。

**理由**：
- 红字单据会让"这张单到底做了几次"变得不可数，而 SME 的会计习惯是"在原件上划掉并注明原因"。
- 反向流水 + 原流水成对出现，库存流水能完整回放"入 100 → 冲回 -100"，对账时一眼能看懂。
- 一个字段改状态，比多一张单据少一半的列表页、查询条件和权限点。

**硬约束：往来账必须完全未核销才允许红冲。** 已核销说明钱已经动过，必须先反核销对应收付款单——否则会出现"账没了但钱还在"的黑洞。校验抛 `FIN_ACCOUNT_SETTLED_CANNOT_REVERSE(5002)`，错误信息带上具体单号与已核销金额。

**退回库存的价格策略（关键）**：
- 销售出库红冲按**原出库成本**（`item.costAmount / item.qty`，保留 4 位）回补库存，不用当前移动加权均价。否则一进一出会把毛利做平，看起来"这笔生意没赚没赔"，而实际是退货——成本被悄悄摊到了别的批次上。
- 采购入库红冲走 `changeStock` 标准出库分支（按当前均价），因为退给供应商时库里已有的货就是按现价计量的。

**代价**：原单被"冻结"为历史，不能复用单号重开。重做业务要新开一张单，这符合审计直觉。

---

### ADR-010：Excel 导入用 Apache POI 手写，不引 EasyExcel

**决策**：`lite-erp-framework` 内置 `ExcelUtils`（`read` / `writeTemplate`），基于 poi-ooxml 5.2.5。

**理由**：
导入是"用户一定会用错"的功能。第 7 行第 3 列填了"个"却要求数字，必须能精确回到"第 7 行、单位名称不存在"。EasyExcel 的 Listener 模型把行号、列名、校验上下文摊在回调里，封装层的抽象反而成了障碍；POI 直接读 `Row`/`Cell`，报错信息的构造最直接。

**导入策略：全量校验，全成功才写库。** `ImportResult` 的 `committed` 字段是唯一真相：任何一行有错就整批拒绝，返回行号 + 原因（最多 200 条），一行不落。部分成功会让用户面对"到底导进去多少"的扯皮，不如不给。

**模板设计**：列提示写进**单元格批注（Cell Comment）**，不单独占一行。单独占行会被 `ExcelUtils.read` 当成数据行解析并报错——这是实际踩过的坑。改后模板 = 表头 + 1 行示例，示例数据可直接上传跑通闭环，也成了冒烟脚本的自测素材。

**期初库存额外三条保护**：只允许对"当前无库存"的仓库×物料建账；同一文件里同一仓库同一物料不得出现两次；成本单价不得为负。

**已知坑**：POI 的 `ClientAnchor` 不能复用——所有列共用一个 anchor 会被判定为同一单元格重复批注（`Multiple cell comments in one cell are not allowed`）。每列必须 `createHelper().createClientAnchor()` 新建。

---

### ADR-011：反核销不删单据，用状态位 + CAS 回退

**决策**：`POST /api/fin/settlements/{id}/reverse` 把收付款单置 `REVERSED`，并逐条回退 `fin_ar_ap` 的 `settled_amount` / `balance` / `status`。

**理由**：
- 删单据最省事，但"这笔 2850 的收款去哪了"就永远说不清。审计要的不是干净的表，是可解释的账。
- 反核销必须挡得住双击：用 `UPDATE ... WHERE id=? AND status='CONFIRMED'` 的 CAS 抢占，影响行数为 0 即说明已被处理。先查后改的写法存在 TOCTOU 窗口，两个线程会各退一次余额，账上凭空多出钱。
- 状态重算必须是三态：`settled=0 → OPEN`、`balance=0 → SETTLED`、否则 `PARTIAL`。不能只做减法，否则部分核销会被显示成未核销。

**配套**：核销方向也加了「往来账是否已红冲」校验（`5005`），关掉"给一笔作废账单收钱"的入口。

**代价**：反核销后原核销明细仍留在 `fin_settlement_item`，所有汇总查询都必须记得按 `status` 排除 `REVERSED`——这是每个新报表都要守的口径（`summaryByPartner` 与看板 SQL 已这么做）。

---

### ADR-012：库存调整单一单一方向，盘亏单价不可手填

**背景**：除期初建账外，系统没有合法的在库修正入口。盘点差异、报损、样品领用只能靠红冲业务单据绕道，而红冲的语义是"这张单没发生过"——货确实出去了，单据链路却断了。

**决策一：一张单只走一个方向**（`PROFIT` 只增 / `LOSS` 只减）。

库存唯一写入口 `changeStock` 的契约是 `BizType.direction != 0`，方向为 0 直接抛 `PARAM_ERROR`。这迫使调整单在两种做法里选一个：

1. 让 `changeStock` 支持方向混合的单据 → 需要改核心写入口，影响所有模块；
2. 让单据迁就写入口 → 一次盘点有盈有亏就开两张单。

**选 2**。数字上完全等价（同一盘点日两张单，汇总仍等于净差异），而核心写入口一行不动。原 `BizType.STOCK_ADJUST`（方向 0）因此被删除——它从加入的第一天起就跑不通，是个埋着的坑。

**决策二：盘亏单价禁止手工填写。**

- 盘盈的入账单价必须由人指定（缺省取物料 `purchase_price`）：盘盈商品无采购成本，单价只能由人判断。
- 盘亏过账时一律按当前移动加权均价结转，请求里传的价格被丢弃。允许手填盘亏单价，等于允许操作人随意调整本期损益——这是会计红线，不是产品偏好。

**红冲的成本处理同样不对称**：盘盈红冲按**当前均价**出库（货早在盘盈当天就混进库存统一计价了，按原入账价抽走会凭空制造成本差异）；盘亏红冲按**原结转成本**入账（否则这笔"退回"会在成本上白捡一次损益）。

**问题记录**：`confirm` 里先 CAS 把状态改成 `CONFIRMED`，再用 `updateById(adj)` 回写汇总字段——`adj` 是 CAS 之前读出来的对象，`status` 还是 `DRAFT`，于是刚过账的单据被写回草稿，重复确认也就拦不住了。冒烟第 14 节第一次运行就把它揪出来（`[FAIL] 盘盈单过账成功`）。正确做法是只 `set` 需要变化的字段：`total_qty`、`total_amount`。

---

### ADR-013：权限码随 JWT 下发，改授权需重新登录

**背景**：v1.2.0 之前只有 `ADMIN` 一个角色，`@PreAuthorize("hasRole('ADMIN')")` 硬编码在控制器上。这等于告诉用户"要么全权、要么别用"，实际业务里仓管不该能核销、采购不该能看应收。

**决策：登录时把权限码算好塞进 JWT 的 `perms` claim，每个请求由 `JwtAuthFilter` 解析成 authorities，不在请求链路查库。**

代价是明确的：管理员改了某个角色的授权，当事人必须退出重登才生效。这个代价换来的是一次请求零额外查询，以及过滤器逻辑不必再依赖数据库可用性。中小企业一个账套就几个人，授权不是高频操作，划算。但这不是"无代价"，所以：

- 角色权限页在保存成功后直接提示"相关人员需重新登录生效"；
- 升级说明里明确写"所有人都需要重新登录一次"；
- 老 token 里没有 `perms`，升级后调用写接口会 403——这是预期行为，不是 bug。

**超级管理员绕开角色关联**：`sys_user.is_admin = 1` 的用户登录时直接注入全量权限码。否则一旦有人把 ADMIN 角色的授权改坏（或误删 `sys_role_permission` 记录），就再没人能进系统把权限修回来。这是"配置系统必须留一个后门"的现实考虑。

**查询接口不设权限码**：只有写操作受 `@PreAuthorize` 控制，列表、详情、报表登录即可看。理由是中小企业里"看得到"和"改得了"是两件事，给查询也上权限码只会让配置成本翻倍而收益很低。真需要隔离数据行，那是租户或数据权限的范畴，不是权限码能解决的。

**问题记录**：验证 403 时一开始用 `POST /api/fin/settlements` 配空 body，结果返回 `400 请至少勾选一笔待核销单据`，看起来像"权限没生效"。实际是 **`@Valid` 参数校验发生在 `@PreAuthorize` 之前**——Spring MVC 的参数解析与校验在方法调用前完成，而方法安全的 AOP 拦截发生在方法被调用时。验证权限必须用无 body 的接口（例如 `DELETE /api/md/materials/{id}`），否则永远先撞上参数校验。

---

### ADR-014：批次不建余额表，余量由流水聚合

**背景**：需要回答"这批货还剩多少""这张出库单扣的是哪一批"。常规做法是建一张 `inv_batch_stock` 余额表，入库加、出库减。

**决策：不建批次余额表。批次余量 = `inv_txn` 按 (仓库, 物料, 批次号) 聚合。**

双写是这类系统最常见的账实不符来源：批次余额表和 `inv_stock` 是两份独立维护的余额，任何一次异常中断、任何一个人工修数，都可能让它们分开，接着就是无止境的核对工单。而库存只有一个真相（`inv_stock`），批次只是流水的**一个维度**——既然是维度，就该从流水里算，而不是再记一遍。

聚合查询靠两个索引撑住：`idx_txn_batch (tenant_id, material_id, batch_no)` 与 `idx_txn_batch_wh (tenant_id, warehouse_id, material_id, batch_no)`。中小企业单账套流水几十万行量级完全够用；真到千万级再上物化表，那时也已经知道该按什么维度物化了。

**只做追溯，不做批次计价。** 成本口径仍是物料的移动加权平均，批次不参与成本计算。批次级个别计价是另一个量级的功能，且有明确会计前提（先进先出？指定批次？），混进追溯能力里悄悄生效只会让账更难解释。

**校验分两层，出库多一层**：

- 入库：物料 `batch_managed = 1` 却没给批次号 → `PARAM_ERROR`；
- 出库：先过总库存校验，再单独核对该批次余量 → 不足抛 `2001`，提示语写"批次【X】在【Y】余量 Z，不足 N"。**总库存够不代表这一批够**，这两件事必须分开说，否则仓管会拿着"库存还有 200"去解释为什么发不出这 5 件。

**红冲按原批次回补**：入库红冲扣原批次、出库红冲冲回原批次。不做这一步，批次管理的物料红冲会因为"出库无批次号"直接失败，或者把货退回到一个凭空出现的空批次上。

**问题记录**：`V7__add_batch_reserved.sql` 与 `V7__add_batch_tracking.sql` 版本号撞车，Flyway 启动直接拒绝（`Found more than one migration with version 7`）。更阴的是：源码里删掉旧脚本后仍然报同样的错——`lite-erp-server/target/classes` 里残留着上一次编译的旧脚本，被打进了 jar。必须对 `lite-erp-server` 执行 `clean install` 才真正清掉。

---

### ADR-015：期初往来账只允许批量导入，不开手工建账入口

**背景**：PRD 6.3 写过一条红线——"台账只能由业务单据产生，不允许手工凭空建账"。这条红线保住了账的可靠性，但也挡住了新用户：账套刚建、库存刚盘点完，历史上一百多笔没收的货款进不来，系统就只能从零开始记账，等于逼用户两套账并行。

**决策：开一个受控的口子——期初导入，但不做手工建账。**

- 只提供 Excel 批量导入（`POST /api/fin/arap/opening-import`），不提供"新建一笔应收"的接口和按钮
- 导入的台账 `source_type = 'OPENING'`，与业务单据产生的账在数据层就能区分
- 全量校验、任一行出错整批拒绝并返回行号，跟主数据导入同一套口径
- 整次导入本身写审计日志，回答"谁在什么时候导入了哪些期初"

**为什么不做手工建账**：一旦有"新建一笔应收"的按钮，这条红线就从结构约束降级成口头约定，实际使用中必然演变成随意调整余额的工具。批量导入的摩擦恰到好处——它足够让人认真准备数据，又不至于让人一笔一笔试。

**账龄**按 `fin_ar_ap.due_date` 计算（该列 V1 就有，此前没有用起来），业务单据按账期自动生成到期日，期初导入的到期日由 Excel 指定。四档 30/60/90/90+，不做可配置区间——真要做账龄分析的用户有自己的报表工具。

---

## 四、数据模型

### 4.1 分域表清单（28 张）

| 域 | 表 | 说明 |
| --- | --- | --- |
| 系统 | `sys_tenant` `sys_user` `sys_role` `sys_user_role` `sys_permission` `sys_role_permission` `sys_seq` `sys_audit_log` | 账号全局唯一（登录不区分租户）；`sys_permission` 存权限码字典，`sys_role_permission` 存角色授权 |
| 主数据 | `md_material` `md_customer` `md_supplier` `md_warehouse` `md_unit` | `(tenant_id, code)` 唯一；`md_material.batch_managed` 控制是否启用批次 |
| 库存 | `inv_stock` `inv_txn` `inv_adjustment` `inv_adjustment_item` | `(tenant_id, warehouse_id, material_id)` 唯一；调整单台账 → 明细；批次号落在流水与各明细表 |
| 往来 | `fin_ar_ap` `fin_settlement` `fin_settlement_item` | 台账 → 核销明细 |
| 采购 | `pur_order` `pur_order_item` `pur_receipt` `pur_receipt_item` | 订单行记 `received_qty` 防超收 |
| 销售 | `sal_order` `sal_order_item` `sal_shipment` `sal_shipment_item` | 订单行记 `shipped_qty` 防超发 |

### 4.2 通用字段约定

每张业务表都有：

```
id bigint PK          -- 雪花 ID，分布式友好、不暴露业务量
tenant_id bigint      -- 租户隔离，SQL 层自动注入
created_at / updated_at
created_by / updated_by
deleted tinyint       -- 逻辑删除，单据永不物理删
```

### 4.3 核心关系

```
md_material ─┐
md_warehouse ┴─→ inv_stock ──→ inv_txn（流水）
                   ↑
pur_order ─→ pur_order_item ─→ pur_receipt ─→ pur_receipt_item
                                              ↓（确认时）
                                        inv_txn + fin_ar_ap(AP)

sal_order ─→ sal_order_item ─→ sal_shipment ─→ sal_shipment_item
                                              ↓（确认时）
                                        inv_txn + fin_ar_ap(AR)

fin_ar_ap ─→ fin_settlement_item ←─ fin_settlement
```

**关键：`fin_ar_ap.source_id + source_type` 建立"账 → 单"的反向追溯链。**

---

## 五、关键流程

### 5.1 采购入库（跨三域的一次事务）

```
POST /api/pur/receipts/{id}/confirm
  │
  ├─ 1. 校验：单据存在 + 状态 DRAFT + 有明细
  │
  ├─ 2. for each item:
  │     ├─ 锁 pur_order_item（select for update）
  │     ├─ 校验 received_qty + qty <= order_qty（防超收）
  │     ├─ 回写 received_qty
  │     ├─ InventoryService.changeStock(PUR_RECEIPT, +qty, price)
  │     │     └─ 锁 inv_stock → 重算均价 → 写 inv_txn
  │     └─ 累加金额
  │
  ├─ 3. ArApService.create(AP, 供应商, 来源=入库单, 金额)
  │
  ├─ 4. 单据置 CONFIRMED + confirmed_at
  │
  └─ 5. refreshOrderStatus：全部入库则订单置 CLOSED
```

任一步失败 → 整体回滚，不产生"库存加了但应付没加"的中间态。

### 5.2 销售出库

与采购镜像，差异点：
- 出库前校验 `after >= 0`，不足则抛 `STOCK_NOT_ENOUGH`（含物料名、仓库、现有量、缺口）。
- 出库成本由 `changeStock` 返回，回写 `sal_shipment_item.cost_amount`，用于毛利分析。

### 5.3 收款核销

```
POST /api/fin/settlements
  ├─ 校验：收款→只能客户 AR；付款→只能供应商 AP
  ├─ 生成结算单 + 汇总金额
  └─ for each 核销明细:
        ├─ 锁 fin_ar_ap（select for update）
        ├─ 校验：同类型 + 未结清 + 核销额 <= balance
        ├─ settled_amount += amount；balance = amount - settled
        ├─ 状态推导：balance=0 → SETTLED，否则 PARTIAL
        └─ 写 fin_settlement_item
```

**反核销**：`POST /api/fin/settlements/{id}/reverse` 逐条回退这些字段（见 ADR-011）。它与红冲构成纠错闭环——红冲要求"往来账未核销"，已核销时先反核销，再红冲。

### 5.4 单据红冲（采购入库 / 销售出库）

```
POST /api/pur/receipts/{id}/reverse?reason=录错了
  ├─ 锁单据行，校验 status == CONFIRMED（否则 6001 / 6002）
  ├─ 先冲往来账：ArApService.reverseBySource("PUR_RECEIPT", id)
  │     ├─ 锁 fin_ar_ap
  │     ├─ 若 settled_amount > 0 → 抛 5002（提示先反核销，带单号与已核销额）
  │     └─ status = REVERSED，balance = 0，原 amount 保留
  ├─ 反向库存流水（BizType = PUR_RECEIPT_REVERSE，方向 -1）
  │     └─ 采购红冲按当前均价出库；销售红冲按 item.costAmount/qty（4 位）回补
  ├─ 回退订单 received_qty / shipped_qty，必要时回滚订单状态
  └─ 单据写 status = REVERSED + reversed_at + reverse_reason
```

**顺序不能反**：先冲往来账再动库存。如果先出库存、后冲账失败回滚，事务虽能兜住，但把"最容易失败的一步"放最前面，能让错误在还没发生副作用时就暴露。

### 5.5 Excel 批量导入

```
POST /api/md/materials/import  (multipart: file)
  ├─ 校验扩展名 .xlsx
  ├─ ExcelUtils.read → List<ExcelRow>（rowNo 从 2 起，cells 按表头取值）
  ├─ for each 行: buildFromRow(row) → 逐行校验（必填/数字/状态/外键是否存在）
  │     └─ 任何异常 → RowError(rowNo, message)，继续解析不中断
  ├─ errors 非空 → ImportResult.rejected(total, errors)，不写库
  └─ 全部通过 → saveBatch(entities, 200) 后返回 committed = true
```

前端 `before-upload` 返回 `false` 阻止 el-upload 自带上传，改由 `uploadFile()` 走统一 axios 实例，这样 token 注入和错误提示与其他接口一致。

### 5.6 库存调整（盘盈 / 盘亏）

```
POST /api/inv/adjustments        # 建草稿，不动库存
  ├─ adjustType ∈ {PROFIT, LOSS}，reason 必填（说不清原因的调整就是账外账）
  ├─ 同一物料在一张单里只能出现一次
  ├─ PROFIT：单价缺失则取物料参考进价，仍缺失直接拒绝
  └─ LOSS：请求里的 price 被丢弃，置 null 待过账回填

POST /api/inv/adjustments/{id}/confirm
  ├─ CAS: UPDATE ... SET status='CONFIRMED' WHERE id=? AND status='DRAFT'
  ├─ for each 明细: changeStock(
  │      bizType = PROFIT ? STOCK_ADJUST_IN : STOCK_ADJUST_OUT,
  │      unitCost = PROFIT ? 单价的入账价 : null   ← 盘亏由 changeStock 按均价算)
  ├─ 回填 price / amount（盘亏的 price 就是这一刻的均价）
  └─ 只回写 total_qty / total_amount（不可 updateById 整对象，见 ADR-012）

POST /api/inv/adjustments/{id}/cancel    # 仅 DRAFT → CANCELLED
POST /api/inv/adjustments/{id}/reverse   # 仅 CONFIRMED → REVERSED，反向动一次库存
```

**为什么盘亏要过两次校验**：草稿阶段不碰库存，所以"盘亏 999999 件"能建成草稿；真正的 `2001 库存不足` 在过账时才由 `changeStock` 抛出，整个事务回滚，单据留在 `DRAFT`。这样建单不受当时库存快照限制，过账时以真实库存为准。

---

## 六、API 规范

### 6.1 统一响应

```json
{ "code": 0, "msg": "ok", "data": { } }
```

- `code = 0` 成功；非 0 为业务码。
- HTTP 状态码只表达传输层语义（401/403 由 Spring Security 返回）。
- 错误码分段：`1xxx` 主数据 / `2xxx` 库存 / `3xxx` 采购 / `4xxx` 销售 / `5xxx` 财务 / `9xxx` 系统。

### 6.2 分页约定

请求：`?page=1&size=20&keyword=xxx`
响应：`{ total, page, size, records: [] }`

`size` 上限 500，防止全表拉取拖垮服务。

### 6.3 接口清单（节选）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/login` | 登录，返回 JWT |
| GET | `/api/auth/me` | 当前用户与租户 |
| GET/POST | `/api/md/{materials\|customers\|suppliers\|warehouses\|units}` | 主数据 CRUD（同构） |
| GET | `/api/pur/orders` `.../orders/{id}` | 采购订单列表 / 详情 |
| POST | `/api/pur/orders/{id}/confirm` | 确认订单 |
| POST | `/api/pur/receipts/{id}/confirm` | 确认入库（联动库存+应付） |
| POST | `/api/pur/receipts/{id}/reverse?reason=` | 红冲入库（反向流水+作废应付） |
| POST | `/api/sal/shipments/{id}/confirm` | 确认出库（联动库存+应收） |
| POST | `/api/sal/shipments/{id}/reverse?reason=` | 红冲出库（按原成本回补库存+作废应收） |
| GET | `/api/inv/stocks` `.../txns` `.../stocks/warning` `.../summary` | 库存查询 |
| GET/POST | `/api/inv/adjustments` `.../adjustments/{id}` | 库存调整单列表 / 详情 / 新建 |
| POST | `/api/inv/adjustments/{id}/confirm` `.../cancel` `.../reverse?reason=` | 调整单过账 / 作废 / 红冲 |
| POST | `/api/md/{materials\|customers\|suppliers\|warehouses\|units}/import` | Excel 批量导入（multipart，字段 `file`） |
| GET | `/api/md/{...}/import-template` | 下载导入模板（.xlsx） |
| POST | `/api/inv/stocks/import` `GET .../import-template` | 期初建账导入 / 模板 |
| GET | `/api/fin/arap` `.../arap/summary` `.../arap/open` | 往来账 |
| GET | `/api/fin/arap/aging?type=AR\|AP` | 账龄分析（30/60/90/90+ 四档） |
| POST/GET | `/api/fin/arap/opening-import` `.../opening-template?type=AR\|AP` | 期初应收应付导入 / 模板（`fin:opening`） |
| GET | `/api/system/audit` | 审计日志分页（`sys:audit`） |
| POST | `/api/fin/settlements` | 收付款核销 |
| POST | `/api/fin/settlements/{id}/reverse?reason=` | 反核销（撤销核销，回退往来账余额） |
| GET | `/api/inv/batches?materialId=&warehouseId=&keyword=` | 批次余量清单（流水聚合，仅返回余量≠0） |
| GET | `/api/system/users` `POST /api/system/users` | 用户管理（`sys:user`） |
| GET | `/api/system/roles` | 角色列表（`sys:role`） |
| GET | `/api/system/roles/permissions` | 权限码字典 |
| GET/PUT | `/api/system/roles/{id}/permissions` | 读 / 覆盖式保存角色授权 |

完整接口文档：启动后访问 `/doc.html`（Knife4j）。

---

## 七、安全设计

| 层面 | 措施 |
| --- | --- |
| 认证 | JWT（HS384），12 小时有效期，密钥从配置读取，长度不足自动补足 32 字节 |
| 授权 | 接口级 `@PreAuthorize`，权限码随 JWT 下发（claim `perms`），`JwtAuthFilter` 展开成 authorities |
| 传输 | 生产强制 HTTPS（Nginx 终结 TLS） |
| 密码 | BCrypt，初始化密码可通过 `LITEERP_ADMIN_PASSWORD` 环境变量覆盖 |
| 租户 | SQL 层拦截，`TenantContext` 请求结束清理 |
| 注入 | MyBatis `#{}` 参数化；`QueryWrapper` 的列名均为代码常量，不接受外部输入 |
| 越权 | 所有按 id 的操作先 `selectById`（自动带租户条件），跨租户 id 查不到即 404 |
| 审计 | 写操作记录人、时间、IP、URI、耗时、结果 |
| 日志 | 不打印密码、token、`AppSecret` |

**已知风险**：JWT 无服务端黑名单，登出靠前端丢弃 token。缓解：短有效期 + 后续引入 Redis 黑名单（可选组件）。

**权限码的两个已知限制**：改授权后当事人需重新登录才生效；老 token 里没有 `perms` claim，升级后调用写接口一律 403。详见 ADR-013。

---

## 八、并发与一致性

| 场景 | 风险 | 方案 |
| --- | --- | --- |
| 两人同时入库同一物料 | 库存覆盖丢失 | `select ... for update` 锁行 |
| 首次建库存记录并发 | 插入冲突 | 唯一索引 + `DuplicateKeyException` 兜底重查 |
| 同一入库单被重复点确认 | 重复入库 | 状态机 + 事务：第二次读到 CONFIRMED 直接抛错 |
| 同一单据被重复红冲 | 库存冲两次 | 状态机 `CONFIRMED → REVERSED`，第二次抛 `DOC_ALREADY_REVERSED(6002)` |
| 红冲时往来账已核销 | 账冲了钱还在 | 先锁 `fin_ar_ap` 校验余额=原额，否则抛 5002 并提示先反核销 |
| 超量入库 | 订单执行数溢出 | 锁订单行 + `received_qty + qty <= qty` 校验 |
| 同一应收被两笔收款同时核销 | 超额核销 | 锁 `fin_ar_ap` 行 + 余额校验 |

**为什么不加乐观锁版本号**：所有冲突点都已用行锁串行化，乐观锁只会增加重试逻辑；中小企业并发度下，行锁等待时间在毫秒级。

---

## 九、性能与容量

| 指标 | 目标 | 依据 |
| --- | --- | --- |
| 列表查询 P95 | < 300ms | 5 万 SKU / 10 万单据，索引覆盖 |
| 入库确认 P95 | < 500ms（20 行明细） | 40 次 DB 往返 |
| 单机承载 | 50 租户 / 日 5000 单据 | 压测基线（待补） |

**索引策略**：
- 高频过滤列建复合索引，且 `tenant_id` 永远在最左（`idx_txn_material(tenant_id, material_id, created_at)`）。
- 唯一索引承担业务约束（编码唯一、库存唯一），不靠应用层查重。

**容量规划**：单表 1000 万行内不分区；超过后按 `tenant_id` 哈希分库（预留，不做提前优化）。

---

## 十、扩展点设计

### 10.1 已实现：SPI 插件

`lite-erp-common` 里的 `com.liteerp.common.plugin` 是唯一允许业务模块向外部"广播"的通道：

```java
public interface ErpPlugin {
    String name();
    default void onDocumentConfirmed(DocumentEvent event) {}
    default void onDocumentReversed(DocumentEvent event) {}
    default void onPolicyBreached(PolicyEvent event) {}
}

public final class DocumentEvent {
    // bizType / docNo / docId / tenantId / totalAmount / confirmedAt
}
```

采购入库、销售出库、调拨、采购退货、销售退货在 `confirm` 末尾调用 `PluginRegistry.publishConfirmed(event)`。插件实现声明为 Spring Bean 即被自动收集，`GET /api/system/plugins` 列出已加载插件名。

约束：**事件只在事务提交后消费**，插件抛异常不得回滚主业务（当前实现为捕获后记日志）。这条约束的意思是：插件是"通知"，不是"业务校验"，校验请写在 Service 里。

`PolicyEvent` 只在规则**被放行**时发：信用超额、报价低于限价，管理员用 `sal:credit-override` / `sal:price-override` 放过去的那一下。拦截不需要通知，放行才需要——那是有人做了决定，外部审批流应当留痕。

### 10.2 已预留

| 扩展点 | 现状 | 演进 |
| --- | --- | --- |
| 成本算法 | 硬编码移动加权 | 抽出 `CostCalculator` 接口，可插 FIFO |
| 单据号规则 | 前缀+日期+流水 | 抽 `DocNoStrategy`，支持自定义规则 |
| 通知渠道 | 插件 SPI 已开，无内置实现 | 企微/钉钉机器人插件 |
| 导出格式 | Excel（POI） | 插件增加 PDF / 对接金蝶用友 |

### 10.3 新增 ADR

#### ADR-016：退货走独立单据，不回改原入库/出库单

采购退货、销售退货各有自己的单据与明细表，原入库/出库单只回写 `returned_qty` 一个累计值。

原因：退货有独立的业务日期、审批时点和单据号，并入原单会让"这张入库单现在到底是什么状态"变得说不清。代价是需要 `returned_qty` 做防超退（校验 `已退 + 本次 <= 入库数量`），这个代价换来的是历史可复盘。

#### ADR-017：调拨用"出库成本倒推单价"保证金额守恒

调拨分两条库存流水（调出负数、调入正数），调入单价 = 调出金额 ÷ 调出数量，而不是重新按移动加权算。

原因：同一物料在两个仓的历史均价可能不同，若调入时重算均价，总库存金额会在调拨的一瞬间凭空增减。倒推单价保证"调拨前后总金额不变"，这是调拨唯一必须守住的恒等式。

#### ADR-018：价税在单据上拆分，不在报表里算

采购入库/销售出库确认时就把 `amount_ex_tax`、`tax_amount` 落库，传给往来台账的也是拆分后的三个数。

原因：税率会变、物料税率不同、还有零税率与免税。若在报表里用"当前税率"反算历史单据的税额，跨税率调整期就会算错。落库是笨办法，也是唯一不会错的办法。

#### ADR-019：发票与单据是多对多勾稽，不做"发票即凭证"

`fin_invoice_link` 允许一张发票勾多张单据、一张单据被多张发票勾，勾稽金额双向校验（不超发票余额、不超单据余额）。

原因：现实里一张专票常对应多张入库单，也常有分次开票。一对一模型会在第一个客户身上就崩。明确不做的是"发票驱动生成凭证"——那需要总账，超出本系统边界。

#### ADR-020：批次余量不建表，效期从入库明细推算

延续 ADR-014：批次余量仍由 `inv_txn` 实时聚合。V9 把生产日期/到期日放在 `pur_receipt_item`，入库确认时传给 `inv_txn.production_date / expiry_date`。

原因：到期日属于"这批货的事实"，应该在入库那一刻固定下来，而不是每次查询按物料当前保质期重算——否则改了物料保质期，历史批次的到期日会跟着变，预警就不再可信。

---

#### ADR-021：多单位只在录入入口折算，库存只认主单位

`md_material.unit_*` 永远是库存主单位，`inv_stock` / `inv_txn` / 成本 / 报表全部只用它。副单位（吨、桶、箱）与换算率 `aux_rate` 只服务于录入：单据行保存了 `input_unit / input_qty / input_rate`，落库时把数量和单价折算成主单位。

原因：如果把换算率乘遍全系统，每条库存流水都可能带着不同单位，期末一定会有人问"这 3 到底是 3 吨还是 3 公斤"。折算点越少，账越不可能错位。反向代价是打印时要同时显示"2 吨"和"2000 公斤"，这个代价换来的是所有历史报表口径统一，值得。

副单位只在采购订单、采购入库、销售订单、销售出库四处生效；退货、调拨、盘点一律按主单位，因为它们本来就该在"同一批货"上做加减。

#### ADR-022：方言相关的 DDL 用 Java 迁移

V11 要把 `uk_user_username`（全局唯一）改成 `(tenant_id, username)` 租户内唯一。删索引的语法 H2 与 MySQL 不通用：H2 是 `drop index if exists x`，MySQL 必须 `drop index x on t` 且没有 `IF EXISTS`。写在 SQL 迁移里，换一个库就炸。

所以 V11 写成 `BaseJavaMigration`，在 `migrate()` 里按 `DatabaseMetaData.getDatabaseProductName()` 分支。这是本项目唯一的 Java 迁移，其余一律 SQL——能用 SQL 表达的就别写 Java。

#### ADR-023：用户名唯一性限定在租户内

V1 的 `create unique index uk_user_username on sys_user (username)` 单租户时代没问题，多租户下是真 bug：第二个租户想用 `admin` 就建号失败。跨租户隔离测试把它抓了出来（`TenantIsolationTest`），V11 修正为 `(tenant_id, username)`，登录查询也按用户名取第一条即可，因为租户内已经唯一。

> **v1.5.1 补注**：上面最后半句是错的。改成租户内唯一之后，"按用户名取第一条"在多账套里会随机命中，等于可能登进别人的账套。登录已改为支持 `tenantCode` 精确匹配，同名账号必须指定账套（见 ADR-024）。

---

#### ADR-024：超出 JS 安全范围的 Long 输出为字符串；登录必须能定位到账套

**问题一：主键精度。** 主键用雪花算法，19 位（约 2.1e18）；浏览器 `Number.MAX_SAFE_INTEGER` 只有 9007199254740991（16 位）。按 JSON number 下发时，`JSON.parse` 会静默改写末位，前端拿错误的 id 去改/删必然落空；单据类接口更危险——`saveOrUpdate` 查不到就 insert，等于凭空复制一条单。

**做法**：注册 Jackson 序列化器，`Long` 超过 ±2^53-1 才输出字符串，其余（分页 `total`、`expiresIn` 等）保持数字——全转字符串会破坏 `el-pagination` 这类要参与计算的字段。前端不做任何 `Number(id)` 转换，id 全程当不透明字符串回传。

**问题二：登录定位。** 用户名改成租户内唯一后，`username` 不再能唯一确定一个人。登录接口新增可选 `tenantCode`：给了就按 `sys_user join sys_tenant` 精确匹配；没给则要求该用户名全局唯一，命中多个直接拒绝并提示补账套，**绝不"挑一条"**。错误提示与"账号或密码错误"保持一致，避免通过提示探测账号是否存在。

**代价**：前端所有 id 字段从 number 变 string，旧前端配新后端会出现"编辑保存无效"，故要求前后端同版本升级（CHANGELOG 已注明）。

**替代方案与否决理由**：改数据库主键为自增（避开 2^53）——需要改全表、丢分布式友好性，且历史数据迁移风险高；统一加 `@JsonSerialize(ToStringSerializer.class)` 到每个 id 字段——漏一个就复发，靠人记不如靠全局规则。

---

#### ADR-025：备份交给数据库自己，恢复交给脚本；traceId 走三处

**背景**：审查指出"备份/恢复没进产品"和"可观测性几乎为零"。这两件事的共同点是——文档写了不算数，必须有一条命令能跑通。

**备份**：不自己拼 `SELECT * INTO OUTFILE`，而是：
- H2 用数据库自带的 `BACKUP TO`（单条 SQL，MVStore 保证一致性，不必停服）；内存库不支持时退化为 `SCRIPT TO`（逻辑备份），扩展名跟着内容走
- MySQL 直接调 `mysqldump --single-transaction`；宿主机没装就报错。**宁可不备份成功，也不给一个看起来成功但内容不完整的包**
- 外层再包一层 zip，附 `manifest.json`（结构版本 + 关键表行数），恢复后靠行数比对"数据到底回来没有"

**恢复**：不做在线恢复。H2 文件库被进程占着时覆盖，要么失败，要么被进程内存里的旧页写回去，恢复成一半是最坏结果。脚本先探测端口，占用即拒绝；旧库改名保留而非删除。

**可观测性**：`traceId` 同时写 MDC、写 `TraceContext`（`lite-erp-common` 不依赖日志实现）、写响应头；`Result.ok/fail` 自动带上，安全过滤器在 MVC 之外所以手工拼 JSON 时也带上。指标端点交给 actuator，但 `/actuator/**` 限定 `ROLE_ADMIN`——`http.server.requests` 里能看出接口结构与流量。

**代价**：H2 的 `BACKUP TO` 是大文件直写，大库时接口会占一个请求线程（已放宽前端下载超时到 10 分钟）；`traceId` 只覆盖单进程，没接 OpenTelemetry，因为"一个 jar 跑起来"是产品前提，不能为了链路追踪引入一整套 collector。

---

#### ADR-026：最低售价与信用额度在服务层校验，按权限码放行，不引入流程引擎

**背景**：审查发现 `creditLimit` 仅在主数据读写处出现，未参与订单校验；销售订单的保存与确认两个环节都没有比对最低售价与客户额度。

**决策**：

- **最低售价拦在保存**（`SalesOrderService.save`），**信用额度拦在确认**（`confirm`）。区分两个时点是为了配合报价流程：草稿会被反复修改，此时拦截会让销售无法先改单再谈价；确认代表对外承诺，额度占用从这一刻开始计算。
- 占用额 = 该客户 **未结应收余额之和**（`fin_ar_ap` 中 `type='AR'` 且 `balance>0`），不另建"信用占用表"。台账已经是唯一事实，多一张汇总表就多一个对不上的机会。
- 越线用**权限码**放行（`sal:price-override` / `sal:credit-override`），越线动作本身不进审批链。审批流引擎（`lite-erp-workflow`）负责的是单据确认，两者不叠加：中小企业要的是"找经理点一下"，不是"配一条 BPMN"。
- 审批链的节点解析不到人时回落管理员；账套只有一名管理员、且他就是申请人时，单据**直接确认**并提示去配审批人，而不是报错把第一张单据卡死。
- 额度/限价为 0 或空 → 不设限。升级后老单据不会被新规则回算，避免"装完新版本一堆历史订单变成违规"。
- 最低价按**主单位口径**比较，因为单位是录入变量，限价是经营策略，不能混在一起。

**代价**：确认时才拦意味着草稿可积累多张超额订单，需要人工跟进待确认列表；放行是"一次一单"，没有"这个客户长期放宽"的配置，只能改额度。两处都写进 ADR 而不是做成可配置，是因为还没遇到第二个真实需求——先别猜。

---

#### ADR-027：库龄按 FIFO 反推、不建库龄表；趋势图使用内联 SVG、不引入图表库

**背景**：库存周转只回答一年转几次，无法说明某批货已积压多久；周转 3 次也可能存在积压两年的尾货。报表页此前只有四张数字表，没有走势图。

**决策**：

- **库龄不建表**。`inv_txn` 已经是全量流水，按 物料+仓库 分组、按入库日升序做一次先进先出摊销：出库先吃掉最早的批次，剩下的余量按各自入库日落进 0-30 / 31-60 / 61-90 / 90+ 四档。多一张"库龄快照表"就多一个和流水对不上的地方，而库龄恰恰是最容易被质疑的数字。
- **入库日取业务日期，不取写入时间**。`inv_txn` 没有 `biz_date` 列，这里 `left join pur_receipt` 取 `receipt_date`，期初/调整/调拨没有业务日期再退回 `created_at`。理由是补录上月的入库单很常见，如果按"点保存那天"算，库龄会被系统性低估——这恰好是库龄报表唯一的价值。
- **金额按当前移动平均成本计价**。不追求"历史成本还原"（那需要逐批成本层，等于把移动平均改成移动加权批次法，是另一个产品级的改动）。代价是成本变动大时金额不完全等于当年的买入价；收益是四档金额之和恒等于 `inv_stock` 金额，报表可以直接拿去对账。这个取舍写进接口说明，不藏着。
- **账实不符要明说**。历史期初没有流水时，`sum(stock.qty)` 会大于 FIFO 剩余量。差额不悄悄丢掉，而是归入 90 天以上并在响应里返回 `unmatchedQty`，界面出红条提示核对期初，避免报表少算一块库存而无法察觉。
- **趋势图使用内联 SVG**。两个系列、六个月的数据量下，引入 ECharts（约 300KB）会抵消首屏优化收益。月份骨架在服务端预生成，无业务月份补 0，避免折线跨月连接。

**代价**：库龄是"算出来的"而不是"存下来的"，物料与流水变多后每次打开报表要全量扫 `inv_txn`。中小企业量级（十万级流水）在毫秒到百毫秒之间，可接受；真到千万级再谈按物料分页或物化视图，现在做等于提前优化。

---

#### ADR-028：经营日报用文本推送、定时任务跑在单体进程内

**背景**：报表做得再全，也没有老板每天登录后台看。经营数字必须主动推到已经在用的群里（企业微信、钉钉、飞书），而不是等人来开网页。

**决策**：

- **推文本，不推图片或网页链接**。群里一眼读完"昨天卖了多少、赚多少、欠多少"；图片要点开，链接要登录，都会让推送变成噪音。
- **渠道按 webhook 域名自动识别**，另外允许显式指定。识别不出来的地址按通用 `{"text": "..."}` 发送，接自建网关时不用改代码。
- **配置落在 `sys_setting`，按租户隔离**。同一套系统服务多个客户时，每个账套推自己的数字，互不串台。
- **定时任务随单体进程启动**，遍历开启了推送的租户，逐个写入 `TenantContext` 再取数。任务没有登录上下文，不显式设置租户就会全部落到租户 0 上。
- **失败只记日志、不重试**。凌晨重试会把群打爆，验证配置由设置页的"发送测试"负责。
- **多实例部署需自行选主**。当前定位是单机单进程；如果以后跑两台，必须关闭其中一台的 `liteerp.digest.cron`（设为 `-`）或加分布式锁，否则会重复推送。这条写在这里，不等到出事再说。

**代价**：日报内容依赖报表口径，口径改了日报跟着变；因此日报正文末尾固定带上"数据口径"一行，避免群里传播时被误读。

---

## 十一、工程规范

| 项 | 约定 |
| --- | --- |
| 包结构 | `com.liteerp.{module}.{entity\|mapper\|service\|controller\|dto}` |
| 分层 | Controller 只做参数校验与转换；业务规则在 Service；禁止 Controller 直接调 Mapper |
| 事务 | `@Transactional(rollbackFor = Exception.class)` 标在 Service 的写方法 |
| 金额 | `BigDecimal`，`scale` 显式指定（金额 2 位，成本 4 位） |
| 异常 | 可预期失败抛 `BizException`，禁止 `return Result.fail()` 穿透业务层 |
| 注释 | 解释"为什么这么做"，不复述代码"做了什么" |
| 迁移 | 一律 Flyway `V{n}__xxx.sql`，禁止口头 DDL、禁止启动时自动建表；方言相关 DDL 才允许写 Java 迁移 |

---

## 十二、已知限制与技术债

| 项 | 影响 | 计划 |
| --- | --- | --- |
| 无总账/凭证 | 不满足需要出财务报表的客户 | 提供导出接口对接专业财务软件 |
| 红冲不生成红字单据 | 原单冻结，重做业务需新开单 | 设计如此（ADR-009），符合审计直觉 |
| 序列号只有批次粒度 | 逐件（单台/单件）追溯做不到，只能追到批 | 真需要时在批次之上加 `serial_no`，同一套聚合口径 |
| 批次不做计价 | 无法回答"这一批的成本是多少" | 设计如此（ADR-014），成本仍是移动加权平均 |
| 改权限需重登 | 管理员改完授权，当事人不退出不生效 | 设计如此（ADR-013），页面已提示 |
| 打印只有三种单据 | 采购入库单、销售出库单、对账单；订单与调整单未做模板 | 按需补 `PrintDoc.vue` 的 loader 分支 |
| 语言包只覆盖通用词 | 菜单/动作/状态/指标可切中英，行业术语仍为中文 | 设计如此：半翻译比不翻译更误导人 |
| 移动端不做录单 | `/m` 可查库存与临期、也能确认收货/发货草稿，但不能新建或修改单据；窄屏访问后台地址由路由守卫统一送到这里 | 录单需要离线队列与扫码枪适配，单独立项 |
| 无附件上传 | 单据不能挂图片/PDF（如签收单、发票影像） | 需对象存储，按客户环境选 MinIO/OSS |
| 单据审批只有一条默认流程 | 审批流引擎已具备（`lite-erp-workflow`：提交/审批/驳回/快照/提醒），但分流条件只有"金额 ≥ 阈值转审批"一种 | 条件 DSL 留到 v2，现在按金额分级足够 |
| 导入只收 .xlsx | 不支持 .xls / CSV，单文件上限 5000 行 | 按需扩展 `ExcelUtils.read` 入参 |
| 期初建账不可二次导入 | 已有库存的仓库×物料被拒绝 | 走"库存调整单"（v1.2.0 已提供） |
| 期初往来导入不做跨批去重 | 同一份 Excel 导两次，会得到双份期初挂账（文件内重复会被拦，已入库的记录不查） | v1.3.1 加"已有 N 笔期初挂账，确认追加导入"的显式确认 |
| JWT 无黑名单 | 登出后 token 在有效期内仍可用 | 可选 Redis 模块 |
| 审计表无归档 | 长期运行会膨胀 | 按季度归档到冷表 |
| 前端首屏 101 KB gzip | 已按需引入 Element Plus，仍可继续压 | 图表与打印页改动态 `import()` |

---

## 十三、验证方式

```bash
# 编译
mvn clean install -DskipTests

# 启动（H2）
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=dev

# 端到端验证（24 步，可重复执行；纯标准库，跨平台）
python3 scripts/smoke_test.py --base-url http://localhost:8080

# 前端
cd lite-erp-web && npm install && npm run dev
```

端到端脚本覆盖：登录鉴权、主数据、采购订单流转、分批入库、库存与成本、应付生成、销售出库、成本结转、应收生成、收款核销、流水回放、超卖拦截、Excel 批量导入与模板下载、采购/销售单据红冲（含已核销拦截与重复红冲拦截）、反核销及其后红冲闭环。

界面另有一套三端自测（`scripts/ui-smoke/`，Playwright 驱动本机 Edge）：桌面两套断言、关键流程回归、29 个路由 × 1440/1024/390 三档宽度扫查、移动端 390×844 触摸视口、窄屏守卫。它只在本机跑、不进 CI——断言依赖一个被人工操作过的 dev 库。最近一轮它发现两处构建期看不出来的问题：报表页调了挂在别的 api 模块上的方法（`Promise.all` 整组 reject，页面只是"看起来空"），以及 390 宽访问后台路由横向溢出 364px（现由路由守卫回落到 `/m`）。