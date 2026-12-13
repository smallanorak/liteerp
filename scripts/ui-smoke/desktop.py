"""LiteERP 本地桌面端走查：登录、列表筛选、弹窗三键、可访问性、主题。

独立步骤 + 失败不中断；每条打印 PASS / FAIL，最后汇总。
"""
import re
import sys
import traceback
from pathlib import Path

from playwright.sync_api import sync_playwright
from config import BASE, USER, PWD, TENANT

SHOT = Path(__file__).parent
results = []
steps = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), str(detail)))
    print(("PASS  " if ok else "FAIL  ") + name + (("  | " + str(detail)[:240]) if detail else ""), flush=True)


def step(fn):
    steps.append(fn)
    return fn


def watch(page, bucket):
    page.on("console", lambda m: bucket.append(f"[{m.type}] {m.text}") if m.type == "error" else None)
    page.on("pageerror", lambda e: bucket.append(f"[pageerror] {e}"))
    page.on("requestfailed", lambda r: bucket.append(f"[reqfail] {r.url}"))


def login(page):
    page.goto(BASE + "/#/login", wait_until="networkidle")
    page.get_by_placeholder("admin").fill(USER)
    page.get_by_placeholder("请输入密码").fill(PWD)
    page.get_by_placeholder("demo").fill(TENANT)
    page.get_by_role("button", name=re.compile("登")).click()
    page.wait_for_url(re.compile("dashboard"), timeout=15000)
    page.wait_for_timeout(1500)


def goto(page, h):
    page.evaluate("h => { location.hash = h }", h)
    page.wait_for_timeout(1500)


def toasts(page):
    return page.evaluate(
        "() => Array.from(document.querySelectorAll('.el-message')).map(e=>e.innerText.trim()).join(' | ')")


def fill_order(dlg):
    """供应商 + 一行明细（物料/数量/单价），返回是否都填上了。"""
    dlg.locator(".el-form-item:has-text('供应商') .el-select").first.click()
    dlg.page.wait_for_timeout(700)
    opts = dlg.page.locator(".el-popper:visible .el-select-dropdown__item")
    if not opts.count():
        return False
    opts.first.click()
    dlg.page.wait_for_timeout(400)

    row = dlg.locator(".items-table tbody tr").first
    row.locator(".el-select").first.click()
    dlg.page.wait_for_timeout(900)
    opts = dlg.page.locator(".el-popper:visible .el-select-dropdown__item")
    if not opts.count():
        row.locator(".el-select input").first.fill("0")
        dlg.page.wait_for_timeout(1200)
        opts = dlg.page.locator(".el-popper:visible .el-select-dropdown__item")
    if not opts.count():
        return False
    opts.first.click()
    dlg.page.wait_for_timeout(500)

    nums = row.locator(".el-input-number input")
    nums.nth(0).fill("3")
    nums.nth(0).press("Tab")
    dlg.page.wait_for_timeout(300)
    nums.nth(1).fill("12.5")
    nums.nth(1).press("Tab")
    dlg.page.wait_for_timeout(400)
    return True


def main():
    with sync_playwright() as p:
        browser = p.chromium.launch(channel="msedge", headless=True)
        ctx = browser.new_context(viewport={"width": 1440, "height": 900}, locale="zh-CN")
        errs = []
        page = ctx.new_page()
        watch(page, errs)

        for fn in steps:
            try:
                fn(page, errs)
            except Exception as e:
                check(fn.__name__ + " 步骤异常", False, repr(e)[:200] + " @ " + traceback.format_exc().splitlines()[-2])
                try:
                    page.keyboard.press("Escape")
                except Exception:
                    pass

        check("D99 全流程无脚本报错", not errs, errs[:3])
        ctx.close()
        browser.close()

    fails = [r for r in results if not r[1]]
    print("\n==== 桌面端：%d 条，通过 %d，失败 %d ====" % (len(results), len(results) - len(fails), len(fails)))
    for n, _, d in fails:
        print("  FAIL", n, "|", d[:180])
    return 1 if fails else 0


@step
def d_login(page, errs):
    page.goto(BASE + "/#/login", wait_until="networkidle")
    check("D1 登录页标题", "LiteERP" in page.title(), page.title())
    check("D1 登录页无脚本报错", not errs, errs)
    errs.clear()
    login(page)
    check("D2 登录进入看板", "dashboard" in page.url, page.url)
    page.screenshot(path=str(SHOT / "d-dashboard.png"))


