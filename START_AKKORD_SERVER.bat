@echo off
setlocal
cd /d "%~dp0"
where py >nul 2>nul
if %ERRORLEVEL%==0 (
    py tools\akkord_server.py --host 0.0.0.0 --port 8787
) else (
    python tools\akkord_server.py --host 0.0.0.0 --port 8787
)
pause
