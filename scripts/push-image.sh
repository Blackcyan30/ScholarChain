#!/usr/bin/env bash
set -euo pipefail

# G2 (P14-T2): push the packaged runtime image to ECR under its release Git SHA and
# record the registry digest for plan.sh --image-digest. Run scripts/package.sh first.
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 -I -B -c '
import sys

sys.path.insert(0, sys.argv[1])
from image_push import main

raise SystemExit(main(sys.argv[2:]))
' "$script_dir/lib" "$@"
