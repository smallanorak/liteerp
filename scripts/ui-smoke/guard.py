import re
from playwright.sync_api import sync_playwright
from config import BASE, USER, PWD, TENANT
res=[]
def ck(n,ok,d=""):
    res.append((n,bool(ok),str(d))); print(("PASS  " if ok else "FAIL  ")+n+(("  | "+str(d)[:200]) if d else ""))
with sync_playwright() as p:
    b=p.chromium.launch(channel="msedge", headless=True)
    # 手机
    ctx=b.new_context(viewport={"width":390,"height":844}, is_mobile=True, has_touch=True)
    pg=ctx.new_page()
    pg.goto("http://localhost:5173/#/login", wait_until="networkidle"); pg.wait_for_timeout(1200)
    ck("N1 手机登录页不被跳走", "/login" in pg.url, pg.url)
    pg.get_by_placeholder("admin").fill(USER); pg.get_by_placeholder("请输入密码").fill(PWD); pg.get_by_placeholder("demo").fill(TENANT)
    pg.get_by_role("button", name=re.compile("登")).click(); pg.wait_for_timeout(2500)
    ck("N2 手机登录后落在 /m", pg.url.rstrip('/').endswith("#/m"), pg.url)
    pg.evaluate("() => location.hash = '#/pur/orders'"); pg.wait_for_timeout(1800)
    ck("N3 手机打开后台地址被导到 /m", pg.url.rstrip('/').endswith("#/m"), pg.url)
    # 我的 → 返回电脑版
    pg.evaluate("() => location.hash = '#/m/me'"); pg.wait_for_timeout(1500)
    pg.get_by_text("返回电脑版").click(); pg.wait_for_timeout(2200)
    ck("N4 返回电脑版进入后台", "dashboard" in pg.url, pg.url)
    ck("N5 窄屏有提示条", pg.locator(".narrow-tip").count()==1, pg.locator(".narrow-tip").inner_text() if pg.locator(".narrow-tip").count() else "")
    pg.evaluate("() => location.hash = '#/pur/orders'"); pg.wait_for_timeout(1800)
    ck("N6 电脑版模式下不再被拦", "pur/orders" in pg.url, pg.url)
    if pg.locator(".narrow-tip button").count():
        pg.locator(".narrow-tip button").click(); pg.wait_for_timeout(1800)
        ck("N7 一键切回移动端", pg.url.rstrip('/').endswith("#/m"), pg.url)
    ctx.close()
    # 桌面
    ctx2=b.new_context(viewport={"width":1440,"height":900})
    pg2=ctx2.new_page()
    pg2.goto("http://localhost:5173/#/login", wait_until="networkidle"); pg2.wait_for_timeout(1000)
    pg2.get_by_placeholder("admin").fill(USER); pg2.get_by_placeholder("请输入密码").fill(PWD); pg2.get_by_placeholder("demo").fill(TENANT)
    pg2.get_by_role("button", name=re.compile("登")).click(); pg2.wait_for_timeout(2200)
    pg2.evaluate("() => location.hash = '#/pur/orders'"); pg2.wait_for_timeout(1800)
    ck("N8 桌面不受影响", "pur/orders" in pg2.url, pg2.url)
    ck("N9 桌面无窄屏提示", pg2.locator(".narrow-tip").count()==0)
    ctx2.close(); b.close()
f=[r for r in res if not r[1]]
print("\n==== 移动端守卫：%d 条，失败 %d ====" % (len(res), len(f)))
