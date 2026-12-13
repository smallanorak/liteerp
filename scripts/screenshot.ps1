# LiteERP 界面截图脚本（Edge headless + CDP，无第三方依赖）
#
# 用法：
#   1) 后端跑在 8080（dev profile），前端 `npm run dev` 跑在 5173
#   2) pwsh scripts/screenshot.ps1
# 产物：docs/screenshots/*.png
#
# 为什么不用 Playwright：仓库不想为一个截图步骤多引一套浏览器运行时，
# Edge 本机自带，CDP 协议够用。

param(
    [string]$BaseUrl = 'http://localhost:5173',
    [string]$OutDir = (Join-Path $PSScriptRoot '..\docs\screenshots'),
    [string]$Username = 'admin',
    [string]$Password = 'admin123'
)

$ErrorActionPreference = 'Stop'
$OutDir = (Resolve-Path -LiteralPath (New-Item -ItemType Directory -Force -Path $OutDir)).Path

$edge = @(
    "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe",
    "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $edge) { throw '找不到 msedge.exe，请改用 playwright 或手工截图' }

$profile = Join-Path $env:TEMP 'liteerp-shot-profile'
$proc = Start-Process -FilePath $edge -PassThru -WindowStyle Hidden -ArgumentList @(
    '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run',
    '--remote-allow-origins=*',
    '--remote-debugging-port=9333', "--user-data-dir=$profile", '--window-size=1600,1000',
    "$BaseUrl/#/login"
)
Start-Sleep -Seconds 5

try {
    # 显式开新标签页：/json/list 里混着扩展后台页，取"第一个"会连到插件上
    $target = @(Invoke-RestMethod -Method Put "http://127.0.0.1:9333/json/new?$([uri]::EscapeDataString("$BaseUrl/#/login"))")[0]
    Write-Host "  target: $($target.url)"
    $ws = [System.Net.WebSockets.ClientWebSocket]::new()
    $ws.ConnectAsync([Uri]@($target.webSocketDebuggerUrl)[0], [Threading.CancellationToken]::None).GetAwaiter().GetResult()

    $script:seq = 0
    function Send-Cdp([string]$method, $params = @{}) {
        $script:seq++
        $mine = $script:seq
        $json = @{ id = $mine; method = $method; params = $params } | ConvertTo-Json -Depth 20 -Compress
        $bytes = [Text.Encoding]::UTF8.GetBytes($json)
        $ws.SendAsync([ArraySegment[byte]]::new($bytes), 'Text', $true, [Threading.CancellationToken]::None).GetAwaiter().GetResult()
        $buf = New-Object byte[] 65536
        while ($true) {
            $sb = [Text.StringBuilder]::new()
            while ($true) {
                $cts = [Threading.CancellationTokenSource]::new(60000)
                $res = $ws.ReceiveAsync([ArraySegment[byte]]::new($buf), $cts.Token).GetAwaiter().GetResult()
                [void]$sb.Append([Text.Encoding]::UTF8.GetString($buf, 0, $res.Count))
                if ($res.EndOfMessage) { break }
            }
            $msg = $sb.ToString() | ConvertFrom-Json
            if ($msg.id -eq $mine) { return $msg }
        }
    }

    function Goto([string]$hash, [int]$waitSec = 5) {
        # hash 路由下改 hash 就够，不要整页 navigate：整页会重跑一次应用启动
        Send-Cdp 'Runtime.evaluate' @{ expression = "location.hash = '#$hash'" } | Out-Null
        Start-Sleep -Seconds $waitSec
    }

    function Shot([string]$name) {
        $r = Send-Cdp 'Page.captureScreenshot' @{ format = 'png'; captureBeyondViewport = $false }
        $path = Join-Path $OutDir "$name.png"
        [IO.File]::WriteAllBytes($path, [Convert]::FromBase64String($r.result.data))
        Write-Host "  + $name.png"
    }

    Send-Cdp 'Page.enable' | Out-Null

    # 登录页：先清掉持久化 profile 里的旧登录态，否则会被守卫直接送进看板
    Send-Cdp 'Runtime.evaluate' @{ expression = "localStorage.clear(); location.hash = '#/login'; location.reload()" } | Out-Null
    Start-Sleep -Seconds 5
    Shot '01-login'

    # 用页面内 fetch 拿 token 写进 localStorage，绕开"必须手点登录"
    $loginJs = @"
(async () => {
  const r = await fetch('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: '$Username', password: '$Password' })
  });
  const j = await r.json();
  if (!j.data || !j.data.token) return 'FAIL ' + JSON.stringify(j).slice(0, 200);
  localStorage.setItem('liteerp_token', j.data.token);
  localStorage.setItem('liteerp_user', JSON.stringify(j.data.user));
  return 'OK';
})()
"@
    $res = Send-Cdp 'Runtime.evaluate' @{ expression = $loginJs; awaitPromise = $true; returnByValue = $true }
    Write-Host "  login: $($res.result.result.value)"

    # 注入的 token 不会被已初始化的 pinia 读到，刷一次让应用重新从 localStorage 启动
    Send-Cdp 'Runtime.evaluate' @{ expression = "location.hash = '#/dashboard'; location.reload()" } | Out-Null
    Start-Sleep -Seconds 7

    $pages = @(
        @('/dashboard', '02-dashboard', 5),
        @('/fin/reports', '03-reports', 6),
        @('/fin/invoices', '04-invoices', 5),
        @('/inv/batches', '05-batches', 5),
        @('/inv/stocks', '06-stocks', 5),
        @('/pur/receipts', '07-purchase-receipts', 5),
        @('/m', '08-mobile', 5)
    )
    foreach ($p in $pages) { Goto $p[0] $p[2]; Shot $p[1] }
}
finally {
    if ($ws) { $ws.Dispose() }
    if ($proc -and -not $proc.HasExited) { $proc.Kill() }
}

Write-Host "截图完成 -> $OutDir"