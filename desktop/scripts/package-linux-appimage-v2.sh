#!/usr/bin/env bash
set -euo pipefail
# Packages Project Nox Desktop Linux AppImage v2 WITH baseline x86_64 libmpv.so.2 closure
# (ZERO AVX-512 instructions!) + THIRD_PARTY_LICENSES.txt + embedded JDK 21 jlink runtime.

NOX_WS="/home/awerkori/.local/share/opencode/nox-workspace"
WT="$NOX_WS/laboratorios/nox-desktop-worktree"
OUT="$NOX_WS/laboratorios/nox-desktop/release-linux"
MPV_BUNDLE="$NOX_WS/downloads/libmpv/linux-arch/bundle"
APPDIR="$OUT/AppDir"
APPTOOL="$NOX_WS/ferramentas/appimagetool/appimagetool-x86_64.AppImage"
VERSION_TAG="${1:-0.4.1}"
OUT_NAME="${2:-Project-Nox-${VERSION_TAG}-Preview-x86_64.AppImage}"
APPIMAGE="$OUT/$OUT_NAME"

rm -rf "$APPDIR"
mkdir -p "$APPDIR/usr/bin" \
         "$APPDIR/usr/lib" \
         "$APPDIR/usr/share/project-nox-desktop/resources" \
         "$APPDIR/usr/share/project-nox-desktop/LICENSES" \
         "$APPDIR/usr/share/applications" \
         "$APPDIR/usr/share/icons/hicolor/256x256/apps"

cp -f "$WT/desktop/target/release/project-nox-desktop" "$APPDIR/usr/bin/project-nox-desktop"
cp -a "$WT/desktop/src-tauri/resources/jre" "$APPDIR/usr/share/project-nox-desktop/resources/"
cp -a "$WT/desktop/src-tauri/resources/bridge" "$APPDIR/usr/share/project-nox-desktop/resources/"

# Bundle baseline x86_64 libmpv.so.2 + non-glibc dependency closure if prepared
if [ -d "$MPV_BUNDLE/lib" ]; then
  echo "Bundling baseline x86_64 libmpv.so.2 closure from $MPV_BUNDLE/lib..."
  cp -a "$MPV_BUNDLE/lib/"* "$APPDIR/usr/lib/"
else
  echo "WARNING: $MPV_BUNDLE/lib not found — AppImage will lack bundled libmpv!"
fi

cat > "$APPDIR/usr/share/project-nox-desktop/LICENSES/THIRD_PARTY_LICENSES.txt" <<'LIC'
Project Nox Desktop — Third-Party Software Notices
==================================================

1. Project Nox Desktop (Rust/Svelte/Tauri v2)
   License: MPL-2.0 (see repository LICENSE)

2. Tauri v2, Svelte 5, Boa JS Engine, Rust crates
   Licenses: MIT / Apache-2.0

3. OpenJDK 21 (reduced jlink runtime for extension compatibility)
   License: GPL-2.0 with Classpath Exception (OpenJDK)

4. libmpv (mpv 0.42.0 baseline x86_64) & FFmpeg / libass / shared media libraries
   Licenses: GPL-2.0-or-later AND LGPL-2.1-or-later (per Arch Linux official extra/mpv package)
   Source: https://mpv.io/ | https://ffmpeg.org/ | https://github.com/libass/libass
   Note: Packaged dynamically as shared libraries under usr/lib/ so users may inspect or
   replace them in compliance with LGPL/GPL obligations. A pure -Dgpl=false evaluation is
   documented in Relatorios/RESULTADOS-MPV.md.

5. Official Project Nox artwork and logo
   Copyright Project Nox contributors.
LIC

cat > "$APPDIR/AppRun" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
SELF_DIR="$(dirname "$(readlink -f "$0")")"
export APPDIR="$SELF_DIR"
export LD_LIBRARY_PATH="$SELF_DIR/usr/lib:${LD_LIBRARY_PATH:-}"
exec "$SELF_DIR/usr/bin/project-nox-desktop" "$@"
EOF
chmod +x "$APPDIR/AppRun"

cat > "$APPDIR/project-nox-desktop.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=Project Nox
Comment=Leitor e gerenciador unificado de Mangas, Animes e Light Novels
Exec=project-nox-desktop
Icon=project-nox-desktop
Categories=AudioVideo;Graphics;Viewer;
Terminal=false
EOF
cp -f "$APPDIR/project-nox-desktop.desktop" "$APPDIR/usr/share/applications/"

cp -f "$WT/desktop/src-tauri/icons/icon.png" "$APPDIR/project-nox-desktop.png"
cp -f "$APPDIR/project-nox-desktop.png" "$APPDIR/usr/share/icons/hicolor/256x256/apps/project-nox-desktop.png"
cp -f "$APPDIR/project-nox-desktop.png" "$APPDIR/.DirIcon"

ARCH=x86_64 NO_STRIP=true "$APPTOOL" "$APPDIR" "$APPIMAGE"
chmod +x "$APPIMAGE"
sha256sum "$APPIMAGE" | tee "$APPIMAGE.sha256"
ls -lh "$APPIMAGE"
