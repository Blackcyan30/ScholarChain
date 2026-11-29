#!/usr/bin/env bash
set -euo pipefail

# Human-only. Use the reviewed course retirement plan and verified evidence.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -E -s -B "$script_dir/lib/course_cleanup_cli.py" "$@"
