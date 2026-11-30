#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
case "${1:-}" in
  --offline)
    shift
    # shellcheck disable=SC1091
    . "$script_dir/../toolchain/env.sh"
    exec python3 -I -B "$script_dir/lib/release_smoke.py" "$@"
    ;;
  --query)
    # After the verified Neptune load: POST /v1/query graph-only, then GET /v1/evidence/{id}.
    shift
    exec python3 -I -B "$script_dir/lib/phase12_ops.py" query-smoke "$@"
    ;;
  --help|-h)
    printf '%s\n' 'Use --offline --help for local packaged collaboration smoke,' \
      '--query --help for the deployed evidence query smoke after the Neptune load.'
    ;;
esac
exec python3 -I -B "$script_dir/lib/phase12_ops.py" smoke "$@"
