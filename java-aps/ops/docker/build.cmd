@echo off
setlocal
cd /d "%~dp0..\.."
if not exist ".env" (
  echo .env was not found. Copy .env.example to .env and set strong passwords first.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

docker compose build app
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" goto :done
docker compose pull mysql
set "EXIT_CODE=%ERRORLEVEL%"

:done
if "%EXIT_CODE%"=="0" echo Docker image build completed.
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
