#requires -Version 5.1
<#
  前端副本一致性检查（清单 OO-i12）

  背景：apple/www 是安卓 assets 的独立副本，只有 18 个付费版定制文件是「故意不一样」。
  这个副本已经落后过三次（B04 / 上一轮 / 本轮 iOS-B18），每次都靠人想起来才同步。
  本脚本把「有没有落后」变成一条会红的检查：CI 里跑一次，本地提交前也可以跑。

  判定规则：
    1. 安卓有、iOS 没有（且不是 ogg/mp3、不在跳过清单）→ 缺文件，报红
    2. 两边都有但内容不同（跳过清单外）→ 落后，报红
    3. iOS 有、安卓没有（跳过清单外）→ 多出来的垃圾，报红
       · 例外：.m4a 且安卓侧存在同名的 .ogg / .mp3 —— 那是转码产物，正常
    4. 换行风格差异不算改动（安卓有几份 css 是 CRLF / LF 混写的）

  用法：
    pwsh -File apple/tools/check-www-sync.ps1              # 检查，有问题 exit 1
    pwsh -File apple/tools/check-www-sync.ps1 -ListOnly    # 只列清单，不退出非零

  注意：本地跑时源目录里未提交的文件不算数（CI 是干净 checkout，本地常常有半成品），
  比如安卓正在加的新文件，git 还没跟踪就不该让 iOS 这边红。
#>
param(
    [string]$Source = '',
    [string]$Target = '',
    # 源目录里未跟踪的新文件不参与比对（默认开；CI 里干净 checkout 也不受影响）
    [switch]$IncludeUntrackedSource,
    # 只打印差异，不返回非零退出码（本地看情况用）
    [switch]$ListOnly
)

$ErrorActionPreference = 'Stop'

$appleRoot = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $appleRoot
$sourceRoot = if ([string]::IsNullOrWhiteSpace($Source)) {
    Join-Path $repoRoot 'android/app/src/main/assets'
} else { $Source }
$targetRoot = if ([string]::IsNullOrWhiteSpace($Target)) {
    Join-Path $appleRoot 'www'
} else { $Target }

if (-not (Test-Path -LiteralPath $sourceRoot)) {
    Write-Host "找不到安卓资源目录：$sourceRoot" -ForegroundColor Yellow
    Write-Host '（只 checkout 了 apple/ 的场合可以跳过这条检查）' -ForegroundColor Yellow
    exit 0
}
if (-not (Test-Path -LiteralPath $targetRoot)) { throw "找不到 iOS 资源目录：$targetRoot" }

