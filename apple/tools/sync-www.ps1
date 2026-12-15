<#
.SYNOPSIS
    把安卓那边的前端资源同步到 apple/www（iOS 这份是独立副本）。

.DESCRIPTION
    两份前端是独立维护的（爸爸选的方案），改完安卓的 css/js/图片后跑一次本脚本
    就能把改动带过来。

    以下文件属于 iOS 专有或已分叉，永远不覆盖（同步后会覆盖掉付费版改动）：

      —— iOS 专有（安卓没有）——
      www/index.html              （iOS viewport / apple-meta / ios.css / ios-bridge 引用）
      www/css/ios.css             （iOS 适配层）
      www/js/core/ios-bridge.js   （同步桥）
      www/js/core/paid-wallet.js  （付费版本地分数，顶替 wallet.js）
      www/js/core/history.js      （付费版改过：存相册是异步的，看到 silent 不再重复报成功）
      www/js/main.js              （版本号自成一条线：iOS 与安卓不是同一个发版节奏，
                                    2.1.10 是「安卓 2.1.9 的功能 + iOS 版面修正」，
                                    整份搬过来会把安卓的版本号写回 iOS 首页）

      —— 付费版删掉的 ——
      www/js/core/wallet.js       （充值：下单 / 微信支付宝 / 订单轮询，不进 iOS 包）
      www/js/core/free-mode.js    （小程序免费版开关，付费版用不上）

      —— 付费版改过的（充值 / 广告 / 借分整段移除）——
      www/js/core/util.js
      www/js/core/profile.js
      www/js/screens/app-back.js
      www/js/screens/nav.js
      www/js/screens/home.js      （还带调试面板的 iOS UA 分支）
      www/js/screens/lobby.js
      www/js/screens/result.js
      www/js/views/home.js
      www/js/views/lobby.js
      www/js/views/modals.js
      www/js/views/result.js

    上面这些文件的改动需要手工合并：安卓那边改到它们时，先 diff 一眼，
    确认与付费版的差异没有被冲掉再搬过来。其余文件（css / images / 大部分 js）照常整份同步。

    媒体另算：安卓用的 .ogg / .mp3 在 iPhone 上播不了，apple/www 里存的是同名 .m4a
    （见 convert-media.ps1）。所以本脚本
      · 不搬 .ogg、.mp3 源文件；
      · 搬完以后，把 index 里被同步回来的 ".ogg / audio/bgm.mp3 / audio/hu.mp3"
        自动改回 ".m4a"（js/core/voice-pack.js、js/core/deal-voice.js、
        js/core/audio.js、js/table/win-fx.js 这四处）；
      · 安卓新增了语音/音乐而 apple/www 里还没有对应 m4a 时，最后会点名提醒你跑转换脚本。

    另外三件收尾活儿（都是问题清单里点出来的，跑一次就自动做完）：
      · 按 main.js 的 APP_VERSION + 当天日期重打 index.html 里所有 ?v= 缓存串（OO-i06）；
      · 把安卓那两份 css 里「Chrome < 84 不认 flex gap」那句乱码注释写回去（iOS-B11）；
      · 报两段差异：安卓有、iOS 还缺 / iOS 有、安卓当前源里没有（OO-i11）。
    加 -RequireCleanMedia 时，只要 apple/www 里还留着 .ogg / .mp3 就直接报错退出（OO-i07）。

.EXAMPLE
    pwsh -File apple/tools/sync-www.ps1
    pwsh -File apple/tools/sync-www.ps1 -WhatIfOnly
#>

[CmdletBinding()]
param(
    [switch]$WhatIfOnly,
    # 打包前自检：apple/www 里只要还留着 .ogg / .mp3 就直接报错退出，
    # 供 CI 与出包流程用（iPhone 上这几种是哑的，绝不能进包）
    [switch]$RequireCleanMedia,
    # 源目录可指定：默认是 android/app/src/main/assets 工作区；
    # 想按「已提交的版本」对齐（工作区正在重构时更稳），先从 HEAD 导出再指过来：
    #   git archive --format=tar HEAD android/app/src/main/assets | tar -x -C <临时目录>
    [string]$Source = ''
)

