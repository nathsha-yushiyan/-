@echo off
setlocal
cd /d "%~dp0..\.."

echo Stopping containers. The MySQL named volume and backups directory are preserved.
docker compose down
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
