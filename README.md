# LiteERP

**面向中国中小企业的开源轻量级 ERP：覆盖采购、库存、销售、往来账与经营报表，单命令部署。**

[English](README.en.md) | 简体中文

[![Java](https://img.shields.io/badge/Java-17-blue)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-6db33f)](https://spring.io/projects/spring-boot)
[![Vue](https://img.shields.io/badge/Vue-3.5-42b883)](https://vuejs.org/)
[![License](https://img.shields.io/badge/License-MIT-green)](LICENSE)
[![Stars](https://img.shields.io/github/stars/smallanorak/liteerp?style=social)](https://github.com/smallanorak/liteerp/stargazers)
[![Issues](https://img.shields.io/github/issues/smallanorak/liteerp)](https://github.com/smallanorak/liteerp/issues)

![经营看板](docs/screenshots/02-dashboard.png)

> 如果这个项目帮你省下了搭脚手架的时间，点个 [Star](https://github.com/smallanorak/liteerp) 就是最直接的支持——也欢迎带业务场景来提需求。

---

## 在线演示

演示环境：**<http://www.nohub.site/erp/>**

| 用户名 | 密码 | 角色 |
| --- | --- | --- |
| `admin` | `Erp@2026` | 系统管理员 |
| `sales01` | `Demo@2026` | 销售 |
| `purchase01` | `Demo@2026` | 采购 |
| `warehouse01` | `Demo@2026` | 仓管 |
| `finance01` | `Demo@2026` | 财务 |

完整账号与角色权限差异见[演示账号](docs/DEMO-ACCOUNTS.md)。演示站数据会被访客改动，账号可能被改密，登录失败时按[恢复办法](docs/DEMO-ACCOUNTS.md)处理。

---

## 产品定位与能力范围

覆盖中小企业进销存与往来账的主体流程：采购申请—订单—入库—销售订单—出库—退货—调拨—收付款—发票台账—经营报表—库龄与趋势。不包含生产制造、财务总账、HR。

部署形态与代码结构：

- 一个 Spring Boot 进程，不拆微服务
- H2 文件库零依赖启动，MySQL 一条 compose 部署
- 多租户内建，既能私有化单租户，也能一套系统服务多个客户
- 单据、流水、操作人可互相追溯：报表能追到单据，单据能追到操作人

### 适合谁

- 20–200 人的贸易、批发、小型制造业：有仓、有客户账期、有批次或有效期要求
- 想自己接管数据的团队：要求私有化、能改代码、不接受按年付费和用户数限制
- 需要「够用」而不是「全」的场景：一个人能维护的代码量，出问题看得懂

### 不适合谁

- 需要生产制造（BOM、工单、工序报工）的工厂——这里没有，硬套会把库存算乱
- 需要财务总账、出具资产负债表与利润表的场景——本系统只到往来账与经营口径
- 需要多法人合并报表、集团级预算控制的集团企业
- 期望开箱即用、不愿碰命令行的团队——仍然要装 JDK 17 或跑一条 compose

如果上面第二条正好是你的刚需，正确做法是把它当进销存，账务接专业财务软件，而不是指望这里补齐。

---

## 人工智能客服

页面右下角常驻「智能助手」入口，用来回答"这张单怎么建、库存为什么没扣、毛利怎么算"这类系统内问题——新同事不用翻手册，也不用打断老员工。

不是把大模型直接摊到用户面前：

- **知识库优先**：先检索 FAQ 知识库，命中就直接返回并标注命中条目；没命中才调模型，按检索到的上下文生成，减少张口就编
- **流式返回**：SSE 逐字回显，首字秒级出现，不用干等一整段
- **业务侧护栏**（`FaqGuard`）：敏感词直接拦截；天气、股票、闲聊这类与系统无关的问题友好拒答并引导回业务；非中文提问也用中文作答。判定在发起上游请求之前，被拦的问题不消耗模型额度
- **答案兜底**：模型输出再过一遍护栏，答非所问就替换成固定话术，不让它污染对话框
- **反馈闭环**：每条回答可点"有用 / 无用"，回流 FAQ 平台做知识库补充
- **链路可查**：一次问答在 ERP 与 FAQ 两侧共用同一个 traceId，两边日志直接对照

接入是可选的：`liteerp.faq.enabled=false` 时前端不显示入口、后端不起代理，单机部署不需要额外依赖。护栏词表支持环境变量覆盖（`LITEERP_FAQ_GUARD_*`），改词不用重新打包。

---

## 快速开始

### 方式一：本地开发环境（无外部依赖）

```bash
# 后端（H2 文件库，数据落在 ./data/liteerp.mv.db，重启不丢）
mvn clean install -DskipTests
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=dev

# 前端
cd lite-erp-web && npm install && npm run dev
```

启动后访问 http://localhost:5173，使用 `admin / admin123` 登录；接口文档位于 http://localhost:8080/doc.html

如需业务数据，两条路选一条：

1. **首启向导**：空账套登录后弹「三步把系统用起来」，点顶上的**导入样例数据**，得到 3 个客户、5 个物料、2 张单据（1 采购入库 + 1 销售出库，均已确认），报表和库存立刻有数
2. **命令行**（同一套数据，适合脚本化环境）：

```bash
BASE_URL=http://localhost:8080 python3 scripts/seed_demo.py
```

样例里包含一个 **30 天后到期**的批次（O 型密封圈）和两个带最低售价的物料，用来验证临期预警与限价提示。脚本按编码复用主数据，可重复执行；单据不查重，多跑会多出历史单据。

### 方式二：Docker Compose（MySQL 生产形态）

```bash
# 单条命令：构建前端 → 打包 Nginx 镜像 → 启动 MySQL、后端与 Web
docker compose -f deploy/docker-compose.yml up -d --build
```

不想在服务器上装 JDK / Maven 的话，直接用 CI 发布的后端镜像（打 tag 时推到 GHCR，tag 与 git tag 同名）：

```bash
docker pull ghcr.io/smallanorak/liteerp:v1.9.0      # 或 :latest
# deploy/.env 里写 LITEERP_VERSION=v1.9.0，然后
docker compose -f deploy/docker-compose.yml pull server
docker compose -f deploy/docker-compose.yml up -d
```

版本号要对齐三处：`pom.xml` 的 `<version>`、git tag、`deploy/.env` 的 `LITEERP_VERSION`。

访问 http://localhost（Nginx 80 端口），后端首次启动自动建表。**生产部署前须完成三项配置**（详见[部署指南](docs/DEPLOY.md)）：

1. 设置 `JWT_SECRET`（≥32 字节随机串）；未配置将**启动失败**，属于设计约束
2. 设置 `LITEERP_ADMIN_PASSWORD`，或由系统生成一次性随机口令并强制改密
3. 修改 MySQL 默认 root 密码

### 方式三：业务闭环验证

```bash
BASE_URL=http://localhost:8080 python3 scripts/smoke_test.py
```

仅依赖标准库，Linux / macOS / Windows 行为一致。24 步覆盖：登录 → 主数据 → 采购订单与入库 → 销售订单与出库 → 采购退货 → 仓库调拨 → 发票登记与推荐勾稽 → 经营报表 → 对账单 → Excel 导出 → 系统参数 → 插件扩展点 → 临期预警 → 草稿单 PUT 修改 → **最低售价校验** → **信用额度校验** → **库龄 / 月度趋势 / 最近成交价** → **经营日报真实投递**。

后端另有 88 个 JUnit 用例（移动加权平均成本、成本结转、超量出库拦截、保质期推算、**单位折算边界 6 个**、**跨租户隔离 2 个**、**主键精度回归 1 个**、**登录账套定位 3 个**、**账实一致 4 个**、**并发扣减 1 个**、**链路标识 3 个**、**备份包结构 1 个**、**信用额度与最低售价 8 个**、**库龄 FIFO 与趋势 4 个**、审批引擎 5 个、智能助手护栏与限流 5 个、鉴权与健康检查），可通过 `mvn test` 执行。

校验用例采用双账号对照：冒烟脚本创建仅有 SALES 角色的账号下单，低于最低售价与超额确认均被拒绝；同一请求改用管理员提交则通过，说明拦截依据是权限码。

账实一致用例校验四项：入库后库存金额等于流水金额合计、出库红冲后金额回到出库前、盘亏红冲无舍入残差、多仓金额合计等于入库总额。这组用例曾发现一个缺陷：红冲未携带成本时移动加权均价被写成 0，已修复。

多单位全链路通过 `scripts/verify_multi_unit.py` 单独验证：采购 2 吨 → 库存 2000 公斤、金额 6000；销售 0.5 吨 → 库存 1500 公斤。主键精度用 `node scripts/verify_id_precision.mjs`（与浏览器同一套 IEEE754 语义）。前端改动后先 `npm run build`，再 `python3 scripts/preview_server.py`（以 `dist` 启动静态服务，并将 `/api` 反向代理至 8088），然后 `pwsh scripts/verify-ui.ps1 -BaseUrl http://127.0.0.1:4180`（Edge headless + CDP，断言 KPI 卡、菜单、表格行数与图标渲染，控制台无错误，同时刷新截图）；首屏体积通过 `python3 scripts/bundle_size.py` 测量，当前 **101.3 KB gzip**。

---

## 60 秒走一遍主流程

在线演示见上方 <http://www.nohub.site/erp/>（数据可能被访客改动）；想跑干净闭环，下面这条路径在本地约 1 分钟：

1. 起后端 + 前端，空库登录后在首启向导点「导入样例数据」（或 `python3 scripts/seed_demo.py`），得到 3 客户 5 物料 2 单据
2. 打开 **经营看板**：8 张卡——本月采购额、本月销售额（各带「较上月」环比）、库存金额、低库存物料、应收未收、应付未付、库存总量、在管物料；下方是低库存预警明细
3. 进 **销售管理 → 新建订单**：选客户后能看到授信余额，选物料后明细行显示「限价」，低于限价保存会被拦，提示缺哪个权限码
4. 确认出库后进 **经营报表 → 今日**：今日销售额、逾期应收前三笔、30 天内到期批次
5. 手机打开同一地址的 `/#/m`：库存查询、收货、发货三个页签，可直接确认草稿单据

想验证「能不能对上账」，跑 `python3 scripts/smoke_test.py`：24 步里包含一次真实的数据核对，不是只看接口返回 200。

---

备份与恢复是两条脚本命令，可直接执行：

```bash
# 备份：登录 → 调管理员接口 → 落盘 → 打印行数快照
python3 scripts/backup.py --out backups

# 恢复（先停服务！脚本会探测端口，占用中直接拒绝）
python3 scripts/restore.py --file backups/liteerp-backup-20261205-133656.zip --data-dir data
python3 scripts/smoke_test.py    # 恢复后必须全部通过
```

备份包由 `manifest.json`（结构版本 + 11 张关键表行数）与库文件组成。H2 使用数据库原生 `BACKUP TO`，在线一致、无需停服；MySQL 调用 `mysqldump`，未安装时直接报错，不产生空包。界面「系统设置 → 数据备份」复用同一接口，并显示 `backups/` 目录里最近一次备份的时间与体积——备份最怕的不是失败，是三周没人发现它已经没跑。

恢复演练结果：备份时物料 20 行，新增一条 `SENTINEL-001` 后停服恢复；恢复后哨兵记录消失、行数恢复为 20、冒烟测试全部通过。原数据库不删除，重命名为 `data.before-restore-<时间戳>` 保留。

---

## 升级到新版本

Flyway 迁移挂在启动过程里，升级不用手工执行 SQL，但顺序不能颠倒：

```bash
# 1. 先在旧版本上备份
python3 scripts/backup.py --out backups

# 2. 停旧进程，换 jar 再启动；迁移失败会直接中止启动，不会带病运行
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=prod

# 3. 起来后跑一遍闭环
python3 scripts/smoke_test.py
```

几条硬规则：

- **已应用的迁移文件一个字节都不能改**（注释也不行），改了 checksum 校验失败，启动直接失败。要改结构就新增 `V*.sql`。
- 升级不补历史数据：老单据不会自动获得批次号，历史成本也不会重算。跨版本的表结构变化见 `CHANGELOG.md` 对应版本条目。
- 回滚 = 恢复备份，没有 `undo` 脚本。所以第 1 步没有替代方案。
- 完整演练记录见 [旧库升级演练](docs/UPGRADE-DRILL.md)。

---

## 可观测性

排查保存耗时问题时以 traceId 为入口：页面右下角显示当前请求的 traceId，与响应头、响应体、日志行保持一致，据此定位到具体请求。

- 每个请求都有 16 位 `traceId`：响应头 `X-Trace-Id`、响应体 `traceId`、日志行前三段统一带上；上游传了 `X-Trace-Id` 就原样复用
- 换线程的场景同样有号：流式回答的 `faq-stream-N` 线程继承请求 traceId，经营日报用 `job-digest-xxxxxxxx`，异步任务由 MDC 装饰器传递，不会出现"日志列空一格只能按时间猜"
- 超过 1 秒的请求单独打一行 `慢请求`，直接 grep
- `/actuator/metrics`（`http.server.requests` 含各接口耗时分位）只对管理员开放，未登录返回 401

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/actuator/metrics/http.server.requests
```

**健康检查**用 `/actuator/health`，它在安全白名单里，无需鉴权，容器与负载均衡可以直接探：

```bash
curl -s http://localhost:8080/actuator/health   # {"status":"UP"}
```

返回 `UP` 表示进程与数据库连接都在；`show-details` 关了，所以不会对外暴露库地址。`metrics` 与 `info` 之外的其他 actuator 端点需要 ADMIN 角色。

---

## 同类产品对比

| | **LiteERP** | Odoo | ERPNext | 金蝶精斗云 |
| --- | --- | --- | --- | --- |
| 部署方式 | 单个 jar / 一条 compose | Python 全家桶 + PostgreSQL | Docker + MariaDB + Redis | SaaS，数据在厂商 |
| 首次可用耗时 | 约 2 分钟（H2 零依赖） | 半天起 | 半天到一天 | 分钟级，但要开通与培训 |
| 内存占用 | 一个 JVM（默认 512 MB 级） | 2 GB+ | 建议 8 GB | 不适用 |
| 中文原生 | 是（中文界面、中文单据、中国税率） | 需装语言包，中国本地化靠社区 | 中文可用，本地化一般 | 是 |
| 多租户 | 内建（一套系统服务多个客户） | 企业版特性 | 站点级 | 是 |
| 信用额度 / 最低售价拦截 | 内建，且按权限码放行 | 需配置或二开 | 有额度，配置偏重 | 有，走审批流 |
| 库龄 / 月度趋势 | 内建（FIFO 摊销，四档金额与总账闭合） | 报表需配置 | 有，需建报表 | 有，标准报表 |
| 二次开发 | Java / Vue，模块边界清晰 | Python，学习曲线平缓但代码量大 | Python + Frappe 框架 | 不开放 |
| 协议 | MIT（可闭源分发） | LGPL / 企业版 | GPLv3 | 商业订阅 |
| 明确不做 | 生产制造、财务总账、HR | 什么都有，所以什么都重 | 同左 | 聚焦小微企业 |

表中 LiteERP 数据来自本项目实测，其他产品依据公开资料整理。适用范围：需要自己部署、代码可读、账目可核对的进销存与往来账时选 LiteERP；需要全模块覆盖并能承担实施成本时选 Odoo / ERPNext。

---

## 界面概览

| 经营报表（毛利/周转/价格趋势） | 发票台账与勾稽 |
| --- | --- |
| ![经营报表](docs/screenshots/03-reports.png) | ![发票台账](docs/screenshots/04-invoices.png) |

| 库龄分析（FIFO 四档，合计等于库存金额） | 月度趋势（销售额 / 毛利） |
| --- | --- |
| ![库龄分析](docs/screenshots/14-aging.png) | ![月度趋势](docs/screenshots/15-trend.png) |

| 批次余量与效期 | 库存余额 |
| --- | --- |
| ![批次余量](docs/screenshots/05-batches.png) | ![库存余额](docs/screenshots/06-stocks.png) |

| 采购入库 | 移动端查询（手机/扫码枪） |
| --- | --- |
| ![采购入库](docs/screenshots/07-purchase-receipts.png) | ![移动端](docs/screenshots/08-mobile.png) |

| 多单位物料（主单位 + 副单位） | 首启向导（空库三步引导） |
| --- | --- |
| ![多单位](docs/screenshots/10-materials-unit.png) | ![首启向导](docs/screenshots/09-setup-wizard.png) |

截图由脚本生成：`python scripts/preview_server.py` 启动构建产物预览，`pwsh scripts/verify-ui.ps1` 执行断言并输出图片（Edge headless + CDP，未引入 Playwright）。

界面三点可调，选择存在浏览器本地、不影响他人：

- **行密度**：紧凑 / 标准 / 宽松，只改表格行高，长列表与对账用紧凑
- **主题**：跟随系统 / 浅色 / 深色，深色下弹层、表头、KPI 卡与 ECharts 图表一并换色，不靠 `filter` 反色
- **列设置**：单据与台账列表工具栏上的「列设置」，按页面记住隐藏列，一键恢复默认

细节见使用手册《1.4 界面与个性化》。

---

## 功能清单

| 模块 | 能力 |
| --- | --- |
| 基础档案 | 物料（编码/规格/税率/保质期/批次开关/**主单位 + 副单位与换算率**）、客户、供应商、仓库、计量单位；全部支持 Excel 批量导入与模板下载（全量校验，出错整批拒绝并报行号） |
| 采购 | 采购订单（草稿/确认/关闭/作废，**可按副单位下单**）、采购入库（分批、防超收、可录生产日期）、**采购退货**（按入库行退、防超退、红字冲应付） |
| 销售 | 销售订单、销售出库（防超发、自动结转成本，**可按副单位开单**）、**销售退货**（按出库成本回补库存、红字冲应收）、已出库单据红冲 |
| 库存 | 仓库×物料余额、出入库流水、移动加权平均成本、低库存预警、期初建账导入、盘盈/盘亏、**仓库调拨**（成本守恒）、**库存/流水/批次/往来 Excel 导出** |
| 批次与效期 | 按物料启用批次管理，入出库带批次号，批次余量由流水实时聚合；**效期按生产日期 + 保质期推算，临期/过期预警**（页面 + 接口 + 移动端） |
| 价税 | 单据同时记金额、不含税额、税额；物料级税率（默认 13%）；往来台账与发票台账口径一致 |
| 往来账 | 应收应付台账（含期初导入）、账龄四档分析、按往来单位汇总、收付款单、逐笔核销、反核销 |
| 发票 | **进项/销项发票台账、票单勾稽（部分勾稽、取消勾稽、余额校验）、智能推荐可勾稽单据、差异清单** |
| 报表 | **经营看板**（赚多少/欠多少/压多少）、**毛利排行**（按客户/物料）、**库存周转天数**、**采购价格趋势**、**四张报表都能导出 Excel（文件内带口径说明）**、**客户/供应商对账单打印** |
| 打印 | 采购入库单、销售出库单、**对账单** A4 打印，含金额大写与签字栏 |
| 系统 | 多租户（**在线开通租户、启停、续期**）、JWT 登录（**多账套可选账套编码**）、**39 个权限码**的角色授权矩阵（菜单/路由/按钮三级）、用户管理、审计日志、**系统参数**（公司抬头、打印落款、默认仓、临期天数）、**经营日报推送**（企业微信/钉钉/飞书，每日 09:00 推送前一日经营数字，支持预览与手动发送）、**插件扩展点（SPI）**、**一键备份（H2 在线 / MySQL mysqldump）**、**全链路 traceId + 管理员指标端点** |
| AI 客服 | 悬浮入口 + **SSE 流式回答**、**FAQ 知识库优先**、**敏感词与超范围问题拦截**、答案兜底、有用/无用反馈、与 FAQ 平台共用 traceId；未配置时入口自动隐藏、无外部依赖 |
| 移动端 | `/m` 单页：扫码或输入编码查询库存、查看临期预警，仓管无需登录桌面端 |
| 界面 | **三档行密度**（紧凑/标准/宽松）、**浅色 / 深色 / 跟随系统主题**（图表随主题重绘）、**列表列设置**（按页面记住隐藏列，单据与台账类列表覆盖）；颜色统一走 `src/styles/theme.css` 设计令牌 |

---

## 技术栈

- **后端**：JDK 17 / Spring Boot 3.3 / MyBatis-Plus 3.5 / Flyway / Spring Security + JWT / Apache POI
- **数据库**：MySQL 8（生产）/ H2 文件库（开发、单机，MySQL 兼容模式）
- **前端**：Vue 3.5 / Vite 5 / Element Plus（**按需引入，首屏 101 KB gzip**）/ Pinia
- **部署**：Docker Compose + Nginx（前端在镜像内构建，不再需要手工拷 dist）
- **CI**：GitHub Actions —— 后端 `mvn verify` + 前端 `npm run build` + **启动应用执行接口冒烟与备份校验**，打 tag 时构建镜像并推送 GHCR

---

## 项目结构

```
liteerp/
├── lite-erp-common     # 统一响应、异常、基础实体、单据号、插件 SPI、SqlMaps
├── lite-erp-framework  # 安全、多租户、ORM、审计、Excel、接口文档
├── lite-erp-system     # 租户开通、用户、角色、参数、语言包
├── lite-erp-masterdata # 物料、客户、供应商、仓库、单位
├── lite-erp-inventory  # 库存余额、流水、批次、效期、调拨（库存唯一写入口）
├── lite-erp-finance    # 应收应付、收付款、核销、发票、报表、对账单
├── lite-erp-purchase   # 采购订单、入库、退货
├── lite-erp-sales      # 销售订单、出库、退货
├── lite-erp-assistant  # 智能助手：FAQ 中台接入、本地兜底语料、限流与内容护栏
├── lite-erp-server     # 启动模块、Flyway 迁移、运行时配置、单测
├── lite-erp-web        # Vue3 管理后台（含 /m 移动端与 /print 打印页）
├── deploy              # docker-compose、Dockerfile、Dockerfile.web、nginx
├── docs                # PRD、架构设计、部署、贡献指南、截图
└── scripts             # 冒烟测试、示例数据、截图脚本
```

依赖方向严格单向：`接入层 → 业务域 → 主数据 → common`，不允许反向依赖。

---

## 计算口径与产品边界

所有指标均给出计算方式，报表数字可按公式复核：

- **库存成本**：移动加权平均。入库按 `(原金额 + 本次金额) / (原数量 + 本次数量)` 重算均价，出库按当前均价结转。
- **毛利**：销售额（已确认出库，扣已确认销售退货）- 出库成本。不含未发货订单。
- **库存周转天数**：期末库存金额 ÷ 日均出库成本，日均按查询区间天数算。区间内无出库记录时视为积压，页面标记「零出库」。
- **对账单**：期末 = 期初 + 本期发生 − 本期收付款，三项数据须闭合，否则视为账务异常。
- **发票勾稽**：一张发票可勾多张单据，一张单据也可被多张发票勾；勾稽金额不得超过发票余额，也不得超过单据余额。
- **批次余量**：不设批次余额表，由出入库流水实时聚合，批次余量与库存余量同源计算，不会出现口径差异。
- **多单位**：库存、成本、报表永远只认**主单位**；副单位（吨/桶/箱）只在录入时折算。单据行同时保留"录入 2 吨"与"折合 2000 公斤"，退货、调拨、盘点一律按主单位。
- **信用额度**：订单**确认**时占用，占用额 = 该客户所有未结应收余额之和；额度为 0 或空表示不设限。校验在确认环节执行，草稿阶段可自由修改。
- **最低售价**：按**主单位口径**比较，避免录入单位与限价单位不一致；0 表示不限价。低于限价需要 `sal:price-override`，超额确认需要 `sal:credit-override`，两个码默认只给管理员。
- **库龄**：按流水先进先出摊销——出库先吃最早批次，剩下的余量按各自入库日算账龄；入库日优先取采购入库单的业务日期（补录上月入库单时，库龄自业务日期起算）。金额按当前移动平均成本计价，四档金额之和恒等于库存金额，报表可直接用于账目核对。
- **最近成交价**：优先取该客户上一张已确认出库的单价，新客户无历史记录时退回全局最近一次；同时显示来源客户名称，避免与当前客户历史价混淆。
- **月度趋势**：无业务月份补 0 占位，避免趋势线跨月连接造成误读。

**产品边界**：不含生产制造（BOM/工单）、财务总账（凭证/报表）、HR、审批流引擎、移动原生 App。以上属于独立产品范围，纳入后会影响核心流程的稳定性。

---

## 文档

- [指标口径字典](docs/METRICS.md) —— 每个看板与报表数字从哪张表来、过滤了什么、怎么算
- [产品需求文档（PRD）](docs/PRD.md) —— 产品、运营、用户三视角的完整设计推演
- [技术设计方案](docs/ARCHITECTURE.md) —— 模块划分、核心决策、并发与一致性、扩展点
- [部署指南](docs/DEPLOY.md) —— 本地、单机、Docker、生产注意事项
- [演示账号](docs/DEMO-ACCOUNTS.md) —— 线上演示环境的 6 个账号、角色权限差异与改密后恢复办法
- [贡献指南](docs/CONTRIBUTING.md) —— 开发规范、提交约束、代码红线
- [更新日志](CHANGELOG.md) —— 版本变更、修复记录与升级说明
- [v1.5.0 全景审查](docs/REVIEW-v1.5.0.md) —— 覆盖代码、界面、定价与开源运营的评估，所列问题均经接口实测
- [v1.7 多角度审查与迭代计划](docs/REVIEW-v1.7.0.md) —— 代码、架构、产品化、运营、体验、同类对比十二个角度的结论与 v1.8 排期
- [旧库升级演练](docs/UPGRADE-DRILL.md) —— v1.3.0 真实库升级至 v1.5.0 的记录与复现命令
- [English README](README.en.md)

---

## 支持与交流

这个项目是一个人在真实业务里磨出来的：没有销售团队，也没有增长预算，能被需要它的人找到，基本只靠 Star 和 Issue 里的真实使用记录。所以——

- **觉得有用**：点个 [Star](https://github.com/smallanorak/liteerp)，顺手把仓库分享给正在被 Excel 台账折磨的同行，比写推荐语有用
- **遇到问题**：提 [Issue](https://github.com/smallanorak/liteerp/issues)，写清版本（`git rev-parse --short HEAD` 或 `/actuator/info`）、复现步骤、期望结果与实际结果。能贴日志就贴日志，页面右下角的 traceId 和日志行里的号是同一个，粘上就能定位
- **想要功能**：同样走 Issue，标题写「需求：xxx」，说清业务场景和现在卡在哪一步。判断标准不复杂——会被多个账套用到、且不破坏「单据可追溯」这条线的，才进路线图；只为一家公司的特殊流程改主干，不做
- **需要定制**：公司有特定流程要落地（对接已有 WMS/财务软件、改单据样式与打印模板、加审批节点、私有化部署与历史数据迁移、接内部 AI 知识库），可以在 Issue 里留言，说明行业、账套规模、期望上线时间；不方便公开的，直接发邮件到 **[cxb_work@aliyun.com](mailto:cxb_work@aliyun.com)**，标题带「LiteERP 定制」。评估后回复能不能做、大概周期、是否需要付费，不接「先做出来看看」的需求
- **想提 PR**：先读[贡献指南](docs/CONTRIBUTING.md)；改动超过一个模块的，先开 Issue 对齐方向，避免写完发现思路不一致

定制与商用都允许（MIT，见下），不需要授权，也不需要挂我的名字——真做成了，回来提个 Issue 说一声，我会在 README 里记一笔（可匿名）。

---

## 设计约束

以下为强制约束，所有 PR 均须满足：

1. **库存只有一个写入口**：任何模块不得直接 `update inv_stock`，必须走 `InventoryService.changeStock()`。
2. **租户隔离在 SQL 层**：所有查询由 `TenantLineInnerInterceptor` 自动注入 `tenant_id`；多表 join 报表用 JdbcTemplate 时显式带 `tenant_id`。
3. **单据过账不可逆改**：已确认单据不能直接改或删，只能作废/红冲，账要能复盘。
4. **金额与数量用 `BigDecimal`**：禁止 double/float，禁止在 Service 里做四舍五入之外的隐式精度丢失。
5. **审计优先于性能**：所有写操作写入 `sys_audit_log`，不以性能为由省略审计。
6. **SQL 别名写 snake_case**：出口统一经 `SqlMaps` 转 camelCase，否则 H2 与 MySQL 的列标签大小写差异会打到前端。

---

## 开源协议

[MIT](LICENSE)。商用、二次开发、闭源分发均允许，保留版权声明即可。
