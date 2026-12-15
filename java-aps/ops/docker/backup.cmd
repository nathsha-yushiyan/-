@echo off
setlocal
cd /d "%~dp0..\.."
if not exist ".env" (
  echo .env was not found; Compose cannot load the database settings.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

if not exist "backups" mkdir "backups"
docker compose exec -T mysql sh /opt/yimu/backup.sh
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
