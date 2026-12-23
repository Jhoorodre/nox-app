#!/usr/bin/env bash
set -euo pipefail
NOX_WS="/home/awerkori/.local/share/opencode/nox-workspace"
WT="$NOX_WS/laboratorios/nox-desktop-worktree"
OUT="$NOX_WS/laboratorios/nox-desktop/marco1-prova"
APPDIR="$OUT/AppDir"
APPTOOL="$NOX_WS/ferramentas/appimagetool/appimagetool-x86_64.AppImage"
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

# Simple valid SVG icon for proof package
cat > "$APPDIR/project-nox-desktop.svg" <<'EOF'
<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256" viewBox="0 0 256 256">
  <rect width="256" height="256" rx="48" fill="#0d0a14"/>
  <circle cx="128" cy="128" r="76" fill="none" stroke="#a855f7" stroke-width="18"/>
  <path d="M96 170V86l64 84V86" fill="none" stroke="#facc15" stroke-width="18" stroke-linecap="round" stroke-linejoin="round"/>
</svg>
EOF
cp -f "$APPDIR/project-nox-desktop.svg" "$APPDIR/.DirIcon"

# NO_STRIP=true avoids Arch ELF .relr.dyn stripping issues inside appimagetool
ARCH=x86_64 NO_STRIP=true "$APPTOOL" "$APPDIR" "$APPIMAGE"
chmod +x "$APPIMAGE"
sha256sum "$APPIMAGE" | tee "$APPIMAGE.sha256"
ls -lh "$APPIMAGE"
