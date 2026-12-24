param(
    [switch]$SkipJar
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$iss = Join-Path $PSScriptRoot 'scterm.iss'
$icon = Join-Path $PSScriptRoot 'scterm.ico'

# ---- Resolve tools -------------------------------------------------------------------------
function Find-Tool([string]$name, [string[]]$candidates) {
    if ($env:JAVA_HOME -and $name -eq 'jpackage.exe') {
        $p = Join-Path $env:JAVA_HOME "bin\$name"
        if (Test-Path $p) { return $p }
    }
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    foreach ($c in $candidates) {
        if ($c -and (Test-Path $c)) { return $c }
    }
    throw "找不到 $name，请先安装并加入 PATH（可通过环境变量指定，如 JAVA_HOME / ISCC）。"
}

$jpackage = Find-Tool 'jpackage.exe' @(
    'C:\Program Files\Java\jdk-21\bin\jpackage.exe',
    'C:\Program Files\Java\jdk-21\bin\jpackage'
)
$iscc = $env:ISCC
if (-not $iscc -or -not (Test-Path $iscc)) {
    $iscc = Find-Tool 'ISCC.exe' @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 6\ISCC.exe'),
        'C:\Program Files (x86)\Inno Setup 6\ISCC.exe',
        'C:\Program Files\Inno Setup 6\ISCC.exe',
        (Join-Path $env:TEMP 'InnoSetup6\ISCC.exe')
    )
}

if (-not (Test-Path $icon)) {
    throw "缺少图标文件：$icon"
}

# ---- Version from pom.xml ------------------------------------------------------------------
$pom = Get-Content (Join-Path $root 'pom.xml') -Raw -Encoding utf8
$m = [regex]::Match($pom, '<artifactId>scterm</artifactId>\s*<version>([^<]+)</version>')
if (-not $m.Success) {
    $m = [regex]::Match($pom, '<version>([^<]+)</version>')
}
$version = $m.Groups[1].Value.Trim()
Write-Host "Scterm version: $version"

# ---- Build executable jar ------------------------------------------------------------------
if (-not $SkipJar) {
    Push-Location $root
    try {
        $env:MAVEN_OPTS = '-Dfile.encoding=UTF-8'
        & (Join-Path $root 'mvnw.cmd') -q -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "Maven 构建失败（exit $LASTEXITCODE）" }
    } finally {
        Pop-Location
    }
}
$jar = Join-Path $root 'target\scterm.jar'
if (-not (Test-Path $jar)) { throw "找不到构建产物：$jar" }

# ---- Build self-contained app image with jpackage ------------------------------------------
$buildDir = Join-Path $root 'build'
$inputDir = Join-Path $buildDir 'jpackage-input'
$appImageDir = Join-Path $buildDir 'app-image'
if (Test-Path $inputDir) { Remove-Item -Recurse -Force $inputDir }
if (Test-Path $appImageDir) { Remove-Item -Recurse -Force $appImageDir }
New-Item -ItemType Directory -Force $inputDir | Out-Null
Copy-Item $jar (Join-Path $inputDir 'scterm.jar')

$modules = 'java.base,java.desktop,java.logging,java.net.http,java.naming,java.prefs,' +
           'java.security.jgss,java.security.sasl,java.xml,jdk.crypto.ec,jdk.crypto.cryptoki,jdk.unsupported'
& $jpackage --type app-image `
    --name Scterm `
    --app-version $version `
    --vendor 'Smartchat Studio' `
    --description 'Smartchat Term (SCterm) SSH workspace' `
    --input $inputDir `
    --main-jar scterm.jar `
    --main-class com.scterm.SctermApplication `
    --dest $appImageDir `
    --icon $icon `
    --java-options '-Dfile.encoding=UTF-8' `
    --add-modules $modules
if ($LASTEXITCODE -ne 0) { throw "jpackage 构建应用镜像失败（exit $LASTEXITCODE）" }
$appImage = Join-Path $appImageDir 'Scterm'
if (-not (Test-Path (Join-Path $appImage 'Scterm.exe'))) { throw "jpackage 未生成 Scterm.exe" }

# ---- Compile installer with Inno Setup -----------------------------------------------------
$distDir = Join-Path $root 'dist'
New-Item -ItemType Directory -Force $distDir | Out-Null
# OutputDir / OutputBaseFilename are defined in scterm.iss (relative to the script).
& $iscc "/DMyAppVersion=$version" $iss
if ($LASTEXITCODE -ne 0) { throw "Inno Setup 编译失败（exit $LASTEXITCODE）" }

$installer = Join-Path $distDir "Scterm-Setup-$version.exe"
if (-not (Test-Path $installer)) { throw "未生成安装程序：$installer" }

# The v0.4.x/v0.5.x built-in updater only recognizes Lshell-Setup-*.exe.
# Publish an identical legacy-name alias so those clients can discover v0.6.0.
$legacyInstaller = Join-Path $distDir "Lshell-Setup-$version.exe"
Copy-Item $installer $legacyInstaller -Force

$info = Get-Item $installer
Write-Host ("安装程序已生成：{0}（{1:N1} MB）" -f $info.FullName, ($info.Length / 1MB))
Write-Host ("旧更新器兼容别名：{0}" -f $legacyInstaller)
