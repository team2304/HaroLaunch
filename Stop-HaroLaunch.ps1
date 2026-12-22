$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'Without Docker, HaroLaunch runs in the window that started it. Press Ctrl+C there to stop it.' -ForegroundColor Yellow
    exit 0
}
& docker compose stop
if ($LASTEXITCODE -ne 0) { throw 'Could not stop HaroLaunch. Check Docker Desktop.' }
Write-Host 'HaroLaunch stopped. Your database and uploaded projects are preserved.' -ForegroundColor Green
