#!/usr/bin/env bash
set -euo pipefail

# P15-T1 (gap 3): start the signed bounded corpus fetch job once and verify the subset it wrote
# straight into the raw bucket. Run only after the phase-15 human gate signs it; see --help.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I -B "$script_dir/lib/corpus_fetch.py" "$@"
