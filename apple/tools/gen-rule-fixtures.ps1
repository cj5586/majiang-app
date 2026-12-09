# 生成 iOS 侧的对账基准（apple/Tests/fixtures.json）
#
# 做什么：把安卓 rule 包原样编译一份，用 probe.Main 跑出「每种输入的期望结果」，
#         输出给 apple/Tests/fixtures.json。Swift 侧读同一份输入重算、逐项比对。
#
# 为什么这么做：iOS 这份 Swift 是照着 Java 写的，规则口径必须与安卓一字不差。
#   没有 Mac 也能验：本机有 JDK + Lombok 就能跑出标准答案，等 CI 能编 Swift 时再对账。
#
# 用法：
#   pwsh -File apple/tools/gen-rule-fixtures.ps1
#   pwsh -File apple/tools/gen-rule-fixtures.ps1 -LombokJar "C:\...\lombok-1.18.30.jar"
#
# 何时需要重跑：RULES.md 第 4 节改了分值与牌型，或 HandAnalyzer / HandShape / Wall 改了算法。

[CmdletBinding()]
param(
    [string]$AndroidRoot,
    [string]$Out,
    [string]$LombokJar = ''
)

$ErrorActionPreference = 'Stop'

if (-not $AndroidRoot) {
    $AndroidRoot = Join-Path $PSScriptRoot '..\..\android\app\src\main\java\com\majiang\app\majiang'
}
if (-not $Out) {
    $Out = Join-Path $PSScriptRoot '..\Tests\fixtures.json'
}

$javac = Get-Command javac -ErrorAction SilentlyContinue
if (-not $javac) { throw '没找到 javac：本机需要装 JDK（8 及以上）' }

if (-not $LombokJar) {
    $candidates = Get-ChildItem "$env:USERPROFILE\.gradle\caches" -Recurse -Filter 'lombok-*.jar' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch 'sources|javadoc' } |
        Sort-Object LastWriteTime -Descending
    if ($candidates) { $LombokJar = $candidates[0].FullName }
}
if (-not $LombokJar -or -not (Test-Path $LombokJar)) {
    throw '没找到 lombok jar：请用 -LombokJar 指定一个（Gradle 缓存里通常有一份）'
}

$build = Join-Path $env:TEMP 'mj-fixtures'
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $build 'src'), (Join-Path $build 'out') | Out-Null

$target = Join-Path $build 'src\com\majiang\app\majiang'
New-Item -ItemType Directory -Force -Path (Join-Path $target 'rule'), (Join-Path $target 'entity') | Out-Null
Copy-Item (Join-Path $AndroidRoot 'rule\*.java') (Join-Path $target 'rule')
Copy-Item (Join-Path $AndroidRoot 'entity\MeldType.java') (Join-Path $target 'entity')

# 基准工程自带的：占位 RoomSnapshot + 生成器
Copy-Item (Join-Path $PSScriptRoot '..\Tests\java-baseline\src\*') (Join-Path $build 'src') -Recurse -Force

$files = Get-ChildItem (Join-Path $build 'src') -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$javacArgs = @('-encoding', 'UTF-8', '-nowarn', '-cp', $LombokJar, '-d', (Join-Path $build 'out')) + $files
& javac @javacArgs
if ($LASTEXITCODE -ne 0) { throw "javac 失败（exit=$LASTEXITCODE）" }

$outFull = [IO.Path]::GetFullPath($Out)
& java -cp "$(Join-Path $build 'out');$LombokJar" probe.Main $outFull
if ($LASTEXITCODE -ne 0) { throw "运行失败（exit=$LASTEXITCODE）" }
if (-not (Test-Path $outFull)) { throw "没有生成 $outFull" }

$text = [IO.File]::ReadAllText($outFull, [Text.Encoding]::UTF8)
$caseCount = ([regex]::Matches($text, '"expect":\{')).Count
"fixtures 已写出：$outFull"
"  用例 $caseCount 条（含牌墙、胡牌、向形）"
"  体积 $([math]::Round((Get-Item $outFull).Length / 1024, 1)) KB"
