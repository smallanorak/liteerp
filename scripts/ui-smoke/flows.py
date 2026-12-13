"""LiteERP 本地交互流程与可访问性审计（桌面端）。"""
import re
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright
from config import BASE, USER, PWD, TENANT

SHOT = Path(__file__).parent
res = []


def check(name, ok, detail=""):
    res.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (("  | " + str(detail)[:300]) if detail else ""), flush=True)


def login(page):
    page.goto(BASE + "/#/login", wait_until="networkidle")
    page.get_by_placeholder("admin").fill(USER)
    page.get_by_placeholder("请输入密码").fill(PWD)
    page.get_by_placeholder("demo").fill(TENANT)
    page.get_by_role("button", name=re.compile("登")).click()
    page.wait_for_url(re.compile("dashboard"), timeout=15000)
    page.wait_for_timeout(1500)


def goto(page, h):
    for _ in range(3):
        try:
            page.evaluate("x => { location.hash = x }", h)
        except Exception:
            page.wait_for_timeout(700)
            continue
        for _ in range(16):
            page.wait_for_timeout(350)
            try:
                if h.lstrip("#") in page.url:
                    break
            except Exception:
                continue
        try:
            page.wait_for_load_state("networkidle", timeout=5000)
        except Exception:
            pass
        page.wait_for_timeout(600)
        try:
            if h.lstrip("#") in page.url:
                return
        except Exception:
            continue
    raise RuntimeError("导航失败 " + h)


def toasts(page):
    return page.evaluate("() => Array.from(document.querySelectorAll('.el-message')).map(e=>e.innerText.trim()).join(' | ')")