$ErrorActionPreference = 'Stop'

$appleRoot = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $appleRoot
$source = if ([string]::IsNullOrWhiteSpace($Source)) {
    Join-Path $repoRoot 'android\app\src\main\assets'
} else { $Source }
$target = Join-Path $appleRoot 'www'

if (-not (Test-Path -LiteralPath $source)) { throw "找不到安卓资源目录：$source" }
if (-not (Test-Path -LiteralPath $target)) { throw "找不到 iOS 资源目录：$target" }

$skip = @(
    'index.html',
    'css\ios.css',
    'js\core\ios-bridge.js',
    'js\core\paid-wallet.js',
    'js\core\wallet.js',
    'js\core\free-mode.js',
    'js\core\util.js',
    'js\core\profile.js',
    'js\core\history.js',
    'js\main.js',
    'js\screens\app-back.js',
    'js\screens\nav.js',
    'js\screens\home.js',
    'js\screens\lobby.js',
    'js\screens\result.js',
    'js\views\home.js',
    'js\views\lobby.js',
    'js\views\modals.js',
    'js\views\result.js'
)

$changed = New-Object System.Collections.Generic.List[string]

# ---------------- 已知乱码注释（iOS-B11） ----------------
# 安卓两份 css 里那句注释是把 GBK 当 UTF-8 存过的，apple/www 存的是修好的版本。
# 原字节已丢，逐字逆向还原不成立（cp936 里还有 PUA 与 € 对不上），只能按原意写回去。
# 这里按「行特征」认：Chrome < 84 + flex gap + margin + 已经是块注释，且还没被修过 ——
# 不依赖任何乱码字符，避免脚本自身再被编码问题咬一口。
$goodGapNote = '/* Chrome < 84 不认 flex gap，用 margin 代替 */'
$gapNoteFiles = @('css\dice.css', 'css\wall.css')

function Repair-GapNote {
    param([string]$Text)
    $nl = if ($Text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $lines = $Text.Split($nl)
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $trim = $lines[$i].Trim()
        if (-not $trim.StartsWith('/*') -or -not $trim.EndsWith('*/')) { continue }
        if (-not $trim.Contains('Chrome < 84')) { continue }
        if (-not $trim.Contains('flex gap') -or -not $trim.Contains('margin')) { continue }
        if ($trim.Contains('不认')) { continue }
        $indent = $lines[$i].Substring(0, $lines[$i].Length - $lines[$i].TrimStart().Length)
        $lines[$i] = $indent + $script:goodGapNote
    }
    return ($lines -join $nl)
}

# ---------------- 文本文件「内容是否真的变了」 ----------------
# 只比长度和 mtime 会把「换行风格不同」当成改动：安卓的 css 有几份是 CRLF 与 LF 混着写的
# （panels.css 788 行里 766 个 CRLF），iOS 这边被早先的同步写成了整齐 CRLF，于是两边
# 内容一字不差、长度差 22 字节，每跑一次都报「待同步」，还会把混用换行搬进来。
# 所以文本类先归一到 LF 再逐字比，字节完全一致才判为没变。
$textExtensions = @('.js', '.css', '.html', '.md', '.json', '.svg', '.txt')

function Test-SameText {
    param([string]$SourcePath, [string]$TargetPath)
    $srcText = [System.IO.File]::ReadAllText($SourcePath, [System.Text.Encoding]::UTF8)
    $dstText = [System.IO.File]::ReadAllText($TargetPath, [System.Text.Encoding]::UTF8)
    $srcText = $srcText.Replace("`r`n", "`n").Replace("`r", "`n")
    $dstText = $dstText.Replace("`r`n", "`n").Replace("`r", "`n")
    return ($srcText -ceq $dstText)
}

