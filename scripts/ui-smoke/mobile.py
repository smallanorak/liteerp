"""LiteERP 本地移动端走查：390x844 触摸视口，覆盖首页/库存/待办/收货/我的与登录页。"""
import re
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright
from config import BASE, USER, PWD, TENANT

SHOT = Path(__file__).parent
res = []


def check(name, ok, detail=""):
    res.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (("  | " + str(detail)[:240]) if detail else ""), flush=True)


def goto(page, h):
    for _ in range(3):
        try:
            page.evaluate("x => { location.hash = x }", h)
        except Exception:
            page.wait_for_timeout(800)
            continue
        for _ in range(16):
            page.wait_for_timeout(400)
            try:
                if h.lstrip("#") in page.url or (h == "#/m" and page.url.endswith("#/m")):
                    break
            except Exception:
                continue
        try:
            page.wait_for_load_state("networkidle", timeout=6000)
        except Exception:
            pass
        page.wait_for_timeout(800)
        try:
            if h.lstrip("#") in page.url or (h == "#/m" and page.url.endswith("#/m")):
                return
        except Exception:
            continue
    raise RuntimeError("导航失败 " + h)


def overflow(page):
    return page.evaluate("() => document.documentElement.scrollWidth - document.documentElement.clientWidth")


with sync_playwright() as p:
    b = p.chromium.launch(channel="msedge", headless=True)
    ctx = b.new_context(viewport={"width": 390, "height": 844}, device_scale_factor=2,
                        is_mobile=True, has_touch=True, locale="zh-CN",
                        user_agent="Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1")
    errs = []
    page = ctx.new_page()
    page.on("console", lambda m: errs.append(f"[{m.type}] {m.text}") if m.type == "error" else None)
    page.on("pageerror", lambda e: errs.append(f"[pageerror] {e}"))

    # 移动端登录页
    page.goto(BASE + "/#/login", wait_until="networkidle")
    check("M1 登录页 390 宽无横向溢出", overflow(page) <= 0, overflow(page))
    page.screenshot(path=str(SHOT / "m-login.png"))
    page.get_by_placeholder("admin").fill(USER)
    page.get_by_placeholder("请输入密码").fill(PWD)
    page.get_by_placeholder("demo").fill(TENANT)
    page.get_by_role("button", name=re.compile("登")).click()
    page.wait_for_timeout(2500)
    check("M1 登录后落到移动端", page.url.rstrip("/").endswith("#/m"), page.url)

    # 移动首页
    goto(page, "#/m")
    check("M2 移动首页标题", "移动" in page.title() or "LiteERP" in page.title(), page.title())
    check("M2 首页无横向溢出", overflow(page) <= 0, overflow(page))
    check("M2 首页无桌面侧栏", page.locator(".el-menu--vertical, .sidebar, aside.el-aside").count() == 0,
          page.locator("aside").count())
    page.screenshot(path=str(SHOT / "m-home.png"))

    # 底部导航可点区域
    tabs = page.locator(".mobile-nav .mobile-nav-item")
    if tabs.count():
        sizes = []
        for i in range(min(tabs.count(), 5)):
            bb = tabs.nth(i).bounding_box()
            if bb:
                sizes.append((round(bb["width"]), round(bb["height"])))
        ok = all(h >= 40 for _, h in sizes)
        check("M2 底部导航高度 >= 40", ok, sizes)
    else:
        check("M2 底部导航存在", False, "未找到 tabbar 选择器")

    # 库存 / 待办 / 收货 / 我的
    for h, name in [("#/m/stock", "库存"), ("#/m/tasks", "待办"), ("#/m/receive", "待收货"), ("#/m/me", "我的")]:
        try:
            goto(page, h)
            of = overflow(page)
            check(f"M3 {name} 页无横向溢出", of <= 0, of)
            txt = page.inner_text("body")
            check(f"M3 {name} 页有内容", len(txt) > 40, txt[:60].replace("\n", "/"))
            page.screenshot(path=str(SHOT / f"m-{h.split('/')[-1]}.png"))
        except Exception as e:
            check(f"M3 {name} 页", False, repr(e)[:120])

    # 收货详情：点第一条进详情
    try:
        goto(page, "#/m/receive")
        rows = page.locator(".doc-card")
        clicked = False
        for i in range(min(rows.count(), 8)):
            t = rows.nth(i).inner_text().strip()
            if "RK" in t or "CG" in t:
                rows.nth(i).click()
                clicked = True
                break
        page.wait_for_timeout(2000)
        check("M4 能进入收货详情", clicked and ("/m/receive/" in page.url), page.url)
        if "/m/receive/" in page.url:
            check("M4 详情页无横向溢出", overflow(page) <= 0, overflow(page))
            body = page.inner_text("body")
            check("M4 详情有确认动作", any(k in body for k in ("确认收货", "收货", "提交")), body[:80].replace("\n", "/"))
            page.screenshot(path=str(SHOT / "m-receive-detail.png"))
    except Exception as e:
        check("M4 收货详情", False, repr(e)[:150])

    # 扫码页（相机权限拿不到也要能给出提示而不是白屏）
    try:
        goto(page, "#/m/scan")
        body = page.inner_text("body")
        check("M5 扫码页有降级提示", len(body.strip()) > 20, body[:80].replace("\n", "/"))
        page.screenshot(path=str(SHOT / "m-scan.png"))
    except Exception as e:
        check("M5 扫码页", False, repr(e)[:120])

    check("M9 移动端无脚本报错", not errs, errs[:3])
    ctx.close()
    b.close()

fails = [r for r in res if not r[1]]
print("\n==== 移动端：%d 条，通过 %d，失败 %d ====" % (len(res), len(res) - len(fails), len(fails)))
for n, _, d in fails:
    print("  FAIL", n, "|", d[:180])
sys.exit(1 if fails else 0)