@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Akkord Launcher

if exist "%~dp0dist\Akkord\Akkord.exe" (
    echo Starting Akkord portable...
    start "" "%~dp0dist\Akkord\Akkord.exe"
    exit /b 0
)

if not exist "%~dp0gradlew.bat" (
    echo ERROR: gradlew.bat was not found.
    echo Extract the complete source archive first.
    pause
    exit /b 1
)

where java >nul 2>nul
if errorlevel 1 (
    echo ERROR: Java was not found. Install JDK 17 or newer.
    pause
    exit /b 1
)

echo Starting Akkord from source...
echo The first build needs an internet connection to download Gradle and dependencies.
echo.
call "%~dp0gradlew.bat" --no-daemon run
set "APP_EXIT_CODE=%ERRORLEVEL%"

if not "%APP_EXIT_CODE%"=="0" (
    echo.
    echo Akkord could not be built or started. Read the Gradle error above.
    pause
)

exit /b %APP_EXIT_CODE%
