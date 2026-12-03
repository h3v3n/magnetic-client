#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLIENT_DIR="$ROOT_DIR/client"
LAUNCHER_DIR="$ROOT_DIR/launcher"
EMBEDDED_DIR="$LAUNCHER_DIR/src-tauri/embedded"
RESOURCE_DIR="$LAUNCHER_DIR/src-tauri/resources"

if [ -z "${JAVA_HOME:-}" ] && [ -d "/usr/lib/jvm/openjdk25" ]; then
  export JAVA_HOME="/usr/lib/jvm/openjdk25"
fi

echo "=== [1/3] Building Magnetic Client JARs (Java 25 + Fabric 26.1.2 & 26.3) ==="
cd "$CLIENT_DIR"
./gradlew build -PmcVersion=26.1.2 --no-daemon
./gradlew build -PmcVersion=26.3 --no-daemon

echo "=== [2/3] Syncing client .jar artifacts into Tauri embedded & resources ==="
JAR_26_1_2="$CLIENT_DIR/build/libs/magnetic-reworked-26.1.2.jar"
JAR_26_3="$CLIENT_DIR/build/libs/magnetic-reworked-26.3.jar"

if [ ! -f "$JAR_26_1_2" ] || [ ! -f "$JAR_26_3" ]; then
  echo "Error: expected client JARs not found in $CLIENT_DIR/build/libs/" >&2
  exit 1
fi

mkdir -p "$EMBEDDED_DIR" "$RESOURCE_DIR"
cp -f "$JAR_26_1_2" "$EMBEDDED_DIR/magnetic-reworked-26.1.2.jar"
cp -f "$JAR_26_3" "$EMBEDDED_DIR/magnetic-reworked-26.3.jar"
cp -f "$JAR_26_1_2" "$EMBEDDED_DIR/magnetic-reworked.jar"
cp -f "$JAR_26_1_2" "$RESOURCE_DIR/magnetic-reworked-26.1.2.jar"
cp -f "$JAR_26_3" "$RESOURCE_DIR/magnetic-reworked-26.3.jar"
cp -f "$JAR_26_1_2" "$RESOURCE_DIR/magnetic-reworked.jar"

echo "=== [3/3] Building Magnetic Launcher release (TS + Rust + Tauri) ==="
cd "$LAUNCHER_DIR"
npm run build
npx tauri build --no-bundle

echo "=== Done! Magnetic Client (26.1.2 & 26.3) and Launcher built successfully. ==="
