@echo off
setlocal
cd /d "%~dp0..\.."
if "%~1"=="" (
  echo Usage: restore-test.cmd backup-file.sql [yimu_aps_restore_name]
  echo The backup file must be in the project backups directory or use its /backups/ path.
  if not defined YIMU_NO_PAUSE pause
  exit /b 2
)
if not exist ".env" (
  echo .env was not found; Compose cannot load the database settings.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

docker compose exec -T mysql sh /opt/yimu/restore-test.sh %*
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