@step
def d_list_semantics(page, errs):
    goto(page, "#/pur/orders")
    region = page.locator("[role=region][aria-label='采购订单列表']")
    check("D3 列表 role=region + aria-label", region.count() == 1, region.count())
    check("D3 aria-busy 存在", region.get_attribute("aria-busy") in ("true", "false"), region.get_attribute("aria-busy"))
    check("D4 开始日期占位", page.get_by_placeholder("开始日期").count() >= 1)
    check("D4 结束日期占位", page.get_by_placeholder("结束日期").count() >= 1)
    page.get_by_placeholder("开始日期").click()
    page.wait_for_timeout(700)
    sc = page.locator(".el-picker-panel__shortcut")
    names = [sc.nth(i).inner_text().strip() for i in range(sc.count())]
    check("D4 快捷项五项且文案正确", names == ["今日", "本周", "本月", "上月", "近三个月"], names)
    sc.nth(2).click()
    page.wait_for_timeout(1000)
    page.get_by_role("button", name="查询").click()
    page.wait_for_timeout(1500)
    heads = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
    di = heads.index("下单日期") + 1
    dates = page.eval_on_selector_all(
        f".el-table__body tbody tr td:nth-child({di}) .cell", "els => els.map(e => e.innerText.trim())")
    bad = [d for d in dates if not d.startswith("2026-12")]
    check(f"D5 本月筛选后 {len(dates)} 行全在 2026-12", bool(dates) and not bad, bad[:5])
    page.screenshot(path=str(SHOT / "d-orders-month.png"))
    # 清空区间后行数应恢复
    page.get_by_placeholder("开始日期").hover()
    page.wait_for_timeout(200)
    clr = page.locator(".date-range .el-range__close-icon")
    if clr.count():
        clr.first.click(force=True)
        page.wait_for_timeout(400)
        page.get_by_role("button", name="查询").click()
        page.wait_for_timeout(1200)
        n2 = page.eval_on_selector_all(f".el-table__body tbody tr td:nth-child({di}) .cell",
                                       "els => els.map(e => e.innerText.trim())")
        check("D5 清空区间后行数回升", len(n2) >= len(dates), f"{len(dates)} -> {len(n2)}")


@step
def d_column_setting(page, errs):
    goto(page, "#/pur/orders")
    btn = page.get_by_role("button", name="列设置")
    check("D7 列设置 aria-haspopup=true", btn.get_attribute("aria-haspopup") == "true", btn.get_attribute("aria-haspopup"))
    check("D7 列设置 aria-expanded=false", btn.get_attribute("aria-expanded") == "false", btn.get_attribute("aria-expanded"))
    btn.click()
    page.wait_for_timeout(700)
    check("D7 展开 aria-expanded=true", btn.get_attribute("aria-expanded") == "true", btn.get_attribute("aria-expanded"))
    heads_before = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
    boxes = page.locator(".el-popper:visible .el-checkbox")
    idx = next((i for i in range(boxes.count()) if "供应商" in boxes.nth(i).inner_text()), None)
    if idx is None:
        check("D7 弹层含供应商勾选项", False, [boxes.nth(i).inner_text() for i in range(boxes.count())])
        return
    boxes.nth(idx).click()
    page.wait_for_timeout(900)
    heads_after = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
    check("D7 取消勾选后表头列消失", "供应商" in heads_before and "供应商" not in heads_after, heads_after)
    page.get_by_role("button", name=re.compile("恢复默认")).click()
    page.wait_for_timeout(900)
    heads_reset = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
    check("D7 恢复默认后列回来", "供应商" in heads_reset, heads_reset)
    page.mouse.click(700, 320)
    page.wait_for_timeout(500)
    check("D7 收起 aria-expanded=false", btn.get_attribute("aria-expanded") == "false", btn.get_attribute("aria-expanded"))


