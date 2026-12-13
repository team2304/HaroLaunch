@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Start-HaroLaunch.ps1"
if errorlevel 1 (
  echo.
  echo HaroLaunch did not start. See the message above.
  pause
)
