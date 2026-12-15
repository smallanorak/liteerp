# 演示账号

线上演示环境（<http://www.nohub.site/erp/>）对外开放 **1 个只读访客账号 + 4 个业务岗位账号**，用来展示不同岗位看到的菜单与操作权限差异。管理员账号不对外提供。

所有账号均已关闭「首次登录强制改密」（`sys_user.must_change_pwd = 0`），登录后可直接使用，不会弹出改密框。

## 账号一览

| 用户名 | 密码 | 姓名 | 角色 | 角色编码 | 可见权限项 | 适用场景 |
|---|---|---|---|---|---|---|
| `demo` | `Demo@2026` | 演示访客 | 只读访客 | `VIEWER` | 只读 | 先看整体界面，不改任何数据 |
| `sales01` | `Demo@2026` | 销售专员 | 销售员 | `SALES` | 11 | 销售订单、发货、退货、客户 |
| `purchase01` | `Demo@2026` | 采购专员 | 采购员 | `PURCHASER` | 10 | 采购订单、收货、退货、供应商 |
| `warehouse01` | `Demo@2026` | 仓管员 | 仓管员 | `WAREHOUSE` | 9 | 库存查询、调拨、盘点、出入库 |
| `finance01` | `Demo@2026` | 财务专员 | 财务 | `FINANCE` | 12 | 应收应付、发票、结算 |

默认账套编码：`demo`（登录页「账套」可留空，用户名全局唯一时会自动定位）。

原先的 `manager01`（ADMIN 角色）已于 2026-12-15 停用并作废口令，仓库与演示站都不再提供 ADMIN 角色账号。

## 权限差异说明

同一份菜单，不同角色进入后可见项不同，适合演示 RBAC：

- `VIEWER`：只读，能进各业务列表看数据，不能新增、修改、删除、审核
- `SALES`：客户、销售订单、销售发货、销售退货、库存只读
- `PURCHASER`：供应商、物料、采购订单、采购收货、采购退货
- `WAREHOUSE`：仓库、库存、调拨、盘点、出入库流水
- `FINANCE`：应收应付、发票、结算、财务单据关联

以上五个角色都看不到用户、角色、租户、系统设置与审计日志，也没有删除单据、改权限的能力。

## 每日自动重置

演示站是公开可点的，访客改密码、留半截单据是常态。服务器每天 04:00 跑一次 `scripts/demo_reset.py`，把账套拉回开箱状态：

```bash
# 演示服务器 crontab（管理员口令由部署环境的环境变量注入，不写进仓库）
0 4 * * * cd <部署目录> && python3 scripts/demo_reset.py --admin-password "$LITEERP_ADMIN_PASSWORD" --seed >> /var/log/liteerp-demo-reset.log 2>&1
```

脚本做四件事，顺序固定：

1. 用运维管理员账号登录（口令由 `LITEERP_ADMIN_PASSWORD` 或 `--admin-password` 提供，不提供直接报错退出）；
2. 给了 `--baseline` 就先调 `scripts/restore.py` 回到基准备份，没给则跳过；
3. `--seed` 时调 `scripts/seed_demo_business.py` 重建演示业务数据（按 `remark` 幂等，不会重复堆单）；
4. 把 5 个演示账号口令复位为 `Demo@2026`（走 `/api/system/users/{id}/reset-password`，不直连数据库），再造一次登录验证并打印结果。

手工执行：

```bash
python3 scripts/demo_reset.py --dry-run                          # 先看会做什么
python3 scripts/demo_reset.py --base-url http://www.nohub.site/erp --seed
python3 scripts/demo_reset.py --baseline backups/demo-golden.zip --seed
```

两点限制要清楚：

- MySQL 部署下 `restore.py` 只能把 `restore.sql` 导出来，需要 DBA 侧导入，脚本会明确提示，不会假装恢复成功；
- 登录失败锁定是进程内计数（`LoginAttemptService`），脚本不动它，怀疑被锁就重启服务。

## 账号被改密、被锁后的处理

- 常态：等 04:00 的自动重置，或手工跑一次 `scripts/demo_reset.py --seed`；
- 自动重置跑不动：由维护者用运维管理员账号在「系统设置 → 用户管理」里对 `demo` / `sales01` / `purchase01` / `warehouse01` / `finance01` 点「重置密码」，再确认一次登录；
- 具体的高权限账号、数据库口令与服务器操作步骤不在仓库内，见维护者本地的《发布与运维凭据》。

## 注意

- 以上口令仅适用于演示环境，生产部署请务必改成强口令并移除演示账号。
- 登录连续失败 5 次会锁定 10 分钟（`LoginAttemptService`），演示时避免反复试错。
- 演示站不提供管理员账号，需要管理员视角演示（用户/角色/租户配置）请联系维护者单独开通临时账号。
