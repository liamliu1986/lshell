# Export the Zhiliao brand icon and sync it to Windows, Linux, Android and desktop resources.
# Requires local Chrome; override chrome.exe path with the CHROME_PATH environment variable.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$buildScript = Join-Path $root 'build.js'

if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    throw 'Node.js was not found. Install Node.js or make node available in PATH.'
}

& node $buildScript
if ($LASTEXITCODE -ne 0) {
    throw "Icon export failed with exit code $LASTEXITCODE."
}

Write-Host 'Icons synced to installer/scterm.ico, packaging/linux/scterm.png, Android mipmap resources and desktop resources.'
