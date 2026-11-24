#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec uv run --no-project --no-python-downloads --with 'Pillow==12.2.0' \
  python3 -E -s -B "$script_dir/lib/dashboard_capture.py" "$@"
