#!/usr/bin/env bash
# Developer setup for the WiCam desktop app (Linux/macOS).
# Creates windows/.venv and installs runtime + dev dependencies, then runs tests.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WINDOWS_DIR="$(cd "$SCRIPT_DIR/../windows" && pwd)"

cd "$WINDOWS_DIR"

PY="${PYTHON:-python3}"
echo "Using interpreter: $($PY --version)"

if [ ! -d .venv ]; then
  echo "Creating virtual environment..."
  "$PY" -m venv .venv
fi

# shellcheck disable=SC1091
. .venv/bin/activate
python -m pip install --upgrade pip >/dev/null
echo "Installing dev dependencies..."
pip install -r requirements-dev.txt

echo "Running tests..."
python -m pytest -q

echo
echo "Setup complete. Run the app with:  (cd $WINDOWS_DIR && . .venv/bin/activate && python -m wicam)"
echo "Note: on Linux PySide6 needs system GL libs, e.g.:"
echo "  sudo apt-get install -y libegl1 libgl1 libxkbcommon0 libglib2.0-0 fontconfig"
