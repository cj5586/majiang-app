<#
.SYNOPSIS
    把 apple/www 里的媒体统一成 iOS 认的格式，并把代码里的文件名引用改过来。

.DESCRIPTION
    iPhone 的 WKWebView 只听 AAC 和 MP3，不认识 Ogg Vorbis；视频只认 H.264 的 mp4。
    安卓那边用的 ogg 语音包在 iPhone 上会全程静音，所以要在这里换掉。

    本脚本做四件事：

      1. www/voices/**/*.ogg  -> 同名 .m4a（AAC 单声道 64k，人声够用）；
      2. www/audio/*.mp3      -> 同名 .m4a（AAC 128k 立体声，曲子听感不掉）；
      3. www/**/*.mp4         -> 用 ffprobe 验一遍：H.264 + yuv420p 的直接放过，
                                 碰上 HEVC/VP9/AV1 才重编码成 H.264 Baseline；
      4. 把 js 里的扩展名引用改过来（只有四处，全是文件名表）：
           js/core/voice-pack.js   .ogg  -> .m4a
           js/core/deal-voice.js   .ogg  -> .m4a
           js/core/audio.js        audio/bgm.mp3 -> audio/bgm.m4a
           js/table/win-fx.js      audio/hu.mp3  -> audio/hu.m4a

    转换成功后默认删掉源文件（包体小一半）；加 -KeepSource 可以留着。
    已经比源文件新的 m4a 不会重转，重复跑是安全的。

    需要 ffmpeg（ffprobe 和它在一起）：https://www.gyan.dev/ffmpeg/builds/
    没装的话脚本直接提示，不动任何文件。

.EXAMPLE
    pwsh -File apple/tools/convert-media.ps1
    pwsh -File apple/tools/convert-media.ps1 -WhatIfOnly
    pwsh -File apple/tools/convert-media.ps1 -FFmpeg "C:\ffmpeg\bin\ffmpeg.exe" -KeepSource
#>

[CmdletBinding()]
param(
    [string]$FFmpeg = "",
    [switch]$KeepSource,
    [switch]$WhatIfOnly,
    [int]$VoiceBitrateK = 64,
    [int]$MusicBitrateK = 128,
    [int]$VideoCrf = 20
)

$ErrorActionPreference = 'Stop'

$appleRoot = Split-Path -Parent $PSScriptRoot
$wwwRoot = Join-Path $appleRoot 'www'
$utf8 = New-Object System.Text.UTF8Encoding($false)

if (-not (Test-Path -LiteralPath $wwwRoot)) { throw "找不到资源目录：$wwwRoot" }

# ---------------- 1. 找 ffmpeg ----------------

function Resolve-Tool([string]$name) {
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    # 外层这个 @() 不能省：只剩一个候选时，管道结果是字符串，$hints[0] 会取到首字符 'C'
    $hints = @(@(
        "C:\ffmpeg\bin\$name.exe",
        "D:\ffmpeg\bin\$name.exe",
        "C:\Program Files\ffmpeg\bin\$name.exe",
        (Join-Path $env:LOCALAPPDATA "ffmpeg\bin\$name.exe")
    ) | Where-Object { Test-Path -LiteralPath $_ })
    if ($hints.Count -gt 0) { return $hints[0] }
    return ""
}

if ([string]::IsNullOrWhiteSpace($FFmpeg)) { $FFmpeg = Resolve-Tool 'ffmpeg' }
if (-not (Test-Path -LiteralPath $FFmpeg)) {
    Write-Host "没有找到 ffmpeg，媒体没法转。" -ForegroundColor Yellow
    Write-Host '装一个之后重跑，或直接指定路径：' -ForegroundColor Yellow
    Write-Host '  pwsh -File apple/tools/convert-media.ps1 -FFmpeg "C:\ffmpeg\bin\ffmpeg.exe"'
    exit 1
}
$FFprobe = Join-Path (Split-Path -Parent $FFmpeg) 'ffprobe.exe'
if (-not (Test-Path -LiteralPath $FFprobe)) { $FFprobe = Resolve-Tool 'ffprobe' }

Write-Host "ffmpeg : $FFmpeg"
Write-Host "ffprobe: $(if ($FFprobe) { $FFprobe } else { '(缺，视频只做扩展名检查)' })"
if ($WhatIfOnly) { Write-Host "（演练模式：只列清单，不动文件）" -ForegroundColor Cyan }
Write-Host ""

