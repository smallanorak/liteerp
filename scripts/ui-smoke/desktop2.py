"""LiteERP 本地桌面端复测：日期筛选真实过滤、清空区间、审批中心/主数据语义、销售订单、横向溢出。"""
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


def login(page):
    page.goto(BASE + "/#/login", wait_until="networkidle")
    page.get_by_placeholder("admin").fill(USER)
    page.get_by_placeholder("请输入密码").fill(PWD)
    page.get_by_placeholder("demo").fill(TENANT)
    page.get_by_role("button", name=re.compile("登")).click()
    page.wait_for_url(re.compile("dashboard"), timeout=15000)
    page.wait_for_timeout(1200)


def goto(page, h):
    """hash 导航 + 等页面稳定。Vite 首次加载新路由会重新预构建依赖并整页刷新，必须容忍这一下。"""
    for attempt in range(3):
        try:
            page.evaluate("h => { location.hash = h }", h)
        except Exception:
            page.wait_for_timeout(800)
            continue
        for _ in range(16):
            page.wait_for_timeout(400)
            try:
                if h.lstrip('#') in page.url:
                    break
            except Exception:
                continue
        try:
            page.wait_for_load_state("networkidle", timeout=6000)
        except Exception:
            pass
        page.wait_for_timeout(700)
        try:
            if h.lstrip('#') in page.url:
                return
        except Exception:
            continue
    raise RuntimeError("导航失败: " + h)


def col_index(page, title):
    heads = page.eval_on_selector_all(".el-table__header th .cell", "els=>els.map(e=>e.innerText.trim())")
    return heads.index(title) + 1 if title in heads else None


def rows_in_col(page, idx):
    return page.eval_on_selector_all(
        f".el-table__body tbody tr td:nth-child({idx}) .cell", "els=>els.map(e=>e.innerText.trim())")


