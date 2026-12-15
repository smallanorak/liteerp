# 部署指南

三种部署方式，按场景选一种即可。

| 方式 | 适用 | 耗时 | 依赖 |
| --- | --- | --- | --- |
| H2 内存库 | 试用、开发 | 1 分钟 | 只要 JDK 17 |
| MySQL 单机 | 正式使用（推荐） | 10 分钟 | JDK 17 + MySQL 8 |
| Docker Compose | 正式使用、不想装 JDK | 5 分钟 | Docker + Compose |

---

## 一、环境要求

| 项 | 版本 | 说明 |
| --- | --- | --- |
| JDK | 17 及以上 | 编译和运行都需要 17+ |
| Maven | 3.8+ | 仅从源码构建时需要 |
| Node.js | 18+ | 仅构建前端时需要 |
| MySQL | 8.0+ | 生产推荐；H2 仅用于体验 |
| 内存 | ≥ 1 GB 可用 | 单实例 JVM 上限 512 MB 即可 |

检查环境：

```bash
java -version     # 应为 17.x
mvn -v
node -v
```

---

## 二、方式一：H2 内存库（最快体验）

数据存在内存里，进程停止即清空，重启自动重建初始数据。适合试用和开发调试。

```bash
# 1. 构建
mvn clean install -DskipTests

# 2. 启动
java -jar lite-erp-server/target/lite-erp.jar --spring.profiles.active=dev

# 3. 访问
# 接口文档 http://localhost:8080/doc.html
```

前端另开一个终端：

```bash
cd lite-erp-web
npm install --registry=https://registry.npmmirror.com
npm run dev          # http://localhost:5173
```

本地 `dev` 档首次启动会建管理员账号，默认口令只在代码里定义，仅用于本机开发，部署到任何可访问的环境前必须改掉。

> 本机 8080 被占用时加 `--server.port=8088`，同时把前端代理指过去：
> `VITE_PROXY_TARGET=http://127.0.0.1:8088 npm run dev`

---

## 三、方式二：MySQL 单机（生产推荐）

### 3.1 建库

```sql
CREATE DATABASE liteerp DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE USER 'liteerp'@'%' IDENTIFIED BY '你的强密码';
GRANT ALL PRIVILEGES ON liteerp.* TO 'liteerp'@'%';
FLUSH PRIVILEGES;
```

表结构由 Flyway 在首次启动时自动创建，**不要手工建表**。

### 3.2 启动

```bash
java -jar lite-erp-server/target/lite-erp.jar \
  --spring.profiles.active=prod \
  --DB_HOST=127.0.0.1 \
  --DB_PORT=3306 \
  --DB_NAME=liteerp \
  --DB_USER=liteerp \
  --DB_PASSWORD=你的强密码 \
  --LITEERP_JWT_SECRET=至少32位随机字符串 \
  --LITEERP_ADMIN_PASSWORD=你的管理员初始密码
```

首次启动日志里会看到 `Flyway ... Successfully applied 2 migrations`，说明建表与初始化数据完成。

### 3.3 前端打包与托管

```bash
cd lite-erp-web
npm install
npm run build          # 产物在 dist/
```

把 `dist/` 交给 Nginx 托管，并把 `/api/` 反代到后端。可直接用 `deploy/nginx.conf`。

两个必须注意的点，否则用户会在发版后看到「页面资源加载失败」：

- **`index.html` 不能缓存**：它决定入口文件名，一旦被浏览器缓存，旧标签页会一直去拉已经删掉的旧分包。`deploy/nginx.conf` 里已经给 `index.html` 配了 `no-store`，自建配置要照抄。
- **发版时不要删旧 `assets/`**：`rsync --delete` 会连上一版的 hash 文件一起清掉，正开着页面的用户点菜单就是 404。用 `rsync -a --exclude=assets --delete`，`assets` 单独同步且不带 `--delete`；积累的文件过 30 天再清理。
- **手册与静态页要重新构建才算发布**：使用手册是 `lite-erp-web/public/manual.html`，随 `npm run build` 拷进 `dist/`。只改手册不改前端代码，也要重新构建并同步 `dist/`，否则线上 `/erp/manual.html` 仍是旧版。

