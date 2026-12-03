@echo off
REM Launch the WiCam desktop app using the project virtual environment.
setlocal
set "SCRIPT_DIR=%~dp0"
set "WINDOWS_DIR=%SCRIPT_DIR%..\windows"

if not exist "%WINDOWS_DIR%\.venv\Scripts\python.exe" (
    echo Virtual environment not found.
    echo Run scripts\install_windows.ps1 first:
    echo     powershell -ExecutionPolicy Bypass -File "%SCRIPT_DIR%install_windows.ps1"
    exit /b 1
)

pushd "%WINDOWS_DIR%"
".venv\Scripts\python.exe" -m wicam
set "RC=%ERRORLEVEL%"
popd
endlocal & exit /b %RC%
