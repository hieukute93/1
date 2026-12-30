# Builds ZaloPet with the local offline toolchain.
# Usage: .\build.ps1 [gradle-task]   (default: :app:assembleDebug)
#
# Java/Gradle cannot canonicalize paths containing non-ASCII characters on this
# machine, so when the project sits under a Vietnamese OneDrive folder the build
# is staged into an ASCII temp folder and the APK is copied back to .\dist.
$ErrorActionPreference = "Stop"
$tools = "C:\Users\anhye\android-build-tools"
$env:JAVA_HOME = "$tools\jdk\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "$tools\android-sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

$task = if ($args.Count -gt 0) { $args[0] } else { ":app:assembleDebug" }
$extra = @()
if ($args.Count -gt 1) { $extra = $args[1..($args.Count - 1)] }

$src = $PSScriptRoot
$stage = $src
if ($src -match '[^\x00-\x7F]') {
    $stage = Join-Path $env:TEMP "zalopet-build"
    if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
    New-Item -ItemType Directory -Force $stage | Out-Null
    foreach ($item in @("app", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "build.ps1", "tools")) {
        $p = Join-Path $src $item
        if (Test-Path $p) { Copy-Item -Recurse -Path $p -Destination $stage }
    }
    foreach ($junk in @("app\build", "build", ".gradle", "dist")) {
        $j = Join-Path $stage $junk
        if (Test-Path $j) { Remove-Item -Recurse -Force $j }
    }
}

Set-Content -Encoding ASCII (Join-Path $stage "local.properties") "sdk.dir=$($env:ANDROID_HOME.Replace('\','/'))"

& "$tools\gradle\gradle-8.7\bin\gradle.bat" $task @extra --no-daemon -p $stage
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$apk = Get-ChildItem (Join-Path $stage "app\build\outputs\apk") -Recurse -Filter "*.apk" -ErrorAction SilentlyContinue | Select-Object -First 1
if ($apk) {
    $dist = Join-Path $src "dist"
    New-Item -ItemType Directory -Force $dist | Out-Null
    $out = Join-Path $dist "ZaloPet-debug.apk"
    Copy-Item $apk.FullName $out -Force
    Write-Output "APK -> $out ($((Get-Item $out).Length) bytes)"
}
