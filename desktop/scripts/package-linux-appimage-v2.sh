#!/usr/bin/env bash
set -euo pipefail
# Packages Project Nox Desktop Linux AppImage v2 WITH baseline x86_64 libmpv.so.2 closure
# (ZERO AVX-512 instructions!) + THIRD_PARTY_LICENSES.txt + embedded JDK 21 jlink runtime.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WT="${WT:-$(cd "$SCRIPT_DIR/../.." && pwd)}"
NOX_WS="${NOX_WS:-$HOME/.local/share/opencode/nox-workspace}"
OUT="${OUT:-$NOX_WS/laboratorios/nox-desktop/release-linux}"
MPV_BUNDLE="${MPV_BUNDLE:-$NOX_WS/downloads/libmpv/linux-arch/bundle}"
APPDIR="$OUT/AppDir"
APPTOOL="${APPTOOL:-$NOX_WS/ferramentas/appimagetool/appimagetool-x86_64.AppImage}"
VERSION_TAG="${1:-0.4.1}"
OUT_NAME="${2:-Project-Nox-${VERSION_TAG}-Preview-x86_64.AppImage}"
APPIMAGE="$OUT/$OUT_NAME"

rm -rf "$APPDIR"
mkdir -p "$APPDIR/usr/bin" \
         "$APPDIR/usr/lib/mpv" \
         "$APPDIR/usr/share/project-nox-desktop/resources" \
         "$APPDIR/usr/share/project-nox-desktop/LICENSES" \
         "$APPDIR/usr/share/applications" \
         "$APPDIR/usr/share/icons/hicolor/256x256/apps"

cp -f "$WT/desktop/target/release/project-nox-desktop" "$APPDIR/usr/bin/project-nox-desktop"
cp -a "$WT/desktop/src-tauri/resources/jre" "$APPDIR/usr/share/project-nox-desktop/resources/"
cp -a "$WT/desktop/src-tauri/resources/bridge" "$APPDIR/usr/share/project-nox-desktop/resources/"
for opt_dir in ocr tdlib fonts; do
  if [ -d "$WT/desktop/src-tauri/resources/$opt_dir" ]; then
    cp -a "$WT/desktop/src-tauri/resources/$opt_dir" "$APPDIR/usr/share/project-nox-desktop/resources/"
    echo "Bundled optional resource: $opt_dir/"
  fi
done

# Bundle isolated baseline x86_64 libmpv.so.2 + codecs under usr/lib/mpv/ (never flat in usr/lib/)
# excluding host-conflicting graphics/GTK/WebKit/crypto/TLS/system libraries.
if [ -d "$MPV_BUNDLE/lib" ]; then
  echo "Bundling isolated x86_64 libmpv.so.2 closure into $APPDIR/usr/lib/mpv/..."
  copied_count=0
  excluded_count=0
  for entry in "$MPV_BUNDLE/lib/"*; do
    [ -e "$entry" ] || [ -L "$entry" ] || continue
    base="$(basename "$entry")"
    case "$base" in
      libcairo*|libcrypto*|libssl*|libgdk_pixbuf*|libglycin*|libicu*|libpango*|\
      libva-*|libzstd*|libglslang*|libGL*|libEGL*|libGLES*|libdrm*|libgbm*|\
      libwayland*|libgtk*|libgdk*|libwebkit*|libglib*|libgio*|libgobject*|\
      libstdc++*|libgcc_s*|libdecor*|libk5crypto*|libleancrypto*|libmbedcrypto*|\
      libngtcp2_crypto_ossl*)
        excluded_count=$((excluded_count + 1))
        continue
        ;;
    esac
    cp -a "$entry" "$APPDIR/usr/lib/mpv/"
    copied_count=$((copied_count + 1))
  done
  echo "libmpv isolation: copied=${copied_count}, excluded=${excluded_count}"

  if command -v patchelf >/dev/null 2>&1; then
    echo "Setting RUNPATH='\$ORIGIN' via patchelf on usr/lib/mpv/*.so*..."
    for so in "$APPDIR/usr/lib/mpv/"*.so*; do
      [ -f "$so" ] && [ ! -L "$so" ] || continue
      patchelf --set-rpath '$ORIGIN' "$so"
    done
  elif [ -f "$APPDIR/usr/lib/mpv/libmpv.so.2" ] && command -v readelf >/dev/null 2>&1; then
    if readelf -d "$APPDIR/usr/lib/mpv/libmpv.so.2" | grep -Fq '$ORIGIN'; then
      echo "INFO: patchelf not found; confirmed libmpv.so.2 RUNPATH/RPATH already contains \$ORIGIN."
    else
      echo "WARNING: patchelf not found and libmpv.so.2 lacks \$ORIGIN in RUNPATH/RPATH."
    fi
  else
    echo "INFO: patchelf not found; skipping RUNPATH rewrite on usr/lib/mpv/*.so*."
  fi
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
   Note: Packaged dynamically as shared libraries under usr/lib/mpv/ so users may inspect or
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
