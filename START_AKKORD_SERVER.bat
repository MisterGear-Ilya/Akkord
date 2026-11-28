@echo off
setlocal
cd /d "%~dp0"
echo.
echo ============================================
echo   Akkord Server
echo ============================================
echo.
echo Сервер для телефона теперь встроен в Akkord для компьютера.
echo Он запускается вместе с приложением и умеет отвечать ИИ.
echo.
echo Запускаю Akkord...
echo.
call "%~dp0START_AKKORD.bat"
exit /b %ERRORLEVEL%