@step
def d_row_more(page, errs):
    goto(page, "#/pur/orders")
    more = page.locator(".row-actions__more").first
    check("D8 更多按钮初始 false", more.get_attribute("aria-expanded") == "false", more.get_attribute("aria-expanded"))
    more.click()
    page.wait_for_timeout(700)
    check("D8 展开后 true", more.get_attribute("aria-expanded") == "true", more.get_attribute("aria-expanded"))
    items = page.eval_on_selector_all(".el-popper:visible", "els=>els.map(e=>e.innerText.replace(/\\n/g,'/'))")
    check("D8 弹层有菜单项", any("明细" in s for s in items), items)
    page.mouse.click(700, 320)
    page.wait_for_timeout(700)
    check("D8 收起后 false", more.get_attribute("aria-expanded") == "false", more.get_attribute("aria-expanded"))


@step
def d_dialog_three_keys(page, errs):
    goto(page, "#/pur/orders")
    page.get_by_role("button", name="新建采购订单").click()
    page.wait_for_timeout(1200)
    dlg = page.locator(".el-dialog:visible")
    btns = [b.strip() for b in dlg.locator(".el-dialog__footer").inner_text().split("\n") if b.strip()]
    check("D9 弹窗 footer 三键", btns == ["取消", "保存草稿", "保存并提交"], btns)
    page.screenshot(path=str(SHOT / "d-dialog.png"))

    # 空表单直接保存并提交，应拦住并留在弹窗
    dlg.get_by_role("button", name="保存并提交").click()
    page.wait_for_timeout(1200)
    msg = toasts(page)
    check("D9 空表单被校验拦住", ("请选择供应商" in msg or "请补全明细行" in msg) and page.locator(".el-dialog:visible").count() == 1, msg)

    ok = fill_order(dlg)
    check("D9 明细填写成功", ok)
    dlg.get_by_role("button", name="保存草稿").click()
    page.wait_for_timeout(2000)
    msg = toasts(page)
    check("D9 保存草稿提示", "已保存草稿" in msg, msg)
    check("D9 保存后弹窗关闭", page.locator(".el-dialog:visible").count() == 0)


@step
def d_save_and_submit(page, errs):
    goto(page, "#/pur/orders")
    page.get_by_role("button", name="新建采购订单").click()
    page.wait_for_timeout(1200)
    dlg = page.locator(".el-dialog:visible")
    check("D10 明细填写成功", fill_order(dlg))
    dlg.get_by_role("button", name="保存并提交").click()
    page.wait_for_timeout(3000)
    msg = toasts(page)
    check("D10 给出下一步文案", ("已确认" in msg) or ("已提交审批" in msg), msg)
    page.wait_for_timeout(500)
    page.screenshot(path=str(SHOT / "d-after-submit.png"))


@step
def d_theme(page, errs):
    goto(page, "#/dashboard")
    page.get_by_role("button", name="浅色").click()
    page.wait_for_timeout(500)
    page.get_by_role("menuitem", name="深色").click()
    page.wait_for_timeout(1500)
    bg = page.evaluate("() => getComputedStyle(document.body).backgroundColor")
    check("D11 深色生效", bg not in ("rgb(255, 255, 255)", "rgba(0, 0, 0, 0)"), bg)
    ov = page.evaluate("() => getComputedStyle(document.documentElement).getPropertyValue('--el-bg-color-overlay').trim()")
    check("D11 深色弹窗底色为实色", ov.startswith("#") or "rgba(0, 0, 0, 0)" not in ov, ov)
    page.screenshot(path=str(SHOT / "d-dark.png"))
    page.get_by_role("button", name="深色").click()
    page.wait_for_timeout(400)
    page.get_by_role("menuitem", name="浅色").click()
    page.wait_for_timeout(1000)
    bg2 = page.evaluate("() => getComputedStyle(document.body).backgroundColor")
    check("D11 切回浅色", bg2 != bg, bg2)


@step
def d_approvals(page, errs):
    goto(page, "#/wf/approvals")
    check("D12 审批中心 role=region", page.locator("[role=region][aria-label='审批中心']").count() == 1)
    goto(page, "#/md/materials")
    check("D12 主数据表 role=region", page.locator("[role=region]").count() >= 1)


@step
def d_overflow(page, errs):
    for h, name in [("#/pur/orders", "采购订单"), ("#/dashboard", "看板"), ("#/sal/orders", "销售订单")]:
        goto(page, h)
        of = page.evaluate("() => document.documentElement.scrollWidth - document.documentElement.clientWidth")
        check(f"D13 1440 宽 {name} 无横向溢出", of <= 0, of)


sys.exit(main())