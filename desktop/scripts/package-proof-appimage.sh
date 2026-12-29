#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WT="${WT:-$(cd "$SCRIPT_DIR/../.." && pwd)}"
NOX_WS="${NOX_WS:-$HOME/.local/share/opencode/nox-workspace}"
OUT="${OUT:-$NOX_WS/laboratorios/nox-desktop/marco1-prova}"
APPDIR="$OUT/AppDir"
APPTOOL="${APPTOOL:-$NOX_WS/ferramentas/appimagetool/appimagetool-x86_64.AppImage}"
APPIMAGE="$OUT/Project-Nox-Desktop-Marco1-Proof-x86_64.AppImage"

rm -rf "$APPDIR"
mkdir -p "$APPDIR/usr/bin" "$APPDIR/usr/share/project-nox-desktop/resources" "$APPDIR/usr/share/applications" "$APPDIR/usr/share/icons/hicolor/256x256/apps"

cp -f "$WT/desktop/src-tauri/target/release/project-nox-desktop" "$APPDIR/usr/bin/project-nox-desktop"
cp -a "$WT/desktop/src-tauri/resources/jre" "$APPDIR/usr/share/project-nox-desktop/resources/"
cp -a "$WT/desktop/src-tauri/resources/bridge" "$APPDIR/usr/share/project-nox-desktop/resources/"

cat > "$APPDIR/AppRun" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
SELF_DIR="$(dirname "$(readlink -f "$0")")"
export APPDIR="$SELF_DIR"
exec "$SELF_DIR/usr/bin/project-nox-desktop" "$@"
EOF
chmod +x "$APPDIR/AppRun"

cat > "$APPDIR/project-nox-desktop.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=Project Nox Desktop (Marco 1 Proof)
Exec=project-nox-desktop
Icon=project-nox-desktop
Categories=Utility;
Terminal=false
EOF
cp -f "$APPDIR/project-nox-desktop.desktop" "$APPDIR/usr/share/applications/"

# Use PNG icon so appimagetool emits zero .DirIcon warnings
cp -f "$WT/desktop/src-tauri/icons/icon.png" "$APPDIR/project-nox-desktop.png"
cp -f "$APPDIR/project-nox-desktop.png" "$APPDIR/usr/share/icons/hicolor/256x256/apps/project-nox-desktop.png"
cp -f "$APPDIR/project-nox-desktop.png" "$APPDIR/.DirIcon"

# NO_STRIP=true avoids Arch ELF .relr.dyn stripping issues inside appimagetool
ARCH=x86_64 NO_STRIP=true "$APPTOOL" "$APPDIR" "$APPIMAGE"
chmod +x "$APPIMAGE"
sha256sum "$APPIMAGE" | tee "$APPIMAGE.sha256"
ls -lh "$APPIMAGE"
