@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Akkord Windows Build

if not exist "%~dp0gradlew.bat" (
    echo ERROR: gradlew.bat not found.
    pause
    exit /b 1
)

echo Building portable Windows app...
call "%~dp0gradlew.bat" createDistributable --console=plain
if errorlevel 1 (
    echo Build failed.
    pause
    exit /b 1
)

if exist "%~dp0dist\Akkord" rmdir /s /q "%~dp0dist\Akkord"
if not exist "%~dp0dist" mkdir "%~dp0dist"
robocopy "%~dp0build\compose\binaries\main\app\Akkord" "%~dp0dist\Akkord" /E >nul
if errorlevel 2 (
    echo Copy failed.
    pause
    exit /b 1
)

echo.
echo Ready:
echo   dist\Akkord\Akkord.exe
echo.
pause
