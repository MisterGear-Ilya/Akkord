@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Akkord MSI Build

if not exist "%~dp0gradlew.bat" (
    echo ERROR: gradlew.bat not found.
    pause
    exit /b 1
)

echo Building portable Windows app...
call "%~dp0gradlew.bat" createDistributable --console=plain
if errorlevel 1 (
    echo Portable build failed.
    pause
    exit /b 1
)

echo Building Windows installer...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\build_windows_msi.ps1"
if errorlevel 1 (
    echo MSI build failed.
    pause
    exit /b 1
)

echo.
echo Installer: dist\Akkord-6.8.0.msi
echo.
pause
