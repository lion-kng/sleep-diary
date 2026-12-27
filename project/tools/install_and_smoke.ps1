param(
  [string]$Serial = ""
)
$ErrorActionPreference = 'Continue'
$env:ANDROID_HOME = "E:\Android\android-sdk"
$adb = "E:\Android\android-sdk\platform-tools\adb.exe"
$root = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
$logs = Join-Path $root "logs"
if(-not (Test-Path $apk)){ Write-Output "APK_NOT_FOUND: $apk"; exit 3 }
if(-not $Serial){
  $devs = & $adb devices | Select-String -Pattern '^\S+\s+device$' | ForEach-Object { ($_.Line -split '\s+')[0] }
  $Serial = ($devs | Select-Object -First 1)
}
if(-not $Serial){ Write-Output "NO_DEVICE"; exit 2 }
Write-Output "DEVICE=$Serial"
& $adb -s $Serial install -r $apk 2>&1 | ForEach-Object { Write-Output $_ }
if($LASTEXITCODE -ne 0){ Write-Output "INSTALL_FAILED exit=$LASTEXITCODE"; exit 1 }
Write-Output "INSTALL_OK"
& $adb -s $Serial logcat -c
& $adb -s $Serial shell am start -W -n com.sleepdiary.app/.MainActivity 2>&1 | ForEach-Object { Write-Output $_ }
Start-Sleep -Seconds 3
& $adb -s $Serial shell screencap -p /sdcard/m05_launch.png 2>$null | Out-Null
& $adb -s $Serial pull /sdcard/m05_launch.png (Join-Path $logs "m05_launch.png") 2>&1 | Out-Null
Write-Output "=== top activity ==="
& $adb -s $Serial shell dumpsys activity activities 2>&1 | Select-String -Pattern 'topResumedActivity|ResumedActivity' | Select-Object -First 2 | ForEach-Object { Write-Output $_.Line.Trim() }
Write-Output "=== crash check ==="
& $adb -s $Serial logcat -d -t 400 2>&1 | Select-String -Pattern 'FATAL EXCEPTION|AndroidRuntime' | Select-Object -Last 10 | ForEach-Object { Write-Output $_.Line }
Write-Output "DONE"