---

## 四、方式三：Docker Compose

```bash
# 一条命令：前端在镜像内构建（deploy/Dockerfile.web）→ Nginx，后端 maven 构建 → JRE
# 首次会拉取基础镜像并编译，约 3～8 分钟
docker compose -f deploy/docker-compose.yml up -d --build

# 查看状态与日志
docker compose -f deploy/docker-compose.yml ps
docker compose -f deploy/docker-compose.yml logs -f server
```

不再需要手工 `npm run build` 再拷 `dist/`——`Dockerfile.web` 自带 `node build → nginx` 两阶段，并内置 `nginx.conf`。

### 4.1 用 CI 发布的后端镜像（服务器上不用装 JDK / Maven）

打 `v*` tag 时 CI 会把后端镜像推到 GHCR：`ghcr.io/smallanorak/liteerp`，tag 与 git tag 同名（`v1.9.3`），另有一个 `latest`。服务器要的是"能拉就拉、拉不到再编"，所以在 `deploy/.env` 里把版本写死：

```ini
LITEERP_VERSION=v1.9.3   # 与 git tag 同名，带 v 前缀；留空则取 latest
```

```bash
# 只拉镜像启动（web 镜像仍在本地构建，因为前端产物随仓库走）
docker compose -f deploy/docker-compose.yml pull server
docker compose -f deploy/docker-compose.yml up -d

# 想强制本地编译（改过后端代码）时仍用 --build
docker compose -f deploy/docker-compose.yml up -d --build
```

版本号要三处一致才不出现"代码是新的、镜像还是旧的"：`pom.xml` 的 `<version>`、git tag、`.env` 的 `LITEERP_VERSION`。发版时按这个顺序改完再 `git tag`。

访问 `http://服务器IP/`。需要初始数据（可选）：

```bash
docker compose -f deploy/docker-compose.yml exec server sh -c \
  "BASE_URL=http://localhost:8080 python3 scripts/seed_demo.py" 2>/dev/null || \
  echo "镜像未带 python，可在宿主机执行：BASE_URL=http://服务器IP/api python3 scripts/seed_demo.py"
```

该脚本只灌主数据与示例单据，生产环境不要执行。

**默认端口与密码**（生产必须改）：

| 配置 | 默认值 | 修改方式 |
| --- | --- | --- |
| Web 端口 | 80 | `.env` 中 `WEB_PORT` |
| 后端端口 | 8080 | `.env` 中 `SERVER_PORT` |
| MySQL 密码 | 无默认值，`deploy/docker-compose.yml` 里的兜底值只用于本机演示，必须改 | `.env` 中 `MYSQL_PASSWORD` |
| 管理员密码 | **无默认值**（未配置则生成一次性随机口令，并强制首次登录改密） | `.env` 中 `LITEERP_ADMIN_PASSWORD` |
| JWT 密钥 | **无默认值，未配置直接启动失败** | `.env` 中 `JWT_SECRET`（`openssl rand -base64 48`） |

> v1.5.1 起，`JWT_SECRET` 不再是"占位串也能跑"：没配或短于 32 字节，容器会立刻退出并打印生成命令。这是有意的破坏性变更——默认密钥上生产等于谁都能伪造 token。

在 `deploy/` 下新建 `.env`：

```ini
MYSQL_ROOT_PASSWORD=换成强密码
MYSQL_PASSWORD=换成强密码
LITEERP_ADMIN_PASSWORD=换成强密码
JWT_SECRET=至少32位的随机字符串（推荐 openssl rand -base64 48）
WEB_PORT=80
```

常用命令：

```bash
docker compose logs -f server     # 看后端日志
docker compose restart server     # 重启后端
docker compose down               # 停止（保留数据卷）
docker compose down -v            # 停止并删除数据（危险）
```

---

## 五、配置项全表

