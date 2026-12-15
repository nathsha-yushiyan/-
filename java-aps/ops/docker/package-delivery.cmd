@echo off
setlocal
cd /d "%~dp0..\.."
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0package-delivery.ps1" %*
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