with sync_playwright() as p:
    b = p.chromium.launch(channel="msedge", headless=True)
    ctx = b.new_context(viewport={"width": 1440, "height": 900}, locale="zh-CN")
    errs = []
    page = ctx.new_page()
    page.on("console", lambda m: errs.append(f"[{m.type}] {m.text}") if m.type == "error" else None)
    page.on("pageerror", lambda e: errs.append(f"[pageerror] {e}"))
    login(page)

    # F1 删除二次确认：点取消应保留行
    goto(page, "#/pur/orders")
    n0 = page.locator(".el-table__body tbody tr").count()
    page.locator(".row-actions__more").first.click()
    page.wait_for_timeout(600)
    page.locator(".el-popper:visible").get_by_text("删除", exact=True).click()
    page.wait_for_timeout(800)
    box = page.locator(".el-message-box:visible, .el-dialog:visible")
    check("F1 删除有二次确认", box.count() >= 1, box.count())
    if box.count():
        txt = box.first.inner_text().replace("\n", "/")
        check("F1 确认框文案提到不可恢复或删除", "删除" in txt, txt[:80])
        page.get_by_role("button", name=re.compile("取消")).first.click()
        page.wait_for_timeout(900)
        n1 = page.locator(".el-table__body tbody tr").count()
        check("F1 取消后行数不变", n0 == n1, f"{n0} -> {n1}")

    # F2 批量提交审批
    goto(page, "#/pur/orders")
    page.get_by_placeholder("单号 / 供应商").fill("")
    page.get_by_role("button", name="查询").click()
    page.wait_for_timeout(1200)
    boxes = page.locator(".el-table__body .el-checkbox")
    draft_rows = []
    rows = page.locator(".el-table__body tbody tr")
    for i in range(min(rows.count(), 20)):
        if "草稿" in rows.nth(i).inner_text():
            draft_rows.append(i)
    check("F2 列表里有草稿单可批量提交", len(draft_rows) > 0, len(draft_rows))
    if draft_rows:
        rows.nth(draft_rows[0]).locator(".el-checkbox").click()
        page.wait_for_timeout(400)
        btn = page.get_by_role("button", name="批量提交审批")
        check("F2 勾选后批量按钮可用", btn.is_enabled(), btn.is_disabled())
        btn.click()
        page.wait_for_timeout(2500)
        msg = toasts(page)
        check("F2 批量提交有结果反馈", bool(msg), msg)

    # F3 打印页
    goto(page, "#/pur/orders")
    first_no = page.locator(".el-table__body tbody tr td:nth-child(2) .cell").first.inner_text().strip()
    row_id = page.evaluate("""() => {
        const tr = document.querySelector('.el-table__body tbody tr')
        return tr ? tr.getAttribute('data-row-key') || '' : ''
    }""")
    if row_id:
        page.goto(f"{BASE}/#/print/purchase/{row_id}", wait_until="networkidle")
        page.wait_for_timeout(1500)
        body = page.inner_text("body")
        check("F3 打印页有单据内容", first_no[:6] in body or "采购" in body, body[:80].replace("\n", "/"))
        check("F3 打印页无横向溢出", page.evaluate(
            "() => document.documentElement.scrollWidth - document.documentElement.clientWidth") <= 0)

    # F4 主题持久化
    goto(page, "#/dashboard")
    page.get_by_role("button", name="浅色").click()
    page.wait_for_timeout(400)
    page.get_by_role("menuitem", name="深色").click()
    page.wait_for_timeout(1200)
    page.reload(wait_until="networkidle")
    page.wait_for_timeout(1500)
    theme = page.evaluate("() => document.documentElement.getAttribute('data-theme')")
    check("F4 深色主题刷新后保持", theme == "dark", theme)
    # 还原浅色
    try:
        page.get_by_role("button", name="深色").click()
        page.wait_for_timeout(400)
        page.get_by_role("menuitem", name="浅色").click()
        page.wait_for_timeout(800)
    except Exception:
        pass

    # F5 列设置持久化
    goto(page, "#/pur/orders")
    page.get_by_role("button", name="列设置").click()
    page.wait_for_timeout(700)
    boxes = page.locator(".el-popper:visible .el-checkbox")
    idx = next((i for i in range(boxes.count()) if "收货仓库" in boxes.nth(i).inner_text()), None)
    if idx is not None:
        boxes.nth(idx).click()
        page.wait_for_timeout(700)
        page.mouse.click(700, 320)
        page.wait_for_timeout(500)
        page.reload(wait_until="networkidle")
        page.wait_for_timeout(2200)
        heads = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
        check("F5 列设置刷新后仍隐藏", "收货仓库" not in heads, heads)
        page.get_by_role("button", name="列设置").click()
        page.wait_for_timeout(600)
        page.get_by_role("button", name=re.compile("恢复默认")).click()
        page.wait_for_timeout(700)
        page.mouse.click(700, 320)
    else:
        check("F5 列设置含收货仓库", False)

    # F6 弹窗可访问性：名字与 Esc
    goto(page, "#/pur/orders")
    trigger = page.get_by_role("button", name="新建采购订单")
    trigger.click()
    page.wait_for_timeout(1200)
    dlg = page.locator(".el-dialog:visible")
    aria = dlg.locator("xpath=ancestor::div[contains(@class,'el-overlay-dialog')][1]").evaluate(
        "el => ({role: el.getAttribute('role'), label: el.getAttribute('aria-label'), modal: el.getAttribute('aria-modal')})")
    check("F6 弹窗有可访问名称", bool(aria.get("label") or aria.get("role") == "dialog"), aria)
    focus_in = page.evaluate("() => { const d=document.querySelector('.el-dialog'); return d ? d.contains(document.activeElement) : false }")
    check("F6 打开后焦点在弹窗内", focus_in, focus_in)
    page.keyboard.press("Escape")
    page.wait_for_timeout(900)
    check("F6 Esc 能关闭弹窗", page.locator(".el-dialog:visible").count() == 0)
    check("F6 关闭后焦点回到触发按钮", page.evaluate(
        "() => document.activeElement && document.activeElement.innerText || ''").strip().startswith("新建采购订单"),
        page.evaluate("() => document.activeElement && document.activeElement.innerText"))

    # F7 图标按钮可访问名审计
    goto(page, "#/pur/orders")
    unnamed = page.evaluate("""() => {
        const btns = Array.from(document.querySelectorAll('button'))
        return btns.filter(b => {
            const name = (b.innerText || '').trim() || b.getAttribute('aria-label') || b.getAttribute('title') || ''
            return !name
        }).map(b => b.outerHTML.slice(0, 110))
    }""")
    check("F7 列表页没有无名按钮", len(unnamed) == 0, unnamed[:3])

    check("F9 交互流程无脚本报错", not errs, errs[:3])
    ctx.close()
    b.close()

fails = [r for r in res if not r[1]]
print("\n==== 流程与可访问性：%d 条，通过 %d，失败 %d ====" % (len(res), len(res) - len(fails), len(fails)))
for n, _, d in fails:
    print("  FAIL", n, "|", d[:200])
sys.exit(1 if fails else 0)