| 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `dev` | `dev`=H2，`prod`=MySQL |
| `SERVER_PORT` | `8080` | 后端端口 |
| `DB_HOST` / `DB_PORT` | `127.0.0.1` / `3306` | 仅 prod 生效 |
| `DB_NAME` | `liteerp` | 库名 |
| `DB_USER` / `DB_PASSWORD` | `liteerp` / `liteerp` | 账号密码 |
| `DB_POOL_SIZE` | `20` | Hikari 最大连接数 |
| `LITEERP_JWT_SECRET` | 内置占位串 | **生产必须换** |
| `LITEERP_ADMIN_PASSWORD` | 无默认值 | 仅在 admin 不存在时生效；不配则生成一次性随机口令并强制首次登录改密 |
| `LITEERP_CORS_ORIGINS` | `localhost:5173` 等 | 允许的跨域来源，逗号分隔；**禁止配 `*`**（会与携带凭据的 CORS 组合成任意源可用） |

---

## 六、生产上线检查清单

上线前逐项确认，**任何一项没打勾都不要对外开**：

- [ ] `LITEERP_JWT_SECRET` 已替换为 32 位以上随机串（`openssl rand -base64 48`）
- [ ] `LITEERP_ADMIN_PASSWORD` 已替换，且首次登录后立即改密码
- [ ] MySQL 使用独立账号，未使用 root
- [ ] 前置 Nginx 启用 HTTPS，HTTP 强制跳转
- [ ] `LITEERP_CORS_ORIGINS` 收敛到真实域名，不保留 `localhost`，且没有配 `*`
- [ ] 数据库定时备份已配置并**实际恢复演练过一次**
- [ ] 服务器时区为 `Asia/Shanghai`，MySQL 时区 `+08:00`
- [ ] 日志目录有磁盘空间告警
- [ ] `/actuator/health` 已接入监控（可选对外暴露）

### 6.1 组织与审批流程（存量环境必看）

流程模板和标准部门树现在**随租户开通下发**：新租户开通即有采购/销售两条流程（销售为"部门经理 → 财务复核"两级，复核人按 FINANCE 角色解析）和「总部 + 销售/采购/仓储/财务」五个部门。

存量环境升级到本版本时会自动执行 `V25`：

- 没有采购/销售流程的租户，补一条定义
- 销售流程仍是"单节点：部门经理"的，追加第二级财务复核（按角色 FINANCE）
- 已经被人为改成两级以上、或首节点不是部门经理的流程，一律跳过——迁移不覆盖定制

部门层面 V25 **不改任何数据**。线上如果部门全平铺在根级，按需执行一次组织收口脚本（默认 dry-run）：

```powershell
# 1) 先看计划：会把哪些根级部门挂到「总部」下、负责人从谁改成谁
.\docs\seed\setup-prod-org.ps1 -Base https://erp.example.com/api

# 2) 确认无误再执行
.\docs\seed\setup-prod-org.ps1 -Base https://erp.example.com/api -Apply `
  -LeaderMap @{ SAL='sales01'; WH='warehouse01'; FIN='finance01'; CG='purchase01' }
```

统一口径定为**两级：总部 + 职能子部门**。原因是审批「部门主管」节点沿部门树往上找负责人，数据范围的 DEPT 也按子树计算；部门全平铺时，总部负责人看不到任何子部门，部门经理自提也无法上探到上级代批。

`docs/seed/seed-org-demo.ps1`、`seed-wf-demo.ps1` 是**本地演示专用**，会对非本机地址直接报错退出（确需执行要显式加 `-AllowRemote`）；线上补组织用 `setup-prod-org.ps1`，它不建账号、不改姓名、不建员工档案。

---

## 七、备份与恢复

### 7.1 内置的一键备份（推荐先跑通这条）

```bash
# H2 / MySQL 都走同一个接口（仅管理员）
python3 scripts/backup.py --out backups --base-url http://127.0.0.1:8080

