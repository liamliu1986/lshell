param(
    [switch]$Debug
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$appGradle = Join-Path $PSScriptRoot 'app\build.gradle.kts'

# ---- Version -------------------------------------------------------------------------------
$gradleText = Get-Content $appGradle -Raw -Encoding utf8
$m = [regex]::Match($gradleText, 'sctermVersion\s*=\s*"([^"]+)"')
$version = if ($m.Success) { $m.Groups[1].Value } else { '0.1.0' }
Write-Host "Scterm Android version: $version"

# ---- Toolchain -----------------------------------------------------------------------------
if (-not $env:JAVA_HOME) {
    foreach ($candidate in @('C:\Program Files\Java\jdk-21', 'C:\Program Files\Java\jdk-17')) {
        if (Test-Path (Join-Path $candidate 'bin\java.exe')) { $env:JAVA_HOME = $candidate; break }
    }
}
if (-not $env:JAVA_HOME) { throw '找不到 JDK，请设置 JAVA_HOME（需要 JDK 17 或 21）。' }

$localProps = Join-Path $PSScriptRoot 'local.properties'
$sdkDir = $env:ANDROID_HOME
if (-not $sdkDir -and (Test-Path $localProps)) {
    $line = Get-Content $localProps | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
    if ($line) { $sdkDir = ($line -replace '^sdk\.dir=', '') -replace '\\(.)', '$1' }
}
if (-not $sdkDir) { $sdkDir = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path (Join-Path $sdkDir 'platforms'))) {
    throw "找不到 Android SDK：$sdkDir。请安装 Android SDK（platforms;android-35、build-tools;35.0.0）并设置 ANDROID_HOME。"
}
$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir
if (-not (Test-Path $localProps)) {
    $escaped = $sdkDir -replace '\\', '\\' -replace ':', '\:'
    "sdk.dir=$escaped" | Set-Content -Path $localProps -Encoding ascii
}

# ---- Release signing -----------------------------------------------------------------------
if (-not $Debug) {
    $signDir = if ($env:SCTERM_SIGNING_DIR) {
        $env:SCTERM_SIGNING_DIR
    } elseif ($env:LSHELL_SIGNING_DIR) {
        $env:LSHELL_SIGNING_DIR
    } else {
        $legacyDir = Join-Path $env:USERPROFILE '.lshell-android'
        if (Test-Path $legacyDir) { $legacyDir } else { Join-Path $env:USERPROFILE '.scterm-android' }
    }
    $keyFile = if ($env:SCTERM_KEYSTORE) {
        $env:SCTERM_KEYSTORE
    } elseif ($env:LSHELL_KEYSTORE) {
        $env:LSHELL_KEYSTORE
    } else {
        $newKey = Join-Path $signDir 'scterm-release.jks'
        $legacyKey = Join-Path $signDir 'lshell-release.jks'
        if (Test-Path $legacyKey) { $legacyKey } else { $newKey }
    }
    $propsFile = Join-Path $signDir 'keystore.properties'
    if (-not $env:SCTERM_KEYSTORE -and -not $env:LSHELL_KEYSTORE -and -not (Test-Path $keyFile)) {
        New-Item -ItemType Directory -Force $signDir | Out-Null
        & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -v `
            -keystore $keyFile -alias scterm -keyalg RSA -keysize 2048 -validity 10000 `
            -storepass 'scterm-signing' -keypass 'scterm-signing' `
            -dname 'CN=Scterm, OU=Scterm, O=Scterm, L=Local, ST=Local, C=CN' 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw '生成 release 签名密钥失败（keytool）。' }
        "storePassword=scterm-signing`nkeyAlias=scterm`nkeyPassword=scterm-signing" | Set-Content -Path $propsFile -Encoding ascii
        Write-Host "已生成本机 release 签名密钥：$keyFile（请妥善保存，后续升级 APK 必须使用同一密钥）"
    }
    $env:SCTERM_KEYSTORE = $keyFile
    if (-not $env:SCTERM_KEYSTORE_PASSWORD -and -not $env:LSHELL_KEYSTORE_PASSWORD) {
        $env:SCTERM_KEYSTORE_PASSWORD = 'scterm-signing'
        $env:SCTERM_KEY_ALIAS = 'scterm'
        $env:SCTERM_KEY_PASSWORD = 'scterm-signing'
        if (Test-Path $propsFile) {
            Get-Content $propsFile | ForEach-Object {
                if ($_ -match '^storePassword=(.*)$') { $env:SCTERM_KEYSTORE_PASSWORD = $Matches[1] }
                elseif ($_ -match '^keyAlias=(.*)$') { $env:SCTERM_KEY_ALIAS = $Matches[1] }
                elseif ($_ -match '^keyPassword=(.*)$') { $env:SCTERM_KEY_PASSWORD = $Matches[1] }
            }
        }
    } elseif (-not $env:SCTERM_KEYSTORE_PASSWORD) {
        $env:SCTERM_KEYSTORE_PASSWORD = $env:LSHELL_KEYSTORE_PASSWORD
        $env:SCTERM_KEY_ALIAS = if ($env:LSHELL_KEY_ALIAS) { $env:LSHELL_KEY_ALIAS } else { 'lshell' }
        $env:SCTERM_KEY_PASSWORD = if ($env:LSHELL_KEY_PASSWORD) { $env:LSHELL_KEY_PASSWORD } else { $env:LSHELL_KEYSTORE_PASSWORD }
    }
}

# ---- Build ---------------------------------------------------------------------------------
Push-Location $PSScriptRoot
try {
    $task = if ($Debug) { 'assembleDebug' } else { 'assembleRelease' }
    & (Join-Path $PSScriptRoot 'gradlew.bat') --no-daemon clean $task
    if ($LASTEXITCODE -ne 0) { throw "Gradle 构建失败（exit $LASTEXITCODE）" }
} finally {
    Pop-Location
}

if ($Debug) {
    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk'
} else {
    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
    if (-not (Test-Path $apk)) {
        throw "未找到已签名的 release APK：$apk。请检查签名配置（SCTERM_KEYSTORE 等环境变量）。"
    }
}

$distDir = Join-Path $root 'dist'
New-Item -ItemType Directory -Force $distDir | Out-Null
$suffix = if ($Debug) { '-debug' } else { '' }
$dest = Join-Path $distDir "Scterm-Android-$version$suffix.apk"
Copy-Item $apk $dest -Force
$info = Get-Item $dest
Write-Host ("APK 已生成：{0}（{1:N1} MB）" -f $info.FullName, ($info.Length / 1MB))
