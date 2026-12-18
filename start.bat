@echo off
chcp 65001 >nul
cd /d "%~dp0"
if exist ".venv\Scripts\python.exe" (
    set "PYTHON=.venv\Scripts\python.exe"
) else (
    set "PYTHON=python"
)
echo Starting Yimu scheduling system...
"%PYTHON%" -m streamlit run app.py
if errorlevel 1 (
    echo.
    echo Startup failed. Try: python -m pip install -r requirements.txt
    pause
)
