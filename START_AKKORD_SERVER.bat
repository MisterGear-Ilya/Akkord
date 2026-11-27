@echo off
setlocal EnableExtensions
cd /d "%~dp0"

set "EXE=%~dp0dist\AkkordServer.exe"
if exist "%EXE%" goto run_exe

where py >nul 2>nul
if %ERRORLEVEL%==0 (
    echo Запускаю сервер через Python...
    py tools\akkord_server.py --host 0.0.0.0 --port 8787
    goto done
)

where python >nul 2>nul
if %ERRORLEVEL%==0 (
    echo Запускаю сервер через Python...
    python tools\akkord_server.py --host 0.0.0.0 --port 8787
    goto done
)

echo.
echo Python не найден и dist\AkkordServer.exe отсутствует.
echo Установи Python 3 с python.org или запусти готовый AkkordServer.exe.
echo.
pause
exit /b 1

:run_exe
echo Запускаю AkkordServer.exe...
"%EXE%" --host 0.0.0.0 --port 8787
goto done

:done
echo.
echo Сервер остановлен.
pause
