@echo off
setlocal
cd /d "%~dp0..\.."

if exist "config\local-env.cmd" call "config\local-env.cmd"
if not defined YIMU_SERVER_ADDRESS set "YIMU_SERVER_ADDRESS=127.0.0.1"
if not defined YIMU_SERVER_PORT set "YIMU_SERVER_PORT=8080"

set "JAR_PATH=%CD%\target\yimu-aps-0.1.0-SNAPSHOT.jar"
if not exist "%JAR_PATH%" (
  for %%F in ("%CD%\target\yimu-aps-*.jar") do set "JAR_PATH=%%~fF"
)
if not exist "%JAR_PATH%" (
  echo Application jar was not found. Run ops\windows\build.cmd first.
  if not defined YIMU_NO_PAUSE pause
  exit /b 1
)

set "JAVA_CMD="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_CMD=%JAVA_HOME%\bin\java.exe"
if not defined JAVA_CMD (
  where java >nul 2>nul
  if errorlevel 1 (
    echo Java 21 was not found on PATH. Install JDK 21 or configure JAVA_HOME.
    if not defined YIMU_NO_PAUSE pause
    exit /b 1
  )
  set "JAVA_CMD=java"
)

echo Starting Yimu APS on %YIMU_SERVER_ADDRESS%:%YIMU_SERVER_PORT%
echo Keep this window open. Press Ctrl+C to stop the application.
"%JAVA_CMD%" -jar "%JAR_PATH%"
set "EXIT_CODE=%ERRORLEVEL%"
echo.
echo Application stopped with exit code %EXIT_CODE%.
if not defined YIMU_NO_PAUSE pause
exit /b %EXIT_CODE%
