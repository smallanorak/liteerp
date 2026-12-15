#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
LiteERP 演示站一键重置。

用途：
    线上演示（http://www.nohub.site/erp/）是公开可点的，访客会改掉演示账号口令、
    也会留下一堆半截单据。每天凌晨把账套拉回"开箱状态"，比事后逐个救火便宜。

做的事（顺序固定）：
    1. （可选）--baseline 指定基准备份包，调用 scripts/restore.py 回到干净快照；
    2. （默认）调用 scripts/seed_demo_business.py 重建演示业务数据，该脚本按 remark 幂等；
    3. 用管理员身份把 5 个演示账号口令复位为 Demo@2026（走 /api/system/users/{id}/reset-password，
       不直连数据库，H2 与 MySQL 同一个流程）；
    4. 逐个账号用新口令登录 /api/auth/login，打印 OK / FAIL。

用法：
    python3 scripts/demo_reset.py                                   # 本地 8088，只复位账号
    python3 scripts/demo_reset.py --base-url http://127.0.0.1:8080 --seed
    python3 scripts/demo_reset.py --baseline backups/demo-golden.zip --seed
    python3 scripts/demo_reset.py --dry-run                          # 只打印将执行的步骤

部署（演示服务器）：
    0 4 * * * cd /opt/liteerp && python3 scripts/demo_reset.py --seed >> /var/log/liteerp-reset.log 2>&1

注意：
    - 本脚本会重置演示账号口令，严禁指向生产账套；
    - MySQL 部署下 restore.py 只能导出 restore.sql 由 DBA 导入，脚本会明确提示而不会假装成功；
    - 登录失败锁定是进程内计数（LoginAttemptService），重启即清，脚本不处理。
"""

import argparse
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request

sys.stdout.reconfigure(encoding="utf-8")

TAG = "[demo-reset]"
DEMO_PASSWORD = "Demo@2026"
DEMO_USERS = ["demo", "sales01", "purchase01", "warehouse01", "finance01"]  # demo 为只读访客，其余为业务岗；ADMIN 角色不对外

HERE = os.path.dirname(os.path.abspath(__file__))


def log(msg):
    print(f"{TAG} {msg}")


def http(method, url, body=None, token=None):
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    headers = {"Accept": "application/json"}
    if data:
        headers["Content-Type"] = "application/json; charset=utf-8"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            text = resp.read().decode("utf-8")
            return json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        return {"code": e.code, "msg": e.read().decode("utf-8", "replace")[:300]}
    except urllib.error.URLError as e:
        raise SystemExit(f"{TAG} 连不上 {url}：{e.reason}（服务是否已启动？）")


def login(base, username, password):
    res = http("POST", base + "/api/auth/login", {"username": username, "password": password})
    if res.get("code") != 0:
        return None
    return res["data"]


def run_step(cmd, dry_run, extra_env=None):
    printable = " ".join(cmd)
    if dry_run:
        log(f"[dry-run] {printable}")
        return 0
    log(f"执行 {printable}")
    env = dict(os.environ)
    if extra_env:
        env.update(extra_env)
    return subprocess.call(cmd, cwd=os.path.dirname(HERE), env=env)


def reset_passwords(base, admin_token, dry_run):
    users = http("GET", base + "/api/system/users?page=1&size=200", token=admin_token)
    if users.get("code") != 0:
        log(f"拉取用户列表失败：{users.get('msg')}")
        return 1
    rows = (users.get("data") or {}).get("records") or []

    by_name = {row.get("username"): row.get("id") for row in rows}
    failed = 0
    for name in DEMO_USERS:
        uid = by_name.get(name)
        if not uid:
            log(f"{name}：账号不存在或已被删除，见 DEMO-ACCOUNTS.md 的「账号缺失怎么补」")
            failed += 1
            continue
        if dry_run:
            log(f"[dry-run] 复位 {name} 口令 -> {DEMO_PASSWORD}")
            continue
        res = http("POST", f"{base}/api/system/users/{uid}/reset-password?password={DEMO_PASSWORD}",
                   token=admin_token)
        if res.get("code") == 0:
            log(f"{name}：口令已复位")
        else:
            log(f"{name}：复位失败 {res.get('msg')}")
            failed += 1
    return failed


def verify_logins(base, dry_run):
    failed = 0
    for name in DEMO_USERS:
        if dry_run:
            log(f"[dry-run] 验证登录 {name}")
            continue
        data = login(base, name, DEMO_PASSWORD)
        if not data:
            log(f"{name}：登录失败")
            failed += 1
            continue
        menus = len((data.get("user") or {}).get("permissions") or [])
        log(f"{name}：登录正常，{data['user'].get('realName') or name} · 权限 {menus} 项")
    return failed


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base-url", default=os.environ.get("BASE_URL", "http://127.0.0.1:8088"))
    ap.add_argument("--admin", default=os.environ.get("LITEERP_USER", "admin"))
    ap.add_argument("--admin-password", default=os.environ.get("LITEERP_ADMIN_PASSWORD", ""))
    ap.add_argument("--baseline", help="基准备份包，给了就先恢复快照（H2 需先停服）")
    ap.add_argument("--seed", action="store_true", help="重建演示业务数据（seed_demo_business.py）")
    ap.add_argument("--dry-run", action="store_true", help="只打印步骤，不改任何数据")
    args = ap.parse_args()

    base = args.base_url.rstrip("/")

    if not args.admin_password:
        log("未提供管理员口令：用 --admin-password 或环境变量 LITEERP_ADMIN_PASSWORD 指定")
        return 1

    admin = login(base, args.admin, args.admin_password)
    if not admin:
        log(f"管理员 {args.admin} 登录失败，先确认口令或用 LITEERP_ADMIN_PASSWORD 指定")
        return 1
    log(f"管理员已登录：{base}")

    if args.baseline:
        if not os.path.isfile(args.baseline):
            log(f"找不到基准备份：{args.baseline}")
            return 1
        code = run_step([sys.executable, os.path.join(HERE, "restore.py"),
                         "--file", os.path.abspath(args.baseline), "--yes"], args.dry_run)
        if code != 0:
            log("恢复快照失败，流程中止（不要在半恢复的库上继续灌数据）")
            return 1
        # 恢复后进程内的连接不可用，重新登录一次再继续
        admin = login(base, args.admin, args.admin_password) if not args.dry_run else admin
        if not admin:
            log("恢复后管理员登录失败，请检查是否已按 restore.py 提示重启服务")
            return 1

    if args.seed:
        code = run_step([sys.executable, os.path.join(HERE, "seed_demo_business.py")], args.dry_run,
                        {"BASE_URL": base, "ERP_USER": args.admin, "ERP_PASSWORD": args.admin_password})
        if code != 0:
            log("演示数据重建失败（接口报错见上方输出）")
            return code

    failed = reset_passwords(base, admin["token"], args.dry_run)
    failed += verify_logins(base, args.dry_run)

    if failed:
        log(f"完成，但有 {failed} 项异常，见上方明细")
        return 1
    log("重置完成：演示账号口令与登录均正常")
    return 0


if __name__ == "__main__":
    sys.exit(main())