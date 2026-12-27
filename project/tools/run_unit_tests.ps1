param(
    [switch]$Clean,
    [switch]$Online,
    [switch]$Force
)

# Gradle 8.13 has a Windows-only worker bug: its @argfile classpath is UTF-8, while the worker JVM
# reads it with the ANSI code page, so test workers cannot load classes when the project path has
# Chinese characters. Running through an ASCII E-drive junction keeps the real project in place
# and makes the worker classpath ASCII. This is only a local test-runner workaround.
$ErrorActionPreference = "Stop"
& "E:\桌面\Health\睡眠\睡眠日记App\env.ps1"

$project = "E:\桌面\Health\睡眠\睡眠日记App\project"
$link = "E:\Android\sleepdiary-m1-link"
if (-not (Test-Path -LiteralPath $link)) {
    New-Item -ItemType Junction -Path $link -Target $project | Out-Null
}
$item = Get-Item -LiteralPath $link
if ($item.LinkType -ne "Junction" -or ($item.Target -notcontains $project)) {
    throw "Test junction points somewhere else: $($item.Target)"
}

$gradleArgs = @("testDebugUnitTest", "--no-daemon", "--console=plain")
if ($Clean) { $gradleArgs = @("clean") + $gradleArgs }
if (-not $Online) { $gradleArgs += "--offline" }
if ($Force) { $gradleArgs += @("--rerun-tasks", "--no-build-cache") }

Push-Location -LiteralPath $link
try {
    & ".\gradlew.bat" @gradleArgs
    $code = $LASTEXITCODE
} finally {
    Pop-Location
}
if ($code -ne 0) {
    throw "Gradle unit tests failed with exit code $code"
}