# 恢复：先停服务
python3 scripts/restore.py --file backups/liteerp-backup-20261205-133656.zip --data-dir data
python3 scripts/smoke_test.py
```

包里是 `manifest.json`（结构版本 + 11 张关键表行数）+ 库文件。H2 用 `BACKUP TO`（在线、不停服）；MySQL 需要宿主机有 `mysqldump`，没有就报错——**不会给你一个空包**。界面上「系统设置 → 数据备份」是同一个接口。

恢复脚本会先探测端口：服务在跑直接拒绝执行（H2 不允许热覆盖），旧库改名成 `data.before-restore-<时间戳>` 保留，恢复完再跑冒烟确认。

### 7.2 MySQL 原生 dump（适合进 cron）

```bash
mysqldump -h 127.0.0.1 -u liteerp -p'密码' \
  --single-transaction --routines --triggers \
  liteerp | gzip > /backup/liteerp_$(date +%F).sql.gz
```

**恢复**：

```bash
gunzip -c /backup/liteerp_2026-12-04.sql.gz | mysql -u liteerp -p'密码' liteerp
```

Docker 方式：

```bash
docker exec liteerp-mysql mysqldump -uroot -p'密码' liteerp | gzip > liteerp_$(date +%F).sql.gz
```

> 备份不验证等于没备份。每月至少做一次"恢复到测试库 + 跑 `smoke_test.py`"的演练——v1.6.0 的发版过程里这件事是实测过的：备份后手工加一条哨兵数据，恢复后哨兵消失、行数回到备份时、冒烟 20/20。

---

## 八、可观测性

- 每个响应都带 `X-Trace-Id`，响应体里也有 `traceId`；让用户把这串发过来，`grep` 日志即可定位这一次请求的全链路
- 超过 1 秒的请求会在日志里单独打一行 `慢请求 METHOD URI -> STATUS 1234ms`
- 管理员可读指标：

```bash
curl -H "Authorization: Bearer $TOKEN" \
  http://127.0.0.1:8080/actuator/metrics/http.server.requests
```

未带令牌访问 `/actuator/metrics` 返回 401；`/actuator/health` 保持公开（给容器健康检查用）。

---

## 九、升级

```bash
# 1. 先备份（python3 scripts/backup.py --out backups）
# 2. 改 deploy/.env 的 LITEERP_VERSION 到新 tag，拉新镜像
docker compose -f deploy/docker-compose.yml pull server
# 3. 重启，Flyway 会自动执行新增的迁移脚本
docker compose -f deploy/docker-compose.yml up -d

# 现场改过后端代码、要走本地构建时
docker compose -f deploy/docker-compose.yml up -d --build server
```

约定：**迁移脚本只增不改**。已经发布过的 `V*.sql` 不允许修改，否则老库升级会校验失败。升级失败时 Flyway 会中止启动，此时用备份回滚，不要手工改 `flyway_schema_history`。

---

## 十、常见问题

**启动报 `Port 8080 was already in use`**
换端口：`--server.port=8088`，同时改前端代理 `VITE_PROXY_TARGET`。

**登录返回 `code=9003 账号或密码错误`，但密码没错**
确认库里有 `sys_user` 记录；H2 模式下重启会重置，`AdminInitializer` 只在用户不存在时创建。也可检查是否用了旧库的 token。

**接口 401**
token 过期（默认 12 小时）或未带 `Authorization: Bearer xxx`。前端会自动跳回登录页。

**中文乱码**
Windows 控制台执行 `chcp 65001`，并设 `MAVEN_OPTS=-Dfile.encoding=UTF-8`。数据层面不受影响（建库指定了 utf8mb4）。

**Flyway 报 checksum mismatch**
有人改了已发布的迁移脚本。用备份恢复，或回滚脚本到原版本，**不要**手工删 `flyway_schema_history` 记录。

**Docker 构建时 Maven 下载很慢**
在 `Dockerfile` 的 `mvn` 命令前加阿里云镜像配置，或在构建机挂载本地 `~/.m2`。

**前端页面空白，控制台 404**
Nginx 未配置 `try_files $uri $uri/ /index.html`（本项目为 hash 路由，理论上不该出现；若改成 history 模式必须配）。

**磁盘被日志吃满**
`application.yml` 的 `logging.file` 未配置滚动。生产建议在外层用 `logrotate` 或 Docker 的 `--log-opt max-size`。