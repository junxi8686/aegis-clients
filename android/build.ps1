param(
    # Any Gradle task line, e.g. ":app:assembleRelease" or ":app:assembleDebug".
    [string]$Tasks = ":app:assembleRelease",
    [switch]$Clean,
    [int]$Tail = 60
)

# Build ChatUI with the workspace-local toolchain (nothing is installed machine-wide).
$w = "C:\Users\junxi\Documents\deepseek-harness\default-workspace"

$env:JAVA_HOME = "$w\toolchain\jdk\jdk-21.0.12.1+1"
$env:GRADLE_USER_HOME = "$w\toolchain\gradle-home"
$env:ANDROID_HOME = "$w\toolchain\android-sdk"
$env:ANDROID_SDK_ROOT = "$w\toolchain\android-sdk"
$env:ANDROID_USER_HOME = "$w\toolchain\android-home"
Remove-Item Env:ANDROID_PREFS_ROOT -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $env:ANDROID_USER_HOME | Out-Null

$env:TMP = "$w\toolchain\tmp"
$env:TEMP = $env:TMP
New-Item -ItemType Directory -Force -Path $env:TMP | Out-Null

$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

Write-Output "java:   $((& java -version 2>&1)[0])"
Write-Output "sdk:    $env:ANDROID_HOME"
Write-Output "gradle: 9.3.0"

$log = "$w\toolchain\chatui-build.log"
$gradle = "$w\toolchain\gradle-dist\gradle-9.3.0\bin\gradle.bat"
$args = @("-p", $PSScriptRoot) + ($Tasks -split " ") + @("--console=plain")
if ($Clean) { $args += "clean" }

Write-Output ("`nrunning: gradle " + ($args -join " ") + "`n")
& $gradle @args 2>&1 | Tee-Object -FilePath $log | Out-Null
$code = $LASTEXITCODE

Write-Output "---- last $Tail lines of the log ----"
Get-Content $log -Tail $Tail
Write-Output ("EXITCODE=" + $code)

# Brand build output: dist/Aegis-<versionName>.apk (old ChatUI apks are removed).
if ($code -eq 0) {
    try {
        $gradleFile = Join-Path $PSScriptRoot 'app\build.gradle.kts'
        $versionMatch = [regex]::Match([IO.File]::ReadAllText($gradleFile), 'versionName\s*=\s*"([^"]+)"')
        $versionName = if ($versionMatch.Success) { $versionMatch.Groups[1].Value } else { "0.1" }
        $debugApk = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk'
        if (Test-Path $debugApk) {
            $dist = Join-Path $PSScriptRoot 'dist'
            New-Item -ItemType Directory -Force -Path $dist | Out-Null
            Get-ChildItem $dist -Filter '*.apk' -ErrorAction SilentlyContinue | Remove-Item -Force
            $target = Join-Path $dist "Aegis-$versionName.apk"
            Copy-Item $debugApk $target -Force
            Write-Output ("APK: " + $target)
        }
    } catch {
        Write-Output ("APK copy skipped: " + $_.Exception.Message)
    }
}

exit $code
