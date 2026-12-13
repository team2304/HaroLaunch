$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Docker Desktop was not found.' }
& docker compose stop
if ($LASTEXITCODE -ne 0) { throw 'Could not stop HaroLaunch. Check Docker Desktop.' }
Write-Host 'HaroLaunch stopped. Your database and uploaded projects are preserved.' -ForegroundColor Green
