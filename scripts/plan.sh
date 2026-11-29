#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if [[ "${1:-}" == "--window-retirement" ]]; then
  shift
  exec bash "$script_dir/teardown-window.sh" plan "$@"
fi
if [[ "${1:-}" == "--cleanup" ]]; then
  # Delete-only course cleanup plan for the human-run cleanup step (see --cleanup --help).
  shift
  exec python3 -E -s -B "$script_dir/lib/course_cleanup_plan.py" "$@"
fi
exec python3 -I -B "$script_dir/lib/phase12_ops.py" plan "$@"
