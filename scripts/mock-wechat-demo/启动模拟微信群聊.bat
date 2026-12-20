@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

if exist "%~dp0..\..\services\api\.venv\Scripts\pythonw.exe" (
    start "" "%~dp0..\..\services\api\.venv\Scripts\pythonw.exe" "%~dp0mock_wechat_chat.py"
    exit /b 0
)

if exist "%~dp0..\..\services\api\.venv\Scripts\python.exe" (
    "%~dp0..\..\services\api\.venv\Scripts\python.exe" "%~dp0mock_wechat_chat.py"
    exit /b %errorlevel%
)

where pythonw >nul 2>nul
if %errorlevel%==0 (
    start "" pythonw "%~dp0mock_wechat_chat.py"
    exit /b 0
)

where python >nul 2>nul
if %errorlevel%==0 (
    python "%~dp0mock_wechat_chat.py"
    exit /b %errorlevel%
)

where py >nul 2>nul
if %errorlevel%==0 (
    py -3 "%~dp0mock_wechat_chat.py"
    exit /b %errorlevel%
)

echo 未找到可用的 Python（已检查仓库 services\api\.venv 与系统 PATH）。
echo 请先安装 Python 3.12+，或在 services\api 下执行 uv sync --locked 后重试。
pause
