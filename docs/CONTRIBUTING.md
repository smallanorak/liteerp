# 贡献指南

项目依赖使用者反馈与社区贡献持续维护。以下为参与贡献前需遵循的规则与约束。

---

## 一、核心约束（五条）

提交前须确认符合以下约束；违反其中任一条均不予合并，与功能价值无关。

| # | 红线 | 原因 |
| --- | --- | --- |
| 1 | 库存变动只能走 `InventoryService.changeStock()` | 一旦出现第二个写入口，账实不符将无法排查 |
| 2 | 租户隔离不得绕过。新增 `JdbcTemplate`/原生 SQL 必须手写 `tenant_id` | 漏一次就是跨租户数据泄露 |
| 3 | 已确认（CONFIRMED）单据不得允许编辑 | 改了单子库存不跟着改，是 ERP 最经典的事故 |
| 4 | 金额与成本一律 `BigDecimal`，禁止 `double`/`float` | 浮点误差在财务上是不可接受的 |
| 5 | 表结构变更只能新增 Flyway 脚本，不得修改已发布的 `V*.sql` | 修改会导致老库升级 checksum 失败 |

---

## 二、开发环境

```bash
git clone <repo-url> && cd liteerp
mvn clean install -DskipTests          # 后端 9 个模块
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=dev

cd lite-erp-web
npm install --registry=https://registry.npmmirror.com
npm run dev                            # http://localhost:5173
```

`dev` profile 用 H2 内存库，重启即重置，可以随便造数据。首次启动自动建管理员账号，口令见 `AdminInitializer`，只在本机用。

---

## 三、代码规范

### 3.1 分层与依赖

```
Controller  →  Service  →  Mapper  →  DB
```

- Controller 只做参数校验和 DTO 转换，**不写业务判断**。
- Controller 不得直接调 Mapper。
- 跨模块只能调对方 Service，不得调对方 Mapper，更不得直接操作对方表。
- 模块依赖必须单向（`purchase/sales → inventory/finance → masterdata → framework → common`），反向依赖会被 Maven 循环检测拦住。

### 3.2 命名与包结构

```
com.liteerp.{module}
  ├── controller/     XxxController
  ├── service/        XxxService（接口与实现可合一，不强行拆）
  ├── mapper/         XxxMapper
  ├── entity/         Xxx（对应表）
  └── dto/            XxxRequest / XxxVO / XxxDetail
```

- 表名：`{域前缀}_{业务名}`，域前缀 `sys/md/inv/fin/pur/sal`。
- 字段：`snake_case`，Java 侧 `camelCase`，由 MyBatis-Plus 自动映射。
- 布尔字段用 `is_xxx` 或明确的动词，不用 `flag`。

### 3.3 事务与异常

```java
@Transactional(rollbackFor = Exception.class)
public void someWrite() {
    // 可预期的业务失败抛 BizException + ErrorCode
    if (stock < qty) throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "...");
}
```

- 写方法必须标 `rollbackFor = Exception.class`（默认只回滚 RuntimeException）。
- 业务失败抛 `BizException`，**不要**在 Service 里 `return Result.fail()` 把错误当返回值穿透。
- 异常信息要能定位：带上物料名、仓库、现有量、请求量，而不是"库存不足"四个字。
- 新增错误码前先查 `ErrorCode`，按段位分配（1xxx 主数据 / 2xxx 库存 / 3xxx 采购 / 4xxx 销售 / 5xxx 财务 / 9xxx 系统）。

### 3.4 注释

只写"为什么"，不写"做了什么"。

```java
// 好：解释决策
// 用行锁而不是乐观锁：并发度低，重试逻辑比锁等待更复杂且更难排查

// 差：复述代码
// 查询库存
InvStock stock = stockMapper.selectById(id);
```

复杂 SQL、算法（如加权平均）、状态机迁移，必须有注释说明依据。

### 3.5 数据库变更

新增迁移脚本：`lite-erp-server/src/main/resources/db/migration/V{n}__{描述}.sql`

```sql
-- V3__add_material_barcode.sql
ALTER TABLE md_material ADD COLUMN barcode VARCHAR(64) NULL COMMENT '条码';
CREATE INDEX idx_material_barcode ON md_material(tenant_id, barcode);
```

要求：
- 版本号连续递增，不跳号、不复用。
- 每个脚本可重复执行不会爆炸的写法优先（`IF NOT EXISTS`），但不强制。
- 新表必须带 `tenant_id`、`created_at`、`updated_at`、`created_by`、`updated_by`、`deleted`。
- 迁移脚本里**不写业务数据**（`V2` 的初始数据除外）。

---

## 四、提交规范

采用 Conventional Commits：

```
<type>(<scope>): <subject>

[optional body]
```

| type | 用途 |
| --- | --- |
| `feat` | 新功能 |
| `fix` | 缺陷修复 |
| `refactor` | 重构（不改行为） |
| `perf` | 性能优化 |
| `docs` | 文档 |
| `test` | 测试 |
| `chore` | 构建、依赖、配置 |

示例：

```
feat(purchase): 支持采购单分批入库并防超收
fix(inventory): 修正并发首次建账时的重复插入
docs(deploy): 补充 MySQL 8 时区配置说明
```

`scope` 用模块名：`common/framework/system/masterdata/inventory/finance/purchase/sales/server/web/docs`。

**一个提交只做一件事。** 把"改功能"和"调格式"混在一起，Review 会退回修改。

---

## 五、测试要求