with sync_playwright() as p:
    b = p.chromium.launch(channel="msedge", headless=True)
    ctx = b.new_context(viewport={"width": 1440, "height": 900}, locale="zh-CN")
    errs = []
    page = ctx.new_page()
    page.on("console", lambda m: errs.append(f"[{m.type}] {m.text}") if m.type == "error" else None)
    page.on("pageerror", lambda e: errs.append(f"[pageerror] {e}"))
    login(page)

    # --- 日期区间：本月真实过滤 ---
    goto(page, "#/pur/orders")
    di = col_index(page, "下单日期")
    all_dates = rows_in_col(page, di)
    page.get_by_placeholder("开始日期").click()
    page.wait_for_timeout(700)
    page.locator(".el-picker-panel__shortcut", has_text="本月").first.click()
    page.wait_for_timeout(900)
    page.get_by_role("button", name="查询").click()
    page.wait_for_timeout(1600)
    month_dates = rows_in_col(page, di)
    bad = [d for d in month_dates if not d.startswith("2026-12")]
    check(f"R1 本月筛选：{len(month_dates)} 行全在 2026-12", bool(month_dates) and not bad, bad[:4])
    check("R1 未筛选时同列日期全部可读", bool(all_dates), all_dates[:3])

    # 区间外日期校验：换「上月」
    page.get_by_placeholder("开始日期").click()
    page.wait_for_timeout(600)
    page.locator(".el-picker-panel__shortcut", has_text="上月").first.click()
    page.wait_for_timeout(900)
    page.get_by_role("button", name="查询").click()
    page.wait_for_timeout(1600)
    prev_dates = rows_in_col(page, di)
    bad2 = [d for d in prev_dates if not d.startswith("2026-11")]
    check(f"R2 上月筛选：{len(prev_dates)} 行全在 2026-11", not bad2, bad2[:4])

    # 清空区间
    page.get_by_placeholder("开始日期").hover()
    page.wait_for_timeout(300)
    clr = page.locator(".date-range .el-range__close-icon")
    check("R3 有清除按钮", clr.count() > 0, clr.count())
    if clr.count():
        clr.first.click(force=True)
        page.wait_for_timeout(600)
        page.get_by_role("button", name="查询").click()
        page.wait_for_timeout(1600)
        back = rows_in_col(page, di)
        check("R3 清空后行数回升", len(back) > len(prev_dates), f"{len(prev_dates)} -> {len(back)}")

    # --- 采购入库状态筛选 ---
    goto(page, "#/pur/receipts")
    sels = page.locator(".page-toolbar .el-select")
    check("R4 入库列表有状态下拉", sels.count() >= 1, sels.count())
    if sels.count():
        sels.first.click()
        page.wait_for_timeout(700)
        opts = page.locator(".el-popper:visible .el-select-dropdown__item")
        names = [opts.nth(i).inner_text().strip() for i in range(opts.count())]
        check("R4 状态项四档", len(names) == 4, names)
        opts.filter(has_text="已入库").first.click()
        page.wait_for_timeout(600)
        page.get_by_role("button", name="查询").click()
        page.wait_for_timeout(1500)
        st = rows_in_col(page, col_index(page, "状态"))
        check("R4 状态过滤生效", st and all(s == "已入库" for s in st), st[:5])

    # --- 审批中心 / 主数据语义 ---
    goto(page, "#/wf/approvals")
    check("R5 审批中心 role=region", page.locator("[role=region][aria-label='审批中心']").count() == 1,
          page.evaluate("() => Array.from(document.querySelectorAll('[role=region]')).map(e=>e.getAttribute('aria-label'))"))
    goto(page, "#/md/materials")
    labels = page.evaluate("() => Array.from(document.querySelectorAll('[role=region]')).map(e=>e.getAttribute('aria-label'))")
    check("R5 主数据表 role=region", any("档案列表" in (l or "") for l in labels), labels)
    check("R5 主数据 aria-busy 存在", page.evaluate(
        "() => { const r=document.querySelector('[role=region]'); return r && r.getAttribute('aria-busy') }") in ("true", "false"))

    # --- 销售订单三键 + 保存并提交 ---
    goto(page, "#/sal/orders")
    page.get_by_role("button", name="新建销售订单").click()
    page.wait_for_timeout(1200)
    dlg = page.locator(".el-dialog:visible")
    btns = [x.strip() for x in dlg.locator(".el-dialog__footer").inner_text().split("\n") if x.strip()]
    check("R6 销售弹窗三键", btns == ["取消", "保存草稿", "保存并提交"], btns)

    dlg.locator(".el-form-item:has-text('客户') .el-select").first.click()
    page.wait_for_timeout(700)
    opts = page.locator(".el-popper:visible .el-select-dropdown__item")
    if opts.count():
        opts.first.click()
    page.wait_for_timeout(400)
    row = dlg.locator(".items-table tbody tr").first
    row.locator(".el-select").first.click()
    page.wait_for_timeout(1000)
    opts = page.locator(".el-popper:visible .el-select-dropdown__item")
    if opts.count():
        opts.first.click()
    page.wait_for_timeout(500)
    nums = row.locator(".el-input-number input")
    nums.nth(0).fill("2")
    nums.nth(0).press("Tab")
    page.wait_for_timeout(300)
    nums.nth(1).fill("88")
    nums.nth(1).press("Tab")
    page.wait_for_timeout(400)
    dlg.get_by_role("button", name="保存并提交").click()
    page.wait_for_timeout(1800)
    msg = page.evaluate("() => Array.from(document.querySelectorAll('.el-message')).map(e=>e.innerText.trim()).join(' | ')")
    check("R6 销售保存并提交有反馈", bool(msg) and ("审批" in msg or "确认" in msg or "草稿" in msg), msg)
    page.screenshot(path=str(SHOT / "d-sales-submit.png"))

    # --- 横向溢出（重试规避导航中断） ---
    for h, name in [("#/pur/orders", "采购订单"), ("#/dashboard", "看板"), ("#/sal/orders", "销售订单"), ("#/fin/arap", "应收应付")]:
        try:
            goto(page, h)
            of = page.evaluate("() => document.documentElement.scrollWidth - document.documentElement.clientWidth")
            check(f"R7 {name} 1440 无横向溢出", of <= 0, of)
        except Exception as e:
            check(f"R7 {name} 横向溢出检查", False, repr(e)[:120])

    check("R9 无脚本报错", not errs, errs[:3])
    ctx.close()
    b.close()

fails = [r for r in res if not r[1]]
print("\n==== 复测：%d 条，通过 %d，失败 %d ====" % (len(res), len(res) - len(fails), len(fails)))
for n, _, d in fails:
    print("  FAIL", n, "|", d[:180])
sys.exit(1 if fails else 0)