#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I -B -c '
import sys

sys.path.insert(0, sys.argv[1])
from window_teardown import main

raise SystemExit(main(sys.argv[2:]))
' "$script_dir/lib" "$@"
