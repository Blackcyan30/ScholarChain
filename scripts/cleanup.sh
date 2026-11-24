#!/usr/bin/env bash
set -euo pipefail

# Human-only. Inventory and approval for the saved course destroy plan are required.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I -B "$script_dir/lib/phase12_ops.py" cleanup "$@"
