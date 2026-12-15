@echo off
setlocal
cd /d "%~dp0..\.."
if exist "config\local-env.cmd" call "config\local-env.cmd"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Restore-TestDatabase.ps1" %*
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
