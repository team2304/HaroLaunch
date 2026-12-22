# Starts HaroLaunch and opens it in the browser: with Docker when it is installed, otherwise with the JDK and Maven.
# Set HAROLAUNCH_PORT to use another port than 8080.
param([switch]$NoBrowser)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$port = if ($env:HAROLAUNCH_PORT) { $env:HAROLAUNCH_PORT } else { '8080' }
$address = "http://localhost:$port"

# Docker reports a stopped engine on the error stream. With "Stop", Windows PowerShell 5.1 would end the script there,
# before it can start the engine.
function Test-DockerEngine {
    $ErrorActionPreference = 'Continue'
    & docker info --format '{{.ServerVersion}}' *> $null
    return $LASTEXITCODE -eq 0
}

$envPath = Join-Path $PSScriptRoot '.env'
if (-not (Test-Path -LiteralPath $envPath)) {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot '.env.example') -Destination $envPath
}
$envLines = [System.Collections.Generic.List[string]]::new()
Get-Content -LiteralPath $envPath | ForEach-Object { [void]$envLines.Add($_) }
$secretLine = -1
for ($i = 0; $i -lt $envLines.Count; $i++) {
    if ($envLines[$i] -match '^\s*JWT_SECRET\s*=\s*(.*)$') { $secretLine = $i; break }
}
$needsNewSecret = $secretLine -lt 0
if (-not $needsNewSecret) {
    if ($envLines[$secretLine] -match 'replace-this-before-running|^\s*JWT_SECRET\s*=\s*$') { $needsNewSecret = $true }
    else {
        try {
            $existingSecret = ($envLines[$secretLine] -split '=', 2)[1].Trim()
            if ([Convert]::FromBase64String($existingSecret).Length -lt 32) { $needsNewSecret = $true }
        } catch { $needsNewSecret = $true }
    }
}
if ($needsNewSecret) {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $secret = [Convert]::ToBase64String($bytes)
    if ($secretLine -lt 0) { [void]$envLines.Add("JWT_SECRET=$secret") }
    else { $envLines[$secretLine] = "JWT_SECRET=$secret" }
    [IO.File]::WriteAllLines($envPath, $envLines, [Text.Encoding]::ASCII)
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'Docker is not installed, so HaroLaunch starts with its own database. The first launch downloads what it needs.' -ForegroundColor Cyan
    if (-not $NoBrowser) {
        $null = Start-Job -ArgumentList $address -ScriptBlock {
            param($address)
            for ($attempt = 0; $attempt -lt 600; $attempt++) {
                try { if ((Invoke-RestMethod -Uri "$address/actuator/health" -TimeoutSec 3).status -eq 'UP') { Start-Process $address; break } } catch { }
                Start-Sleep -Seconds 1
            }
        }
    }
    & (Join-Path $PSScriptRoot 'run-local.ps1') -Demo
    exit $LASTEXITCODE
}

if (-not (Test-DockerEngine)) {
    $desktopExe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (-not (Test-Path -LiteralPath $desktopExe)) {
        throw 'Docker is installed but not running. Start it, then double-click Start-HaroLaunch.bat again.'
    }
    Write-Host 'Opening Docker Desktop...' -ForegroundColor Cyan
    Start-Process -FilePath $desktopExe
    $engineReady = $false
    for ($attempt = 0; $attempt -lt 90 -and -not $engineReady; $attempt++) {
        Start-Sleep -Seconds 2
        $engineReady = Test-DockerEngine
    }
    if (-not $engineReady) { throw 'Docker Desktop is installed but its engine did not become ready. Open Docker Desktop and try again.' }
}

Write-Host 'Starting HaroLaunch. First launch may take a few minutes while Docker builds the app.' -ForegroundColor Cyan
& docker compose up --build -d
if ($LASTEXITCODE -ne 0) { throw 'Docker could not build or start HaroLaunch. Check Docker Desktop and the project README.' }

$healthy = $false
for ($attempt = 0; $attempt -lt 240; $attempt++) {
    try {
        $health = Invoke-RestMethod -Uri "$address/actuator/health" -TimeoutSec 3
        if ($health.status -eq 'UP') { $healthy = $true; break }
    } catch { }
    Start-Sleep -Seconds 1
}
if (-not $healthy) {
    Write-Host 'HaroLaunch did not become ready. Recent app logs:' -ForegroundColor Yellow
    & docker compose logs --tail 80 app
    throw 'Startup timed out. The database and uploaded-project volumes were preserved.'
}

Write-Host "HaroLaunch is ready at $address" -ForegroundColor Green
if (-not $NoBrowser) { Start-Process $address }
