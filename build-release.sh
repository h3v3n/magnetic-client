#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLIENT_DIR="$ROOT_DIR/client"
LAUNCHER_DIR="$ROOT_DIR/launcher"
EMBEDDED_DIR="$LAUNCHER_DIR/src-tauri/embedded"
RESOURCE_DIR="$LAUNCHER_DIR/src-tauri/resources"
DIST_DIR="$ROOT_DIR/dist"
DESKTOP_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICON_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor/scalable/apps"

if [ -z "${JAVA_HOME:-}" ] && [ -d "/usr/lib/jvm/openjdk25" ]; then
  export JAVA_HOME="/usr/lib/jvm/openjdk25"
fi

echo "=== [1/4] Building Magnetic Client (Java 25 + Fabric 26.1.2 & 26.3) ==="
cd "$CLIENT_DIR"
./gradlew build -PmcVersion=26.1.2 --no-daemon
./gradlew build -PmcVersion=26.3 --no-daemon

echo "=== [2/4] Embedding magnetic-reworked-*.jar into Tauri resources ==="
JAR_26_1_2="$CLIENT_DIR/build/libs/magnetic-reworked-26.1.2.jar"
JAR_26_3="$CLIENT_DIR/build/libs/magnetic-reworked-26.3.jar"

if [ ! -f "$JAR_26_1_2" ] || [ ! -f "$JAR_26_3" ]; then
  echo "Error: compiled client JARs not found in $CLIENT_DIR/build/libs/" >&2
  exit 1
fi

mkdir -p "$EMBEDDED_DIR" "$RESOURCE_DIR"
cp -f "$JAR_26_1_2" "$EMBEDDED_DIR/magnetic-reworked.jar"
cp -f "$JAR_26_1_2" "$EMBEDDED_DIR/magnetic-reworked-26.1.2.jar"
cp -f "$JAR_26_3" "$EMBEDDED_DIR/magnetic-reworked-26.3.jar"
cp -f "$JAR_26_1_2" "$RESOURCE_DIR/magnetic-reworked.jar"
cp -f "$JAR_26_1_2" "$RESOURCE_DIR/magnetic-reworked-26.1.2.jar"
cp -f "$JAR_26_3" "$RESOURCE_DIR/magnetic-reworked-26.3.jar"
echo "Embedded: $EMBEDDED_DIR/magnetic-reworked-26.1.2.jar and magnetic-reworked-26.3.jar"

echo "=== [3/4] Building Tauri release bundle (Frontend + Rust + AppImage) ==="
cd "$LAUNCHER_DIR"
npm run build
if ! npx tauri build --bundles appimage; then
  echo "Warning: AppImage bundle failed, building standalone release binary..."
  npx tauri build --no-bundle
fi

echo "=== [4/4] Copying release artifacts to $DIST_DIR ==="
mkdir -p "$DIST_DIR" "$DESKTOP_DIR" "$ICON_DIR"

BIN_SRC="$LAUNCHER_DIR/src-tauri/target/release/magnetic-launcher"
if [ ! -f "$BIN_SRC" ]; then
  echo "Error: release binary not found at $BIN_SRC" >&2
  exit 1
fi

cp -f "$BIN_SRC" "$DIST_DIR/magnetic-launcher"
chmod +x "$DIST_DIR/magnetic-launcher"

APPIMAGE_FOUND=0
for appimg in "$LAUNCHER_DIR"/src-tauri/target/release/bundle/appimage/*.AppImage; do
  [ -e "$appimg" ] || continue
  cp -f "$appimg" "$DIST_DIR/"
  chmod +x "$DIST_DIR/$(basename "$appimg")"
  APPIMAGE_FOUND=1
done

cp -f "$LAUNCHER_DIR/src/assets/magnetic-logo.svg" "$DIST_DIR/magnetic-launcher.svg"
cp -f "$LAUNCHER_DIR/src/assets/magnetic-logo.svg" "$ICON_DIR/magnetic-launcher.svg"

cat > "$DESKTOP_DIR/magnetic-launcher.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Magnetic Launcher
Comment=Magnetic Reworked Launcher & Client (Minecraft 26.1.2 & 26.3 Fabric)
Exec=$DIST_DIR/magnetic-launcher
Icon=$ICON_DIR/magnetic-launcher.svg
Terminal=false
Categories=Game;
StartupWMClass=magnetic-launcher
EOF
chmod +x "$DESKTOP_DIR/magnetic-launcher.desktop"

echo "=== Done! ==="
ls -lh "$DIST_DIR"
if [ "$APPIMAGE_FOUND" -eq 0 ]; then
  echo "Note: built native binary at $DIST_DIR/magnetic-launcher (without .AppImage)."
fi
echo "Desktop entry: $DESKTOP_DIR/magnetic-launcher.desktop"