# ---------------- 2. 音频：ogg / mp3 -> m4a ----------------

function Convert-Audio([string]$source, [string]$target, [int]$bitrateK, [int]$channels) {
    if ((Test-Path -LiteralPath $target) -and
        (Get-Item -LiteralPath $target).LastWriteTimeUtc -ge (Get-Item -LiteralPath $source).LastWriteTimeUtc) {
        return 'skip'
    }
    if ($WhatIfOnly) { return 'plan' }
    & $FFmpeg -hide_banner -loglevel error -y -i $source `
        -vn -map_metadata -1 -c:a aac -b:a "${bitrateK}k" -ac $channels -movflags +faststart $target 2>$null
    if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $target)) { return 'ok' }
    return 'fail'
}

$voicesRoot = Join-Path $wwwRoot 'voices'
$audioRoot = Join-Path $wwwRoot 'audio'

$stats = @{ ok = 0; skip = 0; plan = 0; fail = 0 }
$failed = New-Object System.Collections.Generic.List[string]

if (Test-Path -LiteralPath $voicesRoot) {
    $oggs = Get-ChildItem -LiteralPath $voicesRoot -Recurse -File -Filter *.ogg
    Write-Host ("语音：{0} 条 ogg" -f $oggs.Count)
    foreach ($f in $oggs) {
        $r = Convert-Audio $f.FullName ([System.IO.Path]::ChangeExtension($f.FullName, '.m4a')) $VoiceBitrateK 1
        $stats[$r]++
        if ($r -eq 'fail') { $failed.Add($f.FullName) }
        if ($r -eq 'ok' -and -not $KeepSource) { Remove-Item -LiteralPath $f.FullName -Force }
    }
}

if (Test-Path -LiteralPath $audioRoot) {
    $mp3s = Get-ChildItem -LiteralPath $audioRoot -Recurse -File -Filter *.mp3
    if ($mp3s.Count -gt 0) { Write-Host ("音乐：{0} 条 mp3" -f $mp3s.Count) }
    foreach ($f in $mp3s) {
        $r = Convert-Audio $f.FullName ([System.IO.Path]::ChangeExtension($f.FullName, '.m4a')) $MusicBitrateK 2
        $stats[$r]++
        if ($r -eq 'fail') { $failed.Add($f.FullName) }
        if ($r -eq 'ok' -and -not $KeepSource) { Remove-Item -LiteralPath $f.FullName -Force }
    }
} else {
    Write-Host "音乐目录不存在（audio\），跳过" -ForegroundColor Yellow
}

Write-Host ("音频：转换 {0}，已是最新 {1}，失败 {2}{3}" -f `
    $stats.ok, $stats.skip, $stats.fail, $(if ($WhatIfOnly) { "，待转 $($stats.plan)" } else { '' })) `
    -ForegroundColor $(if ($stats.fail -gt 0) { 'Yellow' } else { 'Green' })

# 一条都没转成还留着 ogg，就别改索引了，否则页面会全找不到语音
if ($stats.fail -gt 0 -and $stats.ok -eq 0 -and $stats.skip -eq 0 -and -not $WhatIfOnly) {
    $failed | Select-Object -First 10 | ForEach-Object { Write-Host "  失败：$_" -ForegroundColor Red }
    Write-Host "没有任何文件转换成功，索引未改动。" -ForegroundColor Yellow
    exit 1
}

# ---------------- 3. 视频：验证是否 iOS 认 ----------------

$videos = Get-ChildItem -LiteralPath $wwwRoot -Recurse -File -Filter *.mp4
$badVideo = New-Object System.Collections.Generic.List[string]
if ($videos.Count -gt 0) {
    Write-Host ("视频：{0} 个 mp4（逐个 ffprobe，起一次要几秒，整批约 1~2 分钟）" -f $videos.Count)
    foreach ($f in $videos) {
        # ffprobe 是静态链接的大二进制，起一次要好几秒，所以边验边打点，别让人以为卡死
        Write-Host "." -NoNewline
        $profile = ''
        if ($FFprobe) {
            $json = & $FFprobe -hide_banner -loglevel error -print_format json `
                -select_streams v:0 -show_entries stream=codec_name,profile,pix_fmt $f.FullName 2>$null | Out-String
            try { $profile = ($json | ConvertFrom-Json).streams[0] } catch { $profile = $null }
        }
        $okCodec = $profile -and $profile.codec_name -eq 'h264' -and $profile.pix_fmt -eq 'yuv420p'
        if ($profile -and $okCodec) { continue }      # H.264 + 4:2:0，iOS 原生能解，原样留着
        if (-not $profile) {
            # 没 ffprobe 就按扩展名放过，只提示一句
            continue
        }
        $badVideo.Add($f.FullName)
        Write-Host ("  需要重编码：{0}  ({1}/{2}/{3})" -f `
            $f.Name, $profile.codec_name, $profile.profile, $profile.pix_fmt) -ForegroundColor Yellow
    }
    Write-Host ""
    if ($badVideo.Count -eq 0) {
        Write-Host "  全部是 H.264 + yuv420p，iOS 直接能播，不动它们。" -ForegroundColor Green
    }
}

foreach ($src in $badVideo) {
    if ($WhatIfOnly) { continue }
    $tmp = [System.IO.Path]::ChangeExtension($src, '.ios.mp4')
    & $FFmpeg -hide_banner -loglevel error -y -i $src `
        -c:v libx264 -profile:v baseline -level 3.1 -pix_fmt yuv420p -crf $VideoCrf `
        -c:a aac -b:a 96k -movflags +faststart -map_metadata -1 $tmp 2>$null
    if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmp)) {
        Move-Item -LiteralPath $tmp -Destination $src -Force
        Write-Host ("  已重编码：$(Split-Path $src -Leaf)") -ForegroundColor Green
    } else {
        if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Force }
        Write-Host ("  重编码失败：$(Split-Path $src -Leaf)") -ForegroundColor Red
    }
}

# ---------------- 4. 改 js 里的扩展名引用 ----------------

# 只有这四处是文件名表，其余 js 不碰。
# 每项写成 from/to 具名键：早先用位置数组，PowerShell 会把嵌套数组摊平，
# 结果拿 $pair[0] 去替换时只取到一个字符（'.ogg' 变成 'o'），整份文件被改烂。
$patches = @(
    @{ file = 'js\core\voice-pack.js'; from = '.ogg'; to = '.m4a' },
    @{ file = 'js\core\deal-voice.js';  from = '.ogg'; to = '.m4a' },
    @{ file = 'js\core\audio.js';       from = 'audio/bgm.mp3'; to = 'audio/bgm.m4a' },
    @{ file = 'js\table\win-fx.js';     from = 'audio/hu.mp3';  to = 'audio/hu.m4a' }
)

Write-Host ""
foreach ($p in $patches) {
    $path = Join-Path $wwwRoot $p.file
    if (-not (Test-Path -LiteralPath $path)) { Write-Host "  缺文件：$($p.file)" -ForegroundColor Yellow; continue }

    # 兜底：待替换的串至少有 3 个字符，绝不允许单字符替换（那是灾难）
    if ($p.from.Length -lt 3) { throw "替换串太短：'$($p.from)'" }

    $text = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
    $total = ([regex]::Matches($text, [regex]::Escape($p.from))).Count
    if ($total -eq 0) { continue }

    if ($WhatIfOnly) {
        Write-Host ("  {0}：{1} 处待改（{2} -> {3}）" -f (Split-Path $path -Leaf), $total, $p.from, $p.to) -ForegroundColor Cyan
        continue
    }

    $text = $text.Replace($p.from, $p.to)
    [System.IO.File]::WriteAllText($path, $text, $utf8)

    # 改完再验一遍：旧串必须归零，否则说明替换没生效
    $left = ([regex]::Matches([System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8),
                              [regex]::Escape($p.from))).Count
    if ($left -gt 0) { throw "替换没生效：$(Split-Path $path -Leaf) 还剩 $left 处 '$($p.from)'" }
    Write-Host ("  {0}：{1} 处 {2} -> {3}" -f (Split-Path $path -Leaf), $total, $p.from, $p.to) -ForegroundColor Green
}

Write-Host ""
if ($WhatIfOnly) {
    Write-Host "演练结束，没有改动任何文件。" -ForegroundColor Cyan
} else {
    Write-Host "完成。重新 Run 一次 App，iPhone 上语音、背景音乐、特效视频就都能出了。" -ForegroundColor Green
}
