@echo off
setlocal
cd /d "%~dp0..\.."
if not exist ".env" (
  echo .env was not found. Copy .env.example to .env and set strong passwords first.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

docker compose -f compose.yaml -f compose.dev.yaml up -d
set "EXIT_CODE=%ERRORLEVEL%"
if "%EXIT_CODE%"=="0" docker compose -f compose.yaml -f compose.dev.yaml ps
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
