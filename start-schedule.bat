@echo off
chcp 65001 >nul
cd /d "%~dp0"

set "JAVA_CMD=java"
if exist "%~dp0..\java-tools\jdk-21\bin\java.exe" (
    set "JAVA_CMD=%~dp0..\java-tools\jdk-21\bin\java.exe"
)

if not exist "target\yimu-aps-0.1.0-SNAPSHOT.jar" (
    echo [ERROR] 尚未生成可执行 jar。
    echo 请先安装 JDK 21 和 Maven，并执行：mvn -DskipTests package
    pause
    exit /b 1
)

echo Starting Yimu APS...
echo Open http://127.0.0.1:8081/schedule.html
"%JAVA_CMD%" -jar "target\yimu-aps-0.1.0-SNAPSHOT.jar"

if errorlevel 1 (
    echo.
    echo Startup failed. Check MySQL and config/application-local.yml.
    pause
)
