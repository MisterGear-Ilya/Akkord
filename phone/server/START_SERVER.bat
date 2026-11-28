@echo off
setlocal
cd /d "%~dp0"
if not exist "AkkordServer.exe" (
    echo AkkordServer.exe not found.
    pause
    exit /b 1
)
echo.
echo ============================================
echo   Akkord Server
echo ============================================
echo.
echo Phone and PC must be on the same Wi-Fi.
echo The server will print the phone URL below.
echo.
"AkkordServer.exe" --host 0.0.0.0 --port 8787
echo.
echo Server stopped.
pause
