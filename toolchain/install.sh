#!/usr/bin/env bash
# Idempotent user-space installer for the pinned toolchain (see LEDGER.md).
# No sudo, no system package manager; writes only under $HOME.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck disable=SC1091
. "$here/versions.env"

case "$(uname -s)-$(uname -m)" in
  Linux-x86_64) plat=LINUX_X64 ;;
  Darwin-arm64) plat=DARWIN_ARM64 ;;
  *) echo "unsupported platform $(uname -s)-$(uname -m); need linux-x64 or darwin-arm64" >&2
     exit 1 ;;
esac
pv() { local n="${1}_${plat}"; printf '%s' "${!n:-}"; } # per-platform variable value
echo "==> platform $plat"
if command -v sha256sum >/dev/null 2>&1; then sha_cmd=(sha256sum)
else sha_cmd=(shasum -a 256); fi

tools="${SCHOLARCHAIN_TOOLS:-$HOME/.local/share/scholarchain-tools}"
bin="$HOME/.local/bin"
mkdir -p "$tools" "$bin"
tmp="$(mktemp -d "$tools/.tmp.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
failures=0
PATH="$bin:$PATH" # verify-only tools resolve from ~/.local/bin first, then PATH

fetch() { # url dest sha256
  [ -n "$1" ] && [ -n "$3" ] || { echo "no pinned download for $plat" >&2; exit 1; }
  curl -fsSL --retry 3 "$1" -o "$2"
  echo "$3  $2" | "${sha_cmd[@]}" -c --status \
    || { echo "checksum mismatch for $1" >&2; exit 1; }
  echo "    sha256 ok: $3"
}

echo "==> JDK Corretto $JDK_VERSION"
jdk_dir="$tools/jdk-$JDK_VERSION"
jdk_home="$jdk_dir"
[ "$plat" = DARWIN_ARM64 ] && jdk_home="$jdk_dir/Contents/Home"
if [ -x "$jdk_home/bin/java" ] && "$jdk_home/bin/java" -version 2>&1 | grep -q "\"17\."; then
  echo "    already installed, skipping"
else
  fetch "$(pv JDK_URL)" "$tmp/jdk.tgz" "$(pv JDK_SHA256)"
  mkdir "$tmp/jdk"
  # Linux tarball: jdk dir with bin/ at top; macOS tarball: same top dir with Contents/Home.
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
  case "$plat" in
    DARWIN_ARM64)
      fetch "$(pv SCALAFMT_URL)" "$tmp/scalafmt.zip" "$(pv SCALAFMT_SHA256)"
      mkdir "$tmp/sfx"
      unzip -q "$tmp/scalafmt.zip" -d "$tmp/sfx"
      mv "$tmp/sfx/scalafmt" "$tmp/scalafmt" ;;
    *) fetch "$(pv SCALAFMT_URL)" "$tmp/scalafmt" "$(pv SCALAFMT_SHA256)" ;;
  esac
  chmod +x "$tmp/scalafmt"
  mv "$tmp/scalafmt" "$sf"
fi
ln -sfn "$sf" "$bin/scalafmt"

echo "==> terraform-mcp-server $TERRAFORM_MCP_SERVER_VERSION"
tmcp="$bin/terraform-mcp-server"
if [ "$plat" = DARWIN_ARM64 ]; then
  if [ -x "$tmcp" ] && "$tmcp" --version 2>&1 | grep -qF "$TERRAFORM_MCP_SERVER_VERSION"; then
    echo "    already installed, skipping"
  else
    fetch "$(pv TERRAFORM_MCP_SERVER_URL)" "$tmp/tmcp.zip" "$(pv TERRAFORM_MCP_SERVER_SHA256)"
    mkdir "$tmp/tmcp"
    unzip -q "$tmp/tmcp.zip" -d "$tmp/tmcp"
    chmod +x "$tmp/tmcp/terraform-mcp-server"
    mv "$tmp/tmcp/terraform-mcp-server" "$tmcp"
  fi
else
  echo "    linux-x64: pre-installed in phase 1, verified below"
fi

echo "==> verify-only tools (pre-installed in phase 1, never reinstalled)"
check() { # name expected observed
  if printf '%s' "$3" | grep -qF "$2"; then
    echo "    ok       $1 $2"
  else
    if [ "$plat" = DARWIN_ARM64 ] && [ "$1" != terraform-mcp-server ]; then
      # macOS copies come from the user's own installs (brew, vendor installers).
      echo "    DRIFT    $1 expected $2, observed: $3 (warning only on macOS)" >&2
    else
      echo "    MISMATCH $1 expected $2, observed: $3" >&2
      failures=$((failures + 1))
    fi
  fi
}
obs() { "$@" 2>&1 | head -n 2 | tr '\n' ' ' || true; }
check uv "$UV_VERSION" "$(obs uv --version)"
check uvx "$UV_VERSION" "$(obs uvx --version)"
check terraform-mcp-server "$TERRAFORM_MCP_SERVER_VERSION" \
  "$("$tmcp" --version 2>&1 | head -n 3 | tr '\n' ' ' || true)"
check aws-cli "$AWS_CLI_VERSION" "$(obs aws --version)"
check claude "$CLAUDE_CODE_VERSION" "$(obs claude --version)"
check codex "$CODEX_VERSION" "$(obs codex --version)"

echo "==> terraform: deferred to phase 12, not installed here"

echo "==> installed versions"
JAVA_HOME="$jdk_home" "$jdk_home/bin/java" -version 2>&1 | head -n 1 | sed 's/^/    /'
JAVA_HOME="$jdk_home" PATH="$jdk_home/bin:$PATH" "$sbt_dir/bin/sbt" --script-version 2>&1 | tail -n 1 | sed 's/^/    sbt /'
"$sf" --version | sed 's/^/    /'

if [ "$failures" -gt 0 ]; then
  echo "==> $failures verify-only mismatch(es)" >&2
  exit 1
fi
echo "==> done; run: source toolchain/env.sh"
