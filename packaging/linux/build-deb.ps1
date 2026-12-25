param(
    [string]$Distro = "Ubuntu-24.04",
    [switch]$SkipJar
)

$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path

# Read version from pom.xml.
$pom = Get-Content (Join-Path $root "pom.xml") -Raw -Encoding UTF8
$versionMatch = [regex]::Match($pom, "(?s)<artifactId>scterm</artifactId>\s*<version>([^<]+)</version>")
if (-not $versionMatch.Success) {
    $versionMatch = [regex]::Match($pom, "<version>([^<]+)</version>")
}
$version = $versionMatch.Groups[1].Value.Trim()
Write-Host "Scterm version: $version"

# Build the shaded jar if requested. The jar is cross-platform and is reused
# by the Linux package.
if (-not $SkipJar) {
    $env:MAVEN_OPTS = "-Dfile.encoding=UTF-8"
    Push-Location $root
    try {
        & .\mvnw.cmd -q -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "Maven 构建失败（exit $LASTEXITCODE）" }
    } finally {
        Pop-Location
    }
}

$jar = Join-Path $root "target\scterm.jar"
if (-not (Test-Path $jar)) { throw "缺少 $jar；请先运行 .\mvnw.cmd package" }

# Ensure the 256x256 Linux PNG exists by extracting the PNG frame from the ICO.
$icon = Join-Path $PSScriptRoot "scterm.png"
if (-not (Test-Path $icon)) {
    Add-Type -AssemblyName System.Drawing
    $ico = Join-Path $root "installer\scterm.ico"
    if (-not (Test-Path $ico)) { throw "缺少图标：$ico" }
    $bytes = [IO.File]::ReadAllBytes($ico)
    $count = [BitConverter]::ToUInt16($bytes, 4)
    $extracted = $false
    for ($i = 0; $i -lt $count; $i++) {
        $entry = 6 + $i * 16
        $w = $bytes[$entry]; if ($w -eq 0) { $w = 256 }
        if ($w -eq 256) {
            $size = [BitConverter]::ToUInt32($bytes, $entry + 8)
            $offset = [BitConverter]::ToUInt32($bytes, $entry + 12)
            $frame = New-Object byte[] $size
            [Array]::Copy($bytes, $offset, $frame, 0, $size)
            [IO.File]::WriteAllBytes($icon, $frame)
            $extracted = $true
            break
        }
    }
    if (-not $extracted) {
        $source = New-Object System.Drawing.Icon($ico, 128, 128)
        $source.ToBitmap().Save($icon, [System.Drawing.Imaging.ImageFormat]::Png)
        $source.Dispose()
    }
}

# Ensure the source shell script uses LF. It remains in packaging/linux so
# its relative ROOT resolution stays correct.
$bashScript = Join-Path $PSScriptRoot "build-deb.sh"
$text = [IO.File]::ReadAllText($bashScript, [Text.UTF8Encoding]::new($false)) -replace "`r`n", "`n"
[IO.File]::WriteAllText($bashScript, $text, [Text.UTF8Encoding]::new($false))

# Convert D:\Projects\Lshell to /mnt/d/Projects/Lshell for WSL.
$drive = $root.Substring(0, 1).ToLowerInvariant()
$relative = $root.Substring(2) -replace "\\", "/"
$wslRoot = "/mnt/$drive$relative"
$wslScript = "$wslRoot/packaging/linux/build-deb.sh"

Write-Host "使用 WSL 发行版：$Distro"
& wsl.exe -d $Distro -e bash $wslScript
if ($LASTEXITCODE -ne 0) { throw "WSL .deb 构建失败（exit $LASTEXITCODE）" }

$deb = Get-ChildItem (Join-Path $root "dist") -Filter "Scterm-Ubuntu-$version-*.deb" |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1
if (-not $deb) { throw "未找到输出 .deb" }

$hash = (Get-FileHash $deb.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Host ""
Write-Host "DEB 构建完成：$($deb.FullName)"
Write-Host ("大小：{0:N0} 字节" -f $deb.Length)
Write-Host "SHA-256：$hash"
