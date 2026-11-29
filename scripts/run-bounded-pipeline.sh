#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if [[ "${1:-}" == "--stage" ]]; then
  shift
  exec python3 -I -B "$script_dir/lib/phase12_ops.py" stage "$@"
fi
exec python3 -I -B "$script_dir/lib/phase12_ops.py" pipeline "$@"
