param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$runtimeDir = Join-Path $scriptRoot "runtime"
$targetDll = Join-Path $runtimeDir "libmpv-2.dll"
$expectedSha256 = "88504ee5560942a955405e99dfb5971368e4cf851321f36565bf2a667271db1b"
$downloadUrl = "https://github.com/santiago96ml/cloudstream-desktop/releases/download/v1.0.0/libmpv-2.dll"

New-Item -ItemType Directory -Force -Path $runtimeDir | Out-Null

if (-not $Force -and (Test-Path $targetDll)) {
    $actual = (Get-FileHash $targetDll -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -eq $expectedSha256) {
        Write-Host "libmpv-2.dll ya esta listo (SHA-256 verificado)."
        exit 0
    }
    Write-Warning "libmpv-2.dll existente tiene hash distinto ($actual); redescargando..."
}

Write-Host "Descargando libmpv-2.dll desde $downloadUrl ..."
$tmpDll = "$targetDll.tmp"
Remove-Item $tmpDll -Force -ErrorAction SilentlyContinue
Invoke-WebRequest -Uri $downloadUrl -OutFile $tmpDll -UseBasicParsing
$downloadedHash = (Get-FileHash $tmpDll -Algorithm SHA256).Hash.ToLowerInvariant()
if ($downloadedHash -ne $expectedSha256) {
    Remove-Item $tmpDll -Force -ErrorAction SilentlyContinue
    throw "Fallo la verificacion SHA-256 de libmpv-2.dll. Esperado=$expectedSha256 Recibido=$downloadedHash"
}
Move-Item -Force $tmpDll $targetDll
Write-Host "OK: runtime\libmpv-2.dll descargado y verificado."
