#!/usr/bin/env bash
set -euo pipefail
# Helper script: creates a minimal desktop/src-tauri/resources/jre using jlink once nox-ext-bridge.jar is built.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WT="${WT:-$(cd "$SCRIPT_DIR/../.." && pwd)}"
JAR="$WT/desktop/jvm-bridge/build/libs/nox-ext-bridge.jar"
RES_DIR="$WT/desktop/src-tauri/resources"
mkdir -p "$RES_DIR/bridge"
cp -f "$JAR" "$RES_DIR/bridge/nox-ext-bridge.jar"

echo "=== Running jdeps ==="
MODULES=$(jdeps --ignore-missing-deps --multi-release 21 --print-module-deps "$JAR" || true)
echo "jdeps detected: $MODULES"
# Add jdk.crypto.ec for TLS/ECDH and java.naming/java.sql/java.xml/java.logging safely if needed
FINAL_MODS="java.base,java.logging,java.net.http,java.xml,java.naming,java.desktop,jdk.crypto.ec,jdk.unsupported,jdk.zipfs"
if [ -n "$MODULES" ]; then
  FINAL_MODS="$MODULES,jdk.crypto.ec,jdk.unsupported,jdk.zipfs"
fi
echo "jlink modules: $FINAL_MODS"
rm -rf "$RES_DIR/jre"
jlink \
  --strip-debug \
  --no-man-pages \
  --no-header-files \
  --compress=zip-6 \
  --add-modules "$FINAL_MODS" \
  --output "$RES_DIR/jre"
du -sh "$RES_DIR/jre" "$RES_DIR/bridge/nox-ext-bridge.jar"
echo "$FINAL_MODS" > "$RES_DIR/jre-modules.txt"
