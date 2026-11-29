#!/usr/bin/env bash
set -euo pipefail

# Human-only. Use the reviewed course retirement plan and verified evidence.
# Run `cleanup.sh --help` for the --confirm value and the human-gate fields;
# First make the delete-only plan with `plan.sh --cleanup`, then use
# `cleanup.sh --inventory --out <dir>` as the read-only step (never applies).
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -E -s -B "$script_dir/lib/course_cleanup_cli.py" "$@"
