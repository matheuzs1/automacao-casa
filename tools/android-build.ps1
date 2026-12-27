# Builds the Android app (debug APK) with the local JDK/SDK/Gradle, keeping caches outside the project.
param([switch]$Install, [string]$Device = "", [ValidateSet("app", "widgets")][string]$Module = "app")

$ErrorActionPreference = "Stop"
$root = "$env:LOCALAPPDATA\Android"
$env:JAVA_HOME = "$root\jdk"
$env:ANDROID_HOME = "$root\Sdk"
$project = Join-Path (Split-Path $PSScriptRoot -Parent) "android"
$gradle = Get-ChildItem "$root\gradle-*\bin\gradle.bat" | Select-Object -First 1

& $gradle.FullName -p $project --project-cache-dir "$env:LOCALAPPDATA\GreeAC.build\android\.gradle" `
    "-Dsdk.dir=$env:ANDROID_HOME" ":${Module}:assembleDebug" --console=plain -q
if ($LASTEXITCODE -ne 0) { throw "build failed" }

$apk = "$env:LOCALAPPDATA\GreeAC.build\android\$Module\outputs\apk\debug\$Module-debug.apk"
"APK: $apk"

if ($Install) {
    $adb = "$root\Sdk\platform-tools\adb.exe"
    $target = if ($Device) { @("-s", $Device) } else { @() }
    & $adb @target install -r $apk
}
