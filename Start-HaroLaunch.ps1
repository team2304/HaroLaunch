$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Docker Desktop is required. Install and open Docker Desktop, then double-click Start-HaroLaunch.bat again.'
}

$null = & docker info --format '{{.ServerVersion}}' 2>$null
if ($LASTEXITCODE -ne 0) {
    $desktopExe = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (-not (Test-Path -LiteralPath $desktopExe)) {
        throw 'Docker Desktop is installed but not running. Open Docker Desktop, wait until it says Engine running, then double-click Start-HaroLaunch.bat again.'
    }
    Write-Host 'Opening Docker Desktop…' -ForegroundColor Cyan
    Start-Process -FilePath $desktopExe
}

$engineReady = $false
for ($attempt = 0; $attempt -lt 90; $attempt++) {
    & docker info --format '{{.ServerVersion}}' *> $null
    if ($LASTEXITCODE -eq 0) { $engineReady = $true; break }
    Start-Sleep -Seconds 2
}
if (-not $engineReady) { throw 'Docker Desktop is installed but its engine did not become ready. Open Docker Desktop and try again.' }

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

Write-Host 'Starting HaroLaunch. First launch may take a few minutes while Docker builds the app.' -ForegroundColor Cyan
& docker compose up --build -d
if ($LASTEXITCODE -ne 0) { throw 'Docker could not build or start HaroLaunch. Check Docker Desktop and the project README.' }

$healthy = $false
for ($attempt = 0; $attempt -lt 240; $attempt++) {
    try {
        $health = Invoke-RestMethod -Uri 'http://localhost:8080/actuator/health' -TimeoutSec 3
        if ($health.status -eq 'UP') { $healthy = $true; break }
    } catch { }
    Start-Sleep -Seconds 1
}
if (-not $healthy) {
    Write-Host 'HaroLaunch did not become ready. Recent app logs:' -ForegroundColor Yellow
    & docker compose logs --tail 80 app
    throw 'Startup timed out. The database and uploaded-project volumes were preserved.'
}

Write-Host 'HaroLaunch is ready at http://localhost:8080' -ForegroundColor Green
Start-Process 'http://localhost:8080'
