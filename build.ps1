# Builds ZaloPet. Usage: .\build.ps1 [gradle-task]   (default: :app:assembleDebug)
#
# Toolchain lookup (first match wins):
#   1. $env:ANDROID_BUILD_TOOLS (or $env:ZALOPET_TOOLS): folder containing
#      jdk\jdk-17*, android-sdk and gradle\gradle-8.7
#   2. $env:USERPROFILE\android-build-tools (same layout, optional)
#   3. Standard JAVA_HOME / ANDROID_HOME + gradlew.bat / gradle on PATH
#
# Java/Gradle cannot canonicalize paths containing non-ASCII characters on
# Windows, so when the project sits under a folder with diacritics the build is
# staged into an ASCII temp folder and the APK is copied back to .\dist.
$ErrorActionPreference = "Stop"

$tools = if ($env:ANDROID_BUILD_TOOLS) { $env:ANDROID_BUILD_TOOLS }
         elseif ($env:ZALOPET_TOOLS) { $env:ZALOPET_TOOLS }
         else { Join-Path $env:USERPROFILE "android-build-tools" }

if (Test-Path $tools) {
    $jdk = Get-ChildItem (Join-Path $tools "jdk") -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    if (Test-Path (Join-Path $tools "android-sdk")) {
        $env:ANDROID_HOME = Join-Path $tools "android-sdk"
    }
}
if ($env:JAVA_HOME) { $env:Path = "$($env:JAVA_HOME)\bin;$env:Path" }
if ($env:ANDROID_HOME) { $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME }

$task = if ($args.Count -gt 0) { $args[0] } else { ":app:assembleDebug" }
$extra = @()
if ($args.Count -gt 1) { $extra = $args[1..($args.Count - 1)] }

$src = $PSScriptRoot
$stage = $src
if ($src -match '[^\x00-\x7F]') {
    $stage = Join-Path $env:TEMP "zalopet-build"
    if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
    New-Item -ItemType Directory -Force $stage | Out-Null
    foreach ($item in @("app", "gradle", "gradlew", "gradlew.bat", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "build.ps1", "tools")) {
        $p = Join-Path $src $item
        if (Test-Path $p) { Copy-Item -Recurse -Path $p -Destination $stage }
    }
    foreach ($junk in @("app\build", "build", ".gradle", "dist")) {
        $j = Join-Path $stage $junk
        if (Test-Path $j) { Remove-Item -Recurse -Force $j }
    }
}

if ($env:ANDROID_HOME) {
    Set-Content -Encoding ASCII (Join-Path $stage "local.properties") "sdk.dir=$($env:ANDROID_HOME.Replace('\','/'))"
}

$gradle = Join-Path $tools "gradle\gradle-8.7\bin\gradle.bat"
if (-not (Test-Path $gradle)) {
    $wrapper = Join-Path $stage "gradlew.bat"
    $gradle = if (Test-Path $wrapper) { $wrapper } else { "gradle" }
}
$gradleDir = Split-Path -Parent $gradle
if ($gradleDir) { $env:Path = "$gradleDir;$env:Path" } else { $gradle = "gradle" }

& $gradle $task @extra --no-daemon -p $stage
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$apk = Get-ChildItem (Join-Path $stage "app\build\outputs\apk") -Recurse -Filter "*.apk" -ErrorAction SilentlyContinue | Select-Object -First 1
if ($apk) {
    $dist = Join-Path $src "dist"
    New-Item -ItemType Directory -Force $dist | Out-Null
    $out = Join-Path $dist "ZaloPet-debug.apk"
    Copy-Item $apk.FullName $out -Force
    Write-Output "APK -> $out ($((Get-Item $out).Length) bytes)"
}
