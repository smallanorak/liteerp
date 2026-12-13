"""全站页面扫查：桌面 1440 / 1024 与手机 390 三档宽度，逐页看横向溢出与脚本报错。"""
import re
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright
from config import BASE, USER, PWD, TENANT

SHOT = Path(__file__).parent
res = []

ROUTES = [
    ("#/dashboard", "经营看板"), ("#/wf/approvals", "审批中心"), ("#/wf/definitions", "审批流程"),
    ("#/system/org", "组织架构"), ("#/md/materials", "物料档案"), ("#/md/customers", "客户档案"),
    ("#/md/suppliers", "供应商档案"), ("#/md/warehouses", "仓库档案"),
    ("#/pur/orders", "采购订单"), ("#/pur/receipts", "采购入库"), ("#/pur/returns", "采购退货"),
    ("#/sal/orders", "销售订单"), ("#/sal/shipments", "销售出库"), ("#/sal/returns", "销售退货"),
    ("#/inv/stocks", "库存余额"), ("#/inv/batches", "批次余量"), ("#/inv/txns", "出入库流水"),
    ("#/inv/adjustments", "库存调整"), ("#/inv/transfers", "仓库调拨"),
    ("#/fin/arap", "应收应付"), ("#/fin/settlements", "收付款单"), ("#/fin/invoices", "发票台账"),
    ("#/fin/reports", "经营报表"), ("#/system/users", "用户管理"), ("#/system/roles", "角色权限"),
    ("#/system/audit", "审计日志"), ("#/system/settings", "系统设置"), ("#/system/tenants", "租户管理"),
    ("#/system/cs", "智能客服"),
]


def check(name, ok, detail=""):
    res.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (("  | " + str(detail)[:200]) if detail else ""), flush=True)


def goto(page, h):
    for _ in range(3):
        try:
            page.evaluate("x => { location.hash = x }", h)
        except Exception:
            page.wait_for_timeout(700)
            continue
        for _ in range(14):
            page.wait_for_timeout(320)
            try:
                if h.lstrip("#") in page.url:
                    break
            except Exception:
                continue
        try:
            page.wait_for_load_state("networkidle", timeout=5000)
        except Exception:
            pass
        page.wait_for_timeout(700)
        try:
            if h.lstrip("#") in page.url:
                return True
        except Exception:
            continue
    return False


def safe(page, expr, default=None):
    """Vite 首次进入新路由会重新预构建依赖并整页刷新，evaluate 可能撞上上下文销毁，重试即可。"""
    for _ in range(4):
        try:
            return page.evaluate(expr)
        except Exception:
            page.wait_for_timeout(900)
            try:
                page.wait_for_load_state("networkidle", timeout=4000)
            except Exception:
                pass
    return default


def login(page):
    page.goto(BASE + "/#/login", wait_until="networkidle")
    page.get_by_placeholder("admin").fill(USER)
    page.get_by_placeholder("请输入密码").fill(PWD)
    page.get_by_placeholder("demo").fill(TENANT)
    page.get_by_role("button", name=re.compile("登")).click()
    # 窄屏登录后路由守卫会把人送到 /m，两种落点都算登录成功
    for _ in range(40):
        page.wait_for_timeout(400)
        try:
            if "dashboard" in page.url or page.url.rstrip("/").endswith("#/m"):
                break
        except Exception:
            continue
    page.wait_for_timeout(1500)


def sweep(width, height, tag, routes):
    b = sync_playwright().start().chromium.launch(channel="msedge", headless=True)
    ctx = b.new_context(viewport={"width": width, "height": height}, locale="zh-CN")
    errs = []
    page = ctx.new_page()
    page.on("console", lambda m: errs.append(f"[{m.type}] {m.text[:160]}") if m.type == "error" else None)
    page.on("pageerror", lambda e: errs.append(f"[pageerror] {e}"))
    login(page)
    for h, name in routes:
        errs.clear()
        if not goto(page, h):
            check(f"{tag} {name} 打开", False, "导航失败")
            continue
        of = safe(page, "() => document.documentElement.scrollWidth - document.documentElement.clientWidth", -1)
        txt = safe(page, "() => document.body.innerText", "")
        check(f"{tag} {name} 溢出<=0", of <= 0, of)
        check(f"{tag} {name} 有内容", len(txt.strip()) > 30, len(txt))
        check(f"{tag} {name} 无报错", not errs, errs[:2])
        page.screenshot(path=str(SHOT / f"sweep-{tag}-{h.split('/')[-1]}.png"))
    ctx.close()
    b.close()


mode = sys.argv[1] if len(sys.argv) > 1 else "desktop"
if mode == "desktop":
    sweep(1440, 900, "1440", ROUTES)
elif mode == "laptop":
    sweep(1024, 768, "1024", ROUTES)
elif mode == "mobile":
    sweep(390, 844, "390", [("#/m", "移动首页"), ("#/m/stock", "移动库存"), ("#/m/tasks", "移动待办"),
                            ("#/m/receive", "待收货"), ("#/m/ship", "待发货"), ("#/m/me", "我的")])

fails = [r for r in res if not r[1]]
print("\n==== %s 扫查：%d 条，通过 %d，失败 %d ====" % (mode, len(res), len(res) - len(fails), len(fails)))
for n, _, d in fails:
    print("  FAIL", n, "|", d[:160])
sys.exit(1 if fails else 0)