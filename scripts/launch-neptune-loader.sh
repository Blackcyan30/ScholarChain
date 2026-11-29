#!/usr/bin/env bash
set -euo pipefail

# G1 (P14-T2): one-shot private Neptune loader launch for a signed course window.
# Start it before the window watcher (deploy.sh --teardown-window); see --help.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I -B -c '
import sys

sys.path.insert(0, sys.argv[1])
from neptune_loader_launch import main

raise SystemExit(main(sys.argv[2:]))
' "$script_dir/lib" "$@"
