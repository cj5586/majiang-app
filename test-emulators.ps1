# ============================================================
# 青岛麻将 - 双模拟器联机冒烟测试脚本
# PowerShell 5 兼容版
# ============================================================

$ErrorActionPreference = "Continue"
$adb  = "D:\ProgramData\Android\Sdk\platform-tools\adb.exe"
$emu  = "D:\ProgramData\Android\Sdk\emulator\emulator.exe"
$apk  = "D:\project\majiang-app\android\app\build\outputs\apk\debug\app-debug.apk"
$pkg  = "com.majiang.app"
$act  = ".MainActivity"

Write-Host "========================================"
Write-Host "  Majiang - Dual Emulator Smoke Test"
Write-Host "========================================"
Write-Host ""

# Step 0: check APK
if (-not (Test-Path $apk)) {
    Write-Host "[FAIL] APK not found: $apk" -ForegroundColor Red
    exit 1
}
$apkSize = [math]::Round((Get-Item $apk).Length / 1MB, 1)
Write-Host "[OK] APK ready ($apkSize MB)" -ForegroundColor Green

# Step 1: kill old
Write-Host ""
Write-Host "[1/5] Kill old emulators..." -ForegroundColor Yellow
Get-Process -Name "emulator*","qemu*" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Seconds 2
& $adb kill-server 2>$null
Start-Sleep -Seconds 1
& $adb start-server 2>$null

# Step 2: launch two
Write-Host "[2/5] Launch two emulators..." -ForegroundColor Yellow
Start-Process -FilePath $emu -ArgumentList @("-avd","Medium_Phone","-no-snapshot-load","-no-boot-anim","-gpu","swiftshader_indirect")
Start-Process -FilePath $emu -ArgumentList @("-avd","Medium_Phone_2","-no-snapshot-load","-no-boot-anim","-gpu","swiftshader_indirect")

$booted = 0
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 5
    $booted = 0
    $lines = (& $adb devices 2>&1 | Out-String) -split "`n" | Select-Object -Skip 1 | Where-Object { $_.Trim() -ne "" }
    foreach ($l in $lines) {
        if ($l -match "emulator-(\d+).*device") {
            $port = $Matches[1]
            $chk = (& $adb -s "emulator-$port" shell getprop sys.boot_completed 2>&1 | Out-String).Trim()
            if ($chk -eq "1") { $booted++ }
        }
    }
    Write-Host "  booting... ($booted/2)" -ForegroundColor Gray
    if ($booted -ge 2) { break }
}

if ($booted -lt 2) {
    Write-Host "[FAIL] Emulator boot timeout" -ForegroundColor Red
    & $adb devices -l
    Write-Host ""
    Write-Host "HINT: Open Android Studio > Device Manager > start emulators manually"
    exit 1
}

Write-Host "[OK] Both online" -ForegroundColor Green
& $adb devices -l

# Step 3: install
Write-Host ""
Write-Host "[3/5] Install APK..." -ForegroundColor Yellow
$devs = @()
$lines = (& $adb devices 2>&1 | Out-String) -split "`n" | Select-Object -Skip 1 | Where-Object { $_ -match "emulator-\d+\s+device" }
foreach ($l in $lines) {
    $parts = ($l.Trim() -split "\s+")
    if ($parts.Count -ge 1) { $devs += $parts[0] }
}
foreach ($dev in $devs) {
    Write-Host "  -> $dev" -ForegroundColor Cyan
    & $adb -s $dev install -r -t $apk 2>&1 | Select-Object -Last 2
}

# Step 4: launch app
Write-Host ""
Write-Host "[4/5] Launch app..." -ForegroundColor Yellow
foreach ($dev in $devs) {
    & $adb -s $dev shell am force-stop $pkg 2>$null
    & $adb -s $dev shell am start -n "$pkg/$act" 2>$null
}
Write-Host "[OK] App launched on both" -ForegroundColor Green

# Step 5: tips + logcat
Write-Host ""
Write-Host "[5/5] Showing logcat (Ctrl+C to stop)" -ForegroundColor Yellow
Write-Host ""
Write-Host "====== MANUAL TEST CHECKLIST ======" -ForegroundColor Cyan
Write-Host ""
Write-Host "P0 - Back key matrix:"
Write-Host "  Home -> Back = exit confirm"
Write-Host "  Settings modal -> Back = close modal"
Write-Host "  Rules modal -> Back = close modal"
Write-Host "  In game -> Back = confirm dialog"
Write-Host "  Result overlay -> Back = no exit"
Write-Host ""
Write-Host "P0 - Background:"
Write-Host "  In game, press Home 10s -> BGM/polling stop; back = immediate refresh"
Write-Host ""
Write-Host "P1 - History page:"
Write-Host "  Finish a hand -> Home click 'ZhanJi' button"
Write-Host "  Settings -> 'Recent History' tab"
Write-Host ""
Write-Host "P2 - Owner takeover:"
Write-Host "  Two emulators LAN -> kill owner: adb -s emulator-5554 shell am force-stop com.majiang.app"
Write-Host "  Check if joiner auto-continues"
Write-Host ""
Write-Host "Useful commands:"
Write-Host "  adb -s emulator-5554 shell am force-stop com.majiang.app"
Write-Host "  adb -s emulator-5554 logcat -s WVConsole:* LocalServer:*"
Write-Host ""

& $adb logcat -c 2>$null
& $adb logcat -s "WVConsole:*" "LocalServer:*" 2>&1
