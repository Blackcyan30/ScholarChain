#!/usr/bin/env bash
# Idempotent user-space installer for the pinned toolchain (see LEDGER.md).
# No sudo, no system package manager; writes only under $HOME.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck disable=SC1091
. "$here/versions.env"

tools="${SCHOLARCHAIN_TOOLS:-$HOME/.local/share/scholarchain-tools}"
bin="$HOME/.local/bin"
mkdir -p "$tools" "$bin"
tmp="$(mktemp -d "$tools/.tmp.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
failures=0

fetch() { # url dest sha256
  curl -fsSL --retry 3 "$1" -o "$2"
  echo "$3  $2" | sha256sum -c --status \
    || { echo "checksum mismatch for $1" >&2; exit 1; }
  echo "    sha256 ok: $3"
}

echo "==> JDK Corretto $JDK_VERSION"
jdk_dir="$tools/jdk-$JDK_VERSION"
if [ -x "$jdk_dir/bin/java" ] && "$jdk_dir/bin/java" -version 2>&1 | grep -q "\"17\."; then
  echo "    already installed, skipping"
else
  fetch "$JDK_URL" "$tmp/jdk.tgz" "$JDK_SHA256"
  mkdir "$tmp/jdk"
  tar -xzf "$tmp/jdk.tgz" -C "$tmp/jdk" --strip-components=1
  rm -rf "$jdk_dir"
  mv "$tmp/jdk" "$jdk_dir"
fi

echo "==> sbt launcher $SBT_VERSION"
sbt_dir="$tools/sbt-$SBT_VERSION"
if [ -x "$sbt_dir/bin/sbt" ]; then
  echo "    already installed, skipping"
else
  fetch "$SBT_URL" "$tmp/sbt.tgz" "$SBT_SHA256"
  mkdir "$tmp/sbt"
  tar -xzf "$tmp/sbt.tgz" -C "$tmp/sbt" --strip-components=1
  rm -rf "$sbt_dir"
  mv "$tmp/sbt" "$sbt_dir"
fi
ln -sfn "$sbt_dir/bin/sbt" "$bin/sbt"

echo "==> scalafmt CLI $SCALAFMT_VERSION"
sf="$tools/scalafmt-$SCALAFMT_VERSION"
if [ -x "$sf" ] && "$sf" --version 2>&1 | grep -q "$SCALAFMT_VERSION"; then
  echo "    already installed, skipping"
else
  fetch "$SCALAFMT_URL" "$tmp/scalafmt" "$SCALAFMT_SHA256"
  chmod +x "$tmp/scalafmt"
  mv "$tmp/scalafmt" "$sf"
fi
ln -sfn "$sf" "$bin/scalafmt"

echo "==> verify-only tools (pre-installed in phase 1, never reinstalled)"
check() { # name expected observed
  if printf '%s' "$3" | grep -qF "$2"; then
    echo "    ok       $1 $2"
  else
    echo "    MISMATCH $1 expected $2, observed: $3" >&2
    failures=$((failures + 1))
  fi
}
obs() { "$@" 2>&1 | head -n 2 | tr '\n' ' ' || true; }
check uv "$UV_VERSION" "$(obs "$bin/uv" --version)"
check uvx "$UV_VERSION" "$(obs "$bin/uvx" --version)"
check terraform-mcp-server "$TERRAFORM_MCP_SERVER_VERSION" \
  "$("$bin/terraform-mcp-server" --version 2>&1 | head -n 3 | tr '\n' ' ' || true)"
check aws-cli "$AWS_CLI_VERSION" "$(obs "$bin/aws" --version)"
check claude "$CLAUDE_CODE_VERSION" "$(obs "$bin/claude" --version)"
check codex "$CODEX_VERSION" "$(obs "$bin/codex" --version)"

echo "==> terraform: deferred to phase 12, not installed here"

echo "==> installed versions"
JAVA_HOME="$jdk_dir" "$jdk_dir/bin/java" -version 2>&1 | head -n 1 | sed 's/^/    /'
JAVA_HOME="$jdk_dir" PATH="$jdk_dir/bin:$PATH" "$sbt_dir/bin/sbt" --script-version 2>&1 | tail -n 1 | sed 's/^/    sbt /'
"$sf" --version | sed 's/^/    /'

if [ "$failures" -gt 0 ]; then
  echo "==> $failures verify-only mismatch(es)" >&2
  exit 1
fi
echo "==> done; run: source toolchain/env.sh"
