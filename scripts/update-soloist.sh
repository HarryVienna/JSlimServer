#!/usr/bin/env bash
# Downloads the latest Spotify Soloist binary for this Linux architecture,
# verifies it with --version and atomically replaces <target-dir>/soloist.
#
# Usage: update-soloist.sh [target-dir]
#   target-dir defaults to the directory containing this script.
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "$0")" && pwd)"
TARGET_DIR="${1:-$SCRIPT_DIR}"

case "$(uname -m)" in
  aarch64|arm64) ARCH="arm64" ;;
  x86_64|amd64)  ARCH="x86_64" ;;
  armv7l|armv6l) ARCH="arm32" ;;
  *)
    echo "Unsupported architecture: $(uname -m)" >&2
    exit 1
    ;;
esac

URL="https://soloist-builds.spotifycdn.com/soloist_release_${ARCH}.tar.gz"
TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/soloist-update.XXXXXX")"
STAGED="$TARGET_DIR/.soloist.new.$$"
trap 'rm -rf "$TMP_DIR" "$STAGED"' EXIT

curl --fail --silent --show-error --location \
  --connect-timeout 15 --max-time 90 \
  -o "$TMP_DIR/soloist.tar.gz" "$URL"

tar -xzf "$TMP_DIR/soloist.tar.gz" -C "$TMP_DIR"

if [ ! -f "$TMP_DIR/soloist" ]; then
  echo "Downloaded archive did not contain 'soloist' binary" >&2
  exit 1
fi

mkdir -p "$TARGET_DIR"
cp "$TMP_DIR/soloist" "$STAGED"
chmod 755 "$STAGED"

VERSION="$("$STAGED" --version)"
mv -f "$STAGED" "$TARGET_DIR/soloist"

echo "$VERSION"