Get-ChildItem -LiteralPath $source -Recurse -File | ForEach-Object {
    $relative = $_.FullName.Substring($source.Length).TrimStart('\')
    if ($skip -contains $relative) { return }

    # iOS 不认 ogg，音乐也统一成 m4a：源文件不搬，apple/www 里存的是转好的同名 .m4a
    if ($_.Extension -eq '.ogg' -or $_.Extension -eq '.mp3') { return }

    $destination = Join-Path $target $relative

    # 带那句乱码注释的两份 css：内容比对前先把源这边也修一遍，
    # 否则修好的字数永远比源少几个，每次同步都会白搬一遍、还谎报「待同步」。
    if ($gapNoteFiles -contains $relative -and (Test-Path -LiteralPath $destination)) {
        $srcText = Repair-GapNote ([System.IO.File]::ReadAllText($_.FullName, [System.Text.Encoding]::UTF8))
        $dstText = [System.IO.File]::ReadAllText($destination, [System.Text.Encoding]::UTF8)
        if ($srcText -ceq $dstText) { return }
    }

    $needCopy = $true
    if (Test-Path -LiteralPath $destination) {
        $old = Get-Item -LiteralPath $destination
        if ($textExtensions -contains $_.Extension.ToLower() -and (Test-SameText $_.FullName $destination)) {
            $needCopy = $false
        } elseif ($old.Length -eq $_.Length -and $old.LastWriteTimeUtc -ge $_.LastWriteTimeUtc) {
            $needCopy = $false
        }
    }
    if (-not $needCopy) { return }

    $changed.Add($relative)
    if ($WhatIfOnly) { return }

    $folder = Split-Path -Parent $destination
    if (-not (Test-Path -LiteralPath $folder)) {
        New-Item -ItemType Directory -Path $folder -Force | Out-Null
    }
    Copy-Item -LiteralPath $_.FullName -Destination $destination -Force
}

# ---------------- 媒体扩展名回填 ----------------
# 索引文件是从安卓整份搬过来的，里面写的是 .ogg / .mp3；搬完立刻改回 iOS 用的 .m4a。
# 只有这四处是文件名表，别的 js 不碰。from 至少 3 个字符，杜绝单字符替换把整份文件改烂。
$utf8 = New-Object System.Text.UTF8Encoding($false)
$mediaPatch = @(
    @{ file = 'js\core\voice-pack.js'; from = '.ogg'; to = '.m4a' },
    @{ file = 'js\core\deal-voice.js';  from = '.ogg'; to = '.m4a' },
    @{ file = 'js\core\audio.js';       from = 'audio/bgm.mp3'; to = 'audio/bgm.m4a' },
    @{ file = 'js\table\win-fx.js';     from = 'audio/hu.mp3';  to = 'audio/hu.m4a' }
)

if (-not $WhatIfOnly) {
    foreach ($p in $mediaPatch) {
        if ($p.from.Length -lt 3) { throw "替换串太短，拒绝执行：'$($p.from)'" }
        $path = Join-Path $target $p.file
        if (-not (Test-Path -LiteralPath $path)) { continue }
        $text = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
        if ($text.IndexOf($p.from, [StringComparison]::Ordinal) -lt 0) { continue }
        [System.IO.File]::WriteAllText($path, $text.Replace($p.from, $p.to), $utf8)
        Write-Host ("  扩展名回填：{0}  {1} -> {2}" -f (Split-Path $path -Leaf), $p.from, $p.to) -ForegroundColor Green
    }

    # ---------------- 缓存串自动重打（OO-i06） ----------------
    # index.html 里 50 多处 ?v=20261207z170 是手写的，改一处漏一处就会出现
    # 「js 更新了但浏览器还吃旧缓存」。这里按 main.js 的 APP_VERSION + 当天日期重打一遍，
    # 版本号变了必然换串，不用人惦记。
    $mainJs = Join-Path $target 'js\main.js'
    if (Test-Path -LiteralPath $mainJs) {
        $mainText = [System.IO.File]::ReadAllText($mainJs, [System.Text.Encoding]::UTF8)
        $m = [regex]::Match($mainText, "APP_VERSION\s*=\s*'([0-9.]+)'")
        if ($m.Success) {
            $version = $m.Groups[1].Value
            # 注意：-split '.' 是正则，点号会把每个字符都切开，末尾取到空串。
            # 这里必须用 String.Split('.') 走字面量。
            $seg = $version.Split('.')[-1]
            $stamp = (Get-Date).ToString('yyyyMMdd') + 'z' + $seg
            $indexPath = Join-Path $target 'index.html'
            $indexText = [System.IO.File]::ReadAllText($indexPath, [System.Text.Encoding]::UTF8)
            $newText = [regex]::Replace($indexText, '(\?v=)[0-9A-Za-z._-]+', { param($x) $x.Groups[1].Value + $stamp })
            if ($newText -ne $indexText) {
                [System.IO.File]::WriteAllText($indexPath, $newText, $utf8)
                Write-Host ("  缓存串重打：index.html -> ?v={0}（{1}）" -f $stamp, $version) -ForegroundColor Green
            }
        }
    }

    # ---------------- 已知乱码注释回填（iOS-B11） ----------------
    # 规则在上面的 Repair-GapNote 里。这里只在真的搬过这两份 css 时才需要跑，
    # 但因为幂等、代价只有两次读文件，索性每次都过一遍，省得漏。
    foreach ($cssRel in $gapNoteFiles) {
        $path = Join-Path $target $cssRel
        if (-not (Test-Path -LiteralPath $path)) { continue }
        $before = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
        $after = Repair-GapNote $before
        if ($after -cne $before) {
            [System.IO.File]::WriteAllText($path, $after, $utf8)
            Write-Host ("  乱码注释回填：{0}" -f (Split-Path $path -Leaf)) -ForegroundColor Green
        }
    }
}

# 安卓新加了语音/音乐，apple/www 里却没有对应的 m4a —— 这两种在 iPhone 上是静音，必须点名
$missing = @()
Get-ChildItem -LiteralPath $source -Recurse -File |
    Where-Object { $_.Extension -eq '.ogg' -or $_.Extension -eq '.mp3' } |
    ForEach-Object {
        $relative = $_.FullName.Substring($source.Length).TrimStart('\')
        $m4a = Join-Path $target ([System.IO.Path]::ChangeExtension($relative, '.m4a'))
        if (-not (Test-Path -LiteralPath $m4a)) { $missing += $relative }
    }

if ($missing.Count -gt 0) {
    Write-Host ""
    Write-Host ("有 {0} 条音频没有对应的 m4a，iPhone 上会静音：" -f $missing.Count) -ForegroundColor Yellow
    $missing | Select-Object -First 10 | ForEach-Object { Write-Host "  $_" -ForegroundColor Yellow }
    if ($missing.Count -gt 10) { Write-Host ("  ... 还有 {0} 条" -f ($missing.Count - 10)) -ForegroundColor Yellow }
    Write-Host '跑一次转换脚本补上：pwsh -File apple/tools/convert-media.ps1' -ForegroundColor Yellow
}

# ---------------- 残留媒体自检（OO-i07） ----------------
# 转换脚本是手跑的，漏一次就会有 .ogg / .mp3 混进包。这里每次都点一遍，
# -RequireCleanMedia 时直接失败（打包流程里用这个，别让哑音进包）。
$staleMedia = @(Get-ChildItem -LiteralPath $target -Recurse -File |
    Where-Object { $_.Extension -eq '.ogg' -or $_.Extension -eq '.mp3' })
if ($staleMedia.Count -gt 0) {
    Write-Host ""
    Write-Host ("apple/www 里还留着 {0} 个 ogg / mp3（iPhone 上放不出来）：" -f $staleMedia.Count) -ForegroundColor Red
    $staleMedia | Select-Object -First 10 | ForEach-Object { Write-Host ("  " + $_.FullName.Substring($target.Length).TrimStart('\')) -ForegroundColor Red }
    Write-Host '删掉它们并跑 convert-media.ps1 重新生成 m4a。' -ForegroundColor Red
    if ($RequireCleanMedia) {
        throw "打包自检未通过：apple/www 里仍有 $($staleMedia.Count) 个 ogg / mp3"
    }
}

# ---------------- iOS 落后 / 残留差异报告（OO-i11） ----------------
# 光看「同步了几个文件」看不出「iOS 这边还多着什么」，所以两边各扫一遍文件清单对差：
#   1) 安卓有、iOS 没有 → 没搬过来（被 skip 清单挡住的除外，那些本来就不搬）
#   2) iOS 有、安卓没有 → 安卓删了但 iOS 还留着，属于残留，该手工清
if (-not $WhatIfOnly) {
    $srcSet = @{}
    Get-ChildItem -LiteralPath $source -Recurse -File | ForEach-Object {
        $srcSet[$_.FullName.Substring($source.Length).TrimStart('\').ToLower()] = $_
    }
    $skipLower = @($skip | ForEach-Object { $_.ToLower() })

    $onlyAndroid = @()
    foreach ($rel in $srcSet.Keys) {
        if ($skipLower -contains $rel) { continue }
        $ext = [System.IO.Path]::GetExtension($rel)
        if ($ext -eq '.ogg' -or $ext -eq '.mp3') {
            # 音频比的是 m4a，源这边自然是「没有」
            continue
        }
        if (-not (Test-Path -LiteralPath (Join-Path $target $rel))) { $onlyAndroid += $rel }
    }

    $onlyIOS = @()
    Get-ChildItem -LiteralPath $target -Recurse -File | ForEach-Object {
        $rel = $_.FullName.Substring($target.Length).TrimStart('\').ToLower()
        if ($skipLower -contains $rel) { return }
        $ext = $_.Extension
        if ($ext -eq '.m4a') { return }     # 转码产物，安卓那边是 ogg/mp3，不算残留
        if (-not $srcSet.ContainsKey($rel)) { $onlyIOS += $rel }
    }

    if ($onlyAndroid.Count -gt 0) {
        Write-Host ""
        Write-Host ("安卓有、iOS 还缺 {0} 个文件：" -f $onlyAndroid.Count) -ForegroundColor Yellow
        $onlyAndroid | Sort-Object | Select-Object -First 10 | ForEach-Object { Write-Host "  $_" -ForegroundColor Yellow }
        if ($onlyAndroid.Count -gt 10) { Write-Host ("  ... 还有 {0} 个" -f ($onlyAndroid.Count - 10)) -ForegroundColor Yellow }
    }
    if ($onlyIOS.Count -gt 0) {
        Write-Host ""
        Write-Host ("iOS 有、安卓当前源里没有 {0} 个文件（安卓删过的残留，或者 iOS 领先，确认后再清）：" -f $onlyIOS.Count) -ForegroundColor Yellow
        $onlyIOS | Sort-Object | Select-Object -First 10 | ForEach-Object { Write-Host "  $_" -ForegroundColor Yellow }
        if ($onlyIOS.Count -gt 10) { Write-Host ("  ... 还有 {0} 个" -f ($onlyIOS.Count - 10)) -ForegroundColor Yellow }
    }
    if ($onlyAndroid.Count -eq 0 -and $onlyIOS.Count -eq 0) {
        Write-Host "两边文件清单一致，没有落后项。" -ForegroundColor Green
    }
}

if ($changed.Count -eq 0) {
    Write-Host "没有差异，apple/www 已经是最新的。" -ForegroundColor Green
    exit 0
}

$verb = if ($WhatIfOnly) { '待同步' } else { '已同步' }
Write-Host ("{0} {1} 个文件：" -f $verb, $changed.Count) -ForegroundColor Green
$changed | Sort-Object | Select-Object -First 40 | ForEach-Object { Write-Host "  $_" }
if ($changed.Count -gt 40) { Write-Host ("  ... 还有 {0} 个" -f ($changed.Count - 40)) }

Write-Host ""
Write-Host "提醒：index.html 与付费版改过的那批 js 不在同步范围内，安卓改动要手工合并（清单见脚本开头）。" -ForegroundColor Yellow
Write-Host "提醒：.ogg / .mp3 不会搬进来，apple/www 用的是 m4a；安卓新加的音频记得跑 convert-media.ps1。" -ForegroundColor Yellow
