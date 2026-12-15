@echo off
setlocal
cd /d "%~dp0..\.."
if exist "config\local-env.cmd" call "config\local-env.cmd"

if not defined YIMU_MAVEN_CMD where mvn >nul 2>nul && set "YIMU_MAVEN_CMD=mvn"
if not defined YIMU_MAVEN_CMD (
  for /d %%D in ("%ProgramFiles%\JetBrains\IntelliJ IDEA*") do (
    if exist "%%~fD\plugins\maven\lib\maven3\bin\mvn.cmd" set "YIMU_MAVEN_CMD=%%~fD\plugins\maven\lib\maven3\bin\mvn.cmd"
  )
)
if not defined YIMU_MAVEN_CMD (
  echo Maven was not found. Set YIMU_MAVEN_CMD to the full path of mvn.cmd.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

if "%~1"=="" (
  call "%YIMU_MAVEN_CMD%" -DskipTests package
) else (
  call "%YIMU_MAVEN_CMD%" %*
)
set "EXIT_CODE=%ERRORLEVEL%"
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
