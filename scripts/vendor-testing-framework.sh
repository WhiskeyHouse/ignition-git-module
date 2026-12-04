#!/usr/bin/env bash
# Vendor ignition-cli's `testing` Jython framework into the gateway module.
#
#   scripts/vendor-testing-framework.sh --release <ignition-cli tag>
#       Download ign-testing-framework-*.{zip,json} from that
#       TheThoughtagen/ignition-cli GitHub release (the release is tagged
#       with the CLI's version, not the framework's).
#   scripts/vendor-testing-framework.sh --checkout <ignition-cli dir>
#       Package the framework from a local ignition-cli checkout (before a
#       release exists). Needs cargo and jq.
#
# The vendored files are never edited by hand: FrameworkBundleTest checks
# that they hash to framework.json's framework_hash.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET="$REPO_ROOT/git-gateway/src/main/resources/com/axone_io/ignition/git/testing/framework"
CLI_REPO="TheThoughtagen/ignition-cli"

usage() {
    sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'
    exit 2
}

[ $# -eq 2 ] || usage
MODE="$1"
ARG="$2"

if [ -d "$TARGET" ] && [ -n "$(git -C "$REPO_ROOT" status --porcelain -- "$TARGET")" ]; then
    echo "error: $TARGET has uncommitted changes; commit or discard them first" >&2
    exit 1
fi

WORK="$(mktemp -d)"
trap '/bin/rm -rf "$WORK"' EXIT

case "$MODE" in
    --release)
        gh release download "$ARG" --repo "$CLI_REPO" \
            --pattern "ign-testing-framework-*.zip" \
            --pattern "ign-testing-framework-*.json" \
            --dir "$WORK"
        ;;
    --checkout)
        CLI_DIR="$(cd "$ARG" && pwd)"
        (cd "$CLI_DIR" && cargo run -q -p ignition-cli -- --json testing framework-info) \
            | jq '.data' > "$WORK/info.json"
        VERSION="$(jq -r '.framework_version' "$WORK/info.json")"
        mv "$WORK/info.json" "$WORK/ign-testing-framework-$VERSION.json"
        (cd "$CLI_DIR/crates/ignition-core/webdev/testing/ignition/script-python/resources" \
            && zip -q -X -r "$WORK/ign-testing-framework-$VERSION.zip" testing)
        ;;
    *)
        usage
        ;;
esac

ZIP="$(ls "$WORK"/ign-testing-framework-*.zip)"
JSON="$(ls "$WORK"/ign-testing-framework-*.json)"

/bin/rm -rf "$TARGET"
mkdir -p "$TARGET"
unzip -q "$ZIP" -d "$TARGET"
cp "$JSON" "$TARGET/framework.json"

echo "Vendored framework $(jq -r '.framework_version' "$TARGET/framework.json") into $TARGET"
echo "Files: $(jq -r '.files | length' "$TARGET/framework.json")"