| 改动类型 | 要求 |
| --- | --- |
| 新增接口 | 提供可 curl 的请求示例，并跑通 `scripts/smoke-test.ps1` |
| 修改库存/财务逻辑 | 必须说明并发场景与失败回滚行为 |
| 修改表结构 | 提供迁移脚本 + 说明对存量数据的影响 |
| 纯前端改动 | 截图或录屏，说明操作路径 |

提交前本地执行：

```bash
mvn clean install -DskipTests          # 必须 BUILD SUCCESS
pwsh ./scripts/smoke-test.ps1 -BaseUrl http://localhost:8080   # 必须 0 FAIL
cd lite-erp-web && npm run build            # 必须成功
```

改界面的，再加一轮三端自测（起 jar 到 8080 + `npm run dev` 到 5173）：

```bash
cd scripts/ui-smoke
python desktop.py && python desktop2.py && python flows.py
python sweep.py desktop && python sweep.py laptop && python sweep.py mobile
python mobile.py && python guard.py
```

Playwright 驱动本机 Edge 无头执行，不用装 Chromium；跑完截图留在脚本目录，失败项会逐条打印。它验的是"点完之后 DOM 长什么样、页面有没有横向溢出"，与 `npm run build` 互补——最近一轮就是靠它发现报表页调了别处的方法、以及手机打开后台地址溢出 364px 这类构建期看不出来的问题。前置条件与数据依赖见 `scripts/ui-smoke/README.md`。

冒烟脚本当前 72 项断言，任何一项 FAIL 都不允许提交。脚本可重复执行（断言基于库存增量），不需要先清库；在全新空库上首跑也必须全部通过。

### 更新日志约定

任何让**使用者能感知到变化**的 PR（新功能、行为调整、修复、配置项增删），都要在 `CHANGELOG.md` 的 `## [Unreleased]` 段落登记一条。纯重构、纯内部测试补充不必登记。

写的时候站在用户视角：不写「重构 ArApService」，写「红冲时不再允许已核销的往来账通过」。

### 发版检查清单

1. `CHANGELOG.md`：把 `Unreleased` 整段迁到新的版本标题下，标题带日期，同时清空 `Unreleased`
2. 版本号：根 `pom.xml` 的 `<version>` 与要打的 tag 一致（`1.0.0` ↔ `v1.0.0`）
3. 冒烟 72 项全 PASS，前端 `npm run build` 通过
4. `mvn clean install -DskipTests` 出包，确认 `lite-erp-server/target/lite-erp.jar` 可独立启动
5. `git tag -a vX.Y.Z -m "..."` 并 `git push origin vX.Y.Z`
6. GitHub Release 写明「新增 / 变更 / 修复 / 已知限制 / 升级说明」，附上 jar

**发版必须回答的一个问题：老用户升级会不会出问题？** 迁移脚本只增不改是底线，如果某个版本确实做了不兼容变更，MAJOR 位要进位，并在 Release 里写清人工干预步骤。

---

## 六、Issue 与 PR

### 提 Issue

用对应模板，写清三件事：

1. **复现步骤**（1、2、3，能照着做出来）
2. **期望行为 vs 实际行为**
3. **环境**（版本、JDK、数据库、部署方式）

Bug 请附日志片段（脱敏）。功能请求请说明"你现在用什么办法绕过去"，这决定优先级。

### 提 PR

- 一个 PR 只解决一个 Issue，标题写 `fix: #123 xxx`。
- 描述里写：改了什么、为什么这么改、怎么验证的。
- 有 UI 改动附截图，有接口改动附请求示例。
- 会自动跑构建，CI 红了自己先修，不要等维护者点。
- 允许维护者直接在你的分支上追加小改动（省一轮往返）。

### 评审原则

- 正确性 > 可读性 > 性能 > 风格。
- 不要求"完美架构"，但要求"下一个改这里的人能看懂"。
- 讨论技术，不讨论人。被拒的 PR 通常是范围问题，不是能力问题。

---

## 七、贡献者权益

- 每个版本 Release Notes 中列出贡献者。
- 显著贡献者可获得仓库写权限。
- 商业项目（实施、定制）优先与合作过的贡献者分配。
- 贡献即视为同意以 MIT 协议发布。

---

## 八、路线图与优先级

需求来源三处：Issue 点赞数、真实用户反馈、维护者判断。

进入 Roadmap 的门槛：**至少 3 个独立用户提出，或维护者确认属于核心闭环缺口。**

当前优先级（从高到低）：

1. 插件 SPI（电商对接、发票、通知）
2. 审计日志查询页（审计已落库，缺查询入口）
3. 草稿单据可编辑（目前只能作废重开）
4. 多单位换算（采购按箱、库存按件）

已完成（v1.0）：Excel 批量导入（物料/客户/供应商/仓库/单位/期初库存）、已确认单据红冲（采购入库/销售出库）。
已完成（v1.1）：反核销（撤销收付款单的核销，回退往来账）。
已完成（v1.2）：库存调整单（盘盈/盘亏），期初建账之外唯一的在库修正入口。
已完成（v1.3）：权限码模型（23 个权限码 + 角色授权矩阵 + 菜单/路由/按钮三级控制）、单据打印模板（采购入库单 / 销售出库单 A4 打印）、批次追踪（按物料启用，余量由流水聚合）。

**明确不做**：生产制造（BOM/工单）、总账凭证体系、原生移动 App、内建工作流引擎。提出这些会被引导到插件方向。

---

## 九、行为准则

- 对事不对人。技术争论可以尖锐，但不能人身攻击。
- 不欢迎"这个项目没意义"式的评论；有具体问题就具体说。
- 不推销商业产品。
- 保护用户数据：Issue/PR 里的真实客户名、金额、手机号请打码。

违反者先提醒，再警告，屡次则封禁。