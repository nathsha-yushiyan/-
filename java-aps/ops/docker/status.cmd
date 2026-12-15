@echo off
setlocal
cd /d "%~dp0..\.."
docker compose ps
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
