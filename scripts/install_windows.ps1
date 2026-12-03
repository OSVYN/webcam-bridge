<#
    WiCam desktop installer (Windows PowerShell).
    Creates a virtual environment under windows\.venv and installs dependencies.

    Usage (from the repo root or anywhere):
        powershell -ExecutionPolicy Bypass -File scripts\install_windows.ps1
#>
$ErrorActionPreference = "Stop"

# Resolve the windows/ directory relative to this script.
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$windowsDir = Join-Path (Split-Path -Parent $scriptDir) "windows"

Write-Host "WiCam desktop installer" -ForegroundColor Cyan
Write-Host "Target: $windowsDir"

# Find a suitable Python (3.11+).
function Find-Python {
    foreach ($cmd in @("py -3.11", "py -3.12", "py -3.13", "py -3", "python")) {
        $parts = $cmd.Split(" ")
        try {
            & $parts[0] $parts[1..($parts.Length-1)] --version 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) { return $cmd }
        } catch { }
    }
    throw "Python 3.11+ not found. Install it from https://www.python.org/downloads/ and retry."
}

$python = Find-Python
Write-Host "Using Python launcher: $python"

Push-Location $windowsDir
try {
    $venv = Join-Path $windowsDir ".venv"
    if (-not (Test-Path $venv)) {
        Write-Host "Creating virtual environment..."
        $p = $python.Split(" ")
        & $p[0] $p[1..($p.Length-1)] -m venv .venv
    }
    $pip = Join-Path $venv "Scripts\python.exe"
    Write-Host "Upgrading pip..."
    & $pip -m pip install --upgrade pip
    Write-Host "Installing dependencies (this downloads PySide6 and PyAV)..."
    & $pip -m pip install -r requirements.txt
    Write-Host ""
    Write-Host "Done. Launch with scripts\run_windows.bat (or: .venv\Scripts\activate; python -m wicam)" -ForegroundColor Green
    Write-Host "For the virtual-camera feature, install OBS Studio and 'Start Virtual Camera' once." -ForegroundColor Yellow
}
finally {
    Pop-Location
}
