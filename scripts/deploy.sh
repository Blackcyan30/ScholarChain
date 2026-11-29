#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if [[ "${1:-}" == "--teardown-window" ]]; then
  shift
  exec bash "$script_dir/teardown-window.sh" retire "$@"
fi
exec python3 -I -B "$script_dir/lib/phase12_ops.py" deploy "$@"
