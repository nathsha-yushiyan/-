@echo off
setlocal
cd /d "%~dp0..\.."
set "VERSION=%~1"
if not defined VERSION set "VERSION=0.1.0"
if not exist "dist" mkdir "dist"

docker image inspect "yimu-aps:%VERSION%" >nul 2>nul
if errorlevel 1 (
  echo Image yimu-aps:%VERSION% was not found. Run ops\docker\build.cmd first.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)
docker image inspect "mysql:8.0" >nul 2>nul
if errorlevel 1 (
  echo Image mysql:8.0 was not found. Pull it with: docker pull mysql:8.0
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

set "OUTPUT=%CD%\dist\yimu-aps-images-%VERSION%.tar"
echo Saving images to %OUTPUT%
docker save --output "%OUTPUT%" "yimu-aps:%VERSION%" "mysql:8.0"
set "EXIT_CODE=%ERRORLEVEL%"
if "%EXIT_CODE%"=="0" echo Offline image archive created. Copy it together with the deployment files.
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