# ---------------- 跳过清单：直接从 sync-www.ps1 解析，避免两处维护 ---------------
# 那 18 个文件是付费买断版改过的（删充值 / 删广告 / 换钱包 / 双端首页分叉），
# 与安卓不同是设计如此，永远不能报红。
$syncScript = Join-Path $PSScriptRoot 'sync-www.ps1'
$skip = @()
if (Test-Path -LiteralPath $syncScript) {
    $lines = [System.IO.File]::ReadAllLines($syncScript, [System.Text.Encoding]::UTF8)
    $inBlock = $false
    foreach ($line in $lines) {
        if (-not $inBlock) {
            if ($line -match '\$skip\s*=\s*@\(') { $inBlock = $true }
            continue
        }
        if ($line -match '^\s*\)\s*(#.*)?$') { break }
        $m = [regex]::Match($line, "^\s*'([^']+)'\s*,?\s*$")
        if ($m.Success) { $skip += $m.Groups[1].Value.Replace('\', '/').ToLower() }
    }
}
if ($skip.Count -lt 10) {
    throw "从 sync-www.ps1 里只解析到 $($skip.Count) 个跳过项，清单结构可能被改坏了，拒绝用错的清单做判断"
}

# iOS 侧多出来、且本来就该有的文件（跳过清单已覆盖大部分，这里补齐说明用的白名单）
$iosExtraAllowed = @(
    'css/ios.css',
    'js/core/ios-bridge.js',
    'js/core/paid-wallet.js'
)

$textExtensions = @('.js', '.css', '.html', '.md', '.json', '.svg', '.txt')

# sync-www.ps1 在搬运时会顺手改两类东西，比对前必须一样地改，否则每次都报「落后」：
#   · css\dice.css、css\wall.css 里那句被 GBK 当 UTF-8 存坏的注释，同步时会按原意重写
#   · 四份 js 里的媒体扩展名 .ogg / .mp3 会回填成 .m4a
$gapNoteFiles = @('css/dice.css', 'css/wall.css')
$goodGapNote = '/* Chrome < 84 不认 flex gap，用 margin 代替 */'
$mediaPatches = @{
    'js/core/voice-pack.js' = @{ From = '.ogg'; To = '.m4a' }
    'js/core/deal-voice.js' = @{ From = '.ogg'; To = '.m4a' }
    'js/core/audio.js'      = @{ From = 'audio/bgm.mp3'; To = 'audio/bgm.m4a' }
    'js/table/win-fx.js'    = @{ From = 'audio/hu.mp3'; To = 'audio/hu.m4a' }
}

function Repair-GapNote {
    param([string]$Text)
    $lines = $Text.Split("`n")
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $trim = $lines[$i].Trim()
        if (-not $trim.StartsWith('/*') -or -not $trim.EndsWith('*/')) { continue }
        if (-not $trim.Contains('Chrome < 84')) { continue }
        if (-not $trim.Contains('flex gap') -or -not $trim.Contains('margin')) { continue }
        if ($trim.Contains('不认')) { continue }
        $indent = $lines[$i].Substring(0, $lines[$i].Length - $lines[$i].TrimStart().Length)
        $lines[$i] = $indent + $goodGapNote
    }
    return ($lines -join "`n")
}

function Get-ExpectedText {
    param([string]$Relative, [string]$SourcePath)
    $text = Get-NormalizedText $SourcePath
    if ($gapNoteFiles -contains $Relative) { $text = Repair-GapNote $text }
    if ($mediaPatches.ContainsKey($Relative)) {
        $patch = $mediaPatches[$Relative]
        if ($patch.From.Length -lt 3) { throw "替换串太短：$($patch.From)" }
        $text = $text.Replace($patch.From, $patch.To)
    }
    return $text
}


function Get-RelativeFiles {
    param([string]$Root)
    $out = @{}
    Get-ChildItem -LiteralPath $Root -Recurse -File | ForEach-Object {
        $rel = $_.FullName.Substring($Root.Length).TrimStart('\', '/').Replace('\', '/')
        $out[$rel.ToLower()] = $_
    }
    return $out
}

function Get-NormalizedText {
    param([string]$Path)
    $text = [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
    return $text.Replace("`r`n", "`n").Replace("`r", "`n")
}

# ---------------- 源文件清单 ----------------
$sourceFiles = Get-RelativeFiles -Root $sourceRoot

# 本地跑的时候把源目录里 git 还没跟踪的文件去掉（半成品不该让 iOS 这边红）
if (-not $IncludeUntrackedSource) {
    $tracked = @()
    try {
        Push-Location $repoRoot
        $tracked = @(git -c core.quotepath=false ls-files -- $sourceRoot 2>$null)
    } catch {
        $tracked = @()
    } finally {
        Pop-Location
    }
    if ($tracked.Count -gt 0) {
        # git 默认会把中文路径写成 "…/\344\273\231…" 这种八进制转义（core.quotepath），
        # 直接拼路径必然拼不上，所以取清单时关掉它，再按「仓库内相对路径」去前缀。
        $repoPath = (Resolve-Path -LiteralPath $repoRoot).Path
        $srcPath = (Resolve-Path -LiteralPath $sourceRoot).Path
        $srcRepoRel = $srcPath.Substring($repoPath.Length).TrimStart('\', '/').Replace('\', '/')
        $trackedRel = @{}
        foreach ($t in $tracked) {
            $rel = $t.Replace('\', '/')
            if (-not $rel.StartsWith($srcRepoRel + '/', [StringComparison]::OrdinalIgnoreCase)) { continue }
            $trackedRel[$rel.Substring($srcRepoRel.Length + 1).ToLower()] = $true
        }
        $kept = @{}
        foreach ($k in $sourceFiles.Keys) {
            if ($trackedRel.ContainsKey($k)) { $kept[$k] = $sourceFiles[$k] }
        }
        $droppedCount = $sourceFiles.Count - $kept.Count
        if ($droppedCount -gt 0) {
            Write-Host ("提示：安卓侧有 {0} 个文件 git 还没跟踪，本次不参与比对（加 -IncludeUntrackedSource 可强制纳入）" -f $droppedCount) -ForegroundColor DarkGray
        }
        $sourceFiles = $kept
    }
}

$targetFiles = Get-RelativeFiles -Root $targetRoot

$missing = New-Object System.Collections.Generic.List[string]   # 安卓有，iOS 没有
$stale = New-Object System.Collections.Generic.List[string]     # 内容不同
$extra = New-Object System.Collections.Generic.List[string]     # iOS 多出来

foreach ($rel in $sourceFiles.Keys) {
    if ($skip -contains $rel) { continue }
    $srcItem = $sourceFiles[$rel]
    if ($srcItem.Extension -eq '.ogg' -or $srcItem.Extension -eq '.mp3') { continue }

    if (-not $targetFiles.ContainsKey($rel)) {
        $missing.Add($rel)
        continue
    }

    $dstItem = $targetFiles[$rel]
    if ($textExtensions -contains $srcItem.Extension.ToLower()) {
        $a = Get-ExpectedText $rel $srcItem.FullName
        $b = Get-NormalizedText $dstItem.FullName
        if ($a -cne $b) { $stale.Add($rel) }
    } elseif ((Get-FileHash -LiteralPath $srcItem.FullName -Algorithm MD5).Hash -ne
              (Get-FileHash -LiteralPath $dstItem.FullName -Algorithm MD5).Hash) {
        $stale.Add($rel)
    }
}

foreach ($rel in $targetFiles.Keys) {
    if ($skip -contains $rel) { continue }
    if ($sourceFiles.ContainsKey($rel)) { continue }
    if ($iosExtraAllowed -contains $rel) { continue }
    # 转码产物：安卓那边是 .ogg / .mp3，iOS 这边存同名 .m4a
    if ($targetFiles[$rel].Extension -eq '.m4a') {
        $stem = [System.IO.Path]::Combine([System.IO.Path]::GetDirectoryName($rel), [System.IO.Path]::GetFileNameWithoutExtension($rel))
        $stem = $stem.Replace('\', '/')
        if ($sourceFiles.ContainsKey($stem + '.ogg') -or $sourceFiles.ContainsKey($stem + '.mp3')) { continue }
    }
    $extra.Add($rel)
}

# ---------------- 报告 ----------------
$srcCount = $sourceFiles.Count
$dstCount = $targetFiles.Count
Write-Host ("比对完成：安卓 {0} 个文件 / iOS {1} 个文件 / 跳过清单 {2} 项" -f $srcCount, $dstCount, $skip.Count)

$fail = $false
if ($missing.Count -gt 0) {
    $fail = $true
    Write-Host ""
    Write-Host ("缺文件 {0} 个（安卓有、iOS 副本没有）：" -f $missing.Count) -ForegroundColor Red
    $missing | ForEach-Object { Write-Host ("  " + $_) -ForegroundColor Red }
}
if ($stale.Count -gt 0) {
    $fail = $true
    Write-Host ""
    Write-Host ("内容落后 {0} 个（两边都有但内容不同）：" -f $stale.Count) -ForegroundColor Red
    $stale | ForEach-Object { Write-Host ("  " + $_) -ForegroundColor Red }
}
if ($extra.Count -gt 0) {
    $fail = $true
    Write-Host ""
    Write-Host ("iOS 多出来 {0} 个（安卓没有、也不在跳过清单里）：" -f $extra.Count) -ForegroundColor Red
    $extra | ForEach-Object { Write-Host ("  " + $_) -ForegroundColor Red }
}

if ($fail) {
    Write-Host ""
    Write-Host '修法：pwsh -File apple/tools/sync-www.ps1 同步共享文件；' -ForegroundColor Yellow
    Write-Host '      确实该保留在 iOS 的差异，请加进 sync-www.ps1 开头的 $skip 清单并写清原因。' -ForegroundColor Yellow
    if ($ListOnly) { exit 0 }
    exit 1
}

Write-Host '前端副本一致：没有缺文件、没有落后、没有多余（18 个付费定制文件按跳过清单排除）' -ForegroundColor Green
exit 0
