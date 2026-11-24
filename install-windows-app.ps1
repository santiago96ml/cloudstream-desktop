param(
    [switch]$Rebuild,
    [switch]$SkipShortcuts,
    [switch]$ForceClose
)

$ErrorActionPreference = "Stop"

$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$distDir = Join-Path $scriptRoot "desktop-app\build\compose\binaries\main\app\CloudStreamDesktop"
$installDir = Join-Path $env:LOCALAPPDATA "Programs\CloudStreamDesktop"

if ($Rebuild -or -not (Test-Path (Join-Path $distDir "CloudStreamDesktop.exe"))) {
    Write-Host "Compilando CloudStreamDesktop.exe nativo para Windows..."
    Push-Location $scriptRoot
    try {
        & (Join-Path $scriptRoot "gradlew.bat") ":desktop-app:createDistributable" "--no-daemon" "--console=plain"
        if ($LASTEXITCODE -ne 0) {
            throw "Fallo gradlew :desktop-app:createDistributable con codigo $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

$running = Get-Process -Name "CloudStreamDesktop" -ErrorAction SilentlyContinue
if ($running) {
    if ($ForceClose) {
        Write-Host "Cerrando CloudStreamDesktop.exe en ejecucion..."
        foreach ($p in $running) {
            $null = $p.CloseMainWindow()
        }
        $deadline = (Get-Date).AddSeconds(4)
        while ((Get-Date) -lt $deadline -and (Get-Process -Name "CloudStreamDesktop" -ErrorAction SilentlyContinue)) {
            Start-Sleep -Milliseconds 250
        }
        $stillAlive = Get-Process -Name "CloudStreamDesktop" -ErrorAction SilentlyContinue
        if ($stillAlive) {
            $stillAlive | Stop-Process -Force -ErrorAction SilentlyContinue
            Start-Sleep -Milliseconds 400
        }
    } else {
        throw "CloudStreamDesktop.exe esta en ejecucion (PID: $($running.Id -join ', ')). Cerralo o usa -ForceClose antes de reinstalar."
    }
}

New-Item -ItemType Directory -Force -Path $installDir | Out-Null

Write-Host "Instalando aplicacion en $installDir..."
& robocopy $distDir $installDir /MIR /R:2 /W:1 /NFL /NDL /NJH /NJS /NC /NS /NP | Out-Null
$rc = $LASTEXITCODE
if ($rc -gt 7) {
    throw "robocopy fallo con codigo $rc"
}

$exePath = Join-Path $installDir "CloudStreamDesktop.exe"
if (-not (Test-Path $exePath)) {
    throw "No se encontro el ejecutable instalado en $exePath"
}

if (-not $SkipShortcuts) {
    $shell = New-Object -ComObject WScript.Shell
    $targets = @(
        (Join-Path ([Environment]::GetFolderPath("Desktop")) "CloudStream Desktop.lnk"),
        (Join-Path ([Environment]::GetFolderPath("Programs")) "CloudStream Desktop.lnk")
    )
    foreach ($lnkPath in $targets) {
        $lnkDir = Split-Path -Parent $lnkPath
        New-Item -ItemType Directory -Force -Path $lnkDir | Out-Null
        $shortcut = $shell.CreateShortcut($lnkPath)
        $shortcut.TargetPath = $exePath
        $shortcut.WorkingDirectory = $installDir
        $shortcut.IconLocation = "$exePath,0"
        $shortcut.Description = "CloudStream Desktop"
        $shortcut.Save()
        Write-Host "Acceso directo creado: $lnkPath"
    }
}

Write-Host "INSTALL_OK exe=$exePath"
