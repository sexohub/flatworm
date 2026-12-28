#!/usr/bin/env bash
#
# Descarga los binarios de proot (Termux fork + loader) que Flatworm empaqueta
# como jniLibs/<abi>/lib*.so. Se instalan como lib*.so para que Android los
# extraiga a nativeLibraryDir, el único sitio donde la app puede ejecutarlos.
#
# Uso: ./scripts/fetch-proot.sh
#
# Fuente: https://github.com/ahmed-alnassif/proot (builds de termux/proot con
# talloc estático, NDK r29). Los SHA-256 están fijados al release v26.10.08-a179d3e.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/app/src/main/jniLibs"
RELEASE="v26.10.08-a179d3e"
BASE_URL="https://github.com/ahmed-alnassif/proot/releases/download/$RELEASE"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

download() {
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL "$1" -o "$2"
    elif command -v wget >/dev/null 2>&1; then
        wget -q -O "$2" "$1"
    else
        echo "ERROR: se necesita curl o wget" >&2
        exit 1
    fi
}

fetch_abi() {
    local abi="$1" zip="$2" sha="$3" has_m32="$4"
    echo "==> $abi ($zip)"
    download "$BASE_URL/$zip" "$TMP/$zip"
    echo "$sha  $TMP/$zip" | sha256sum -c -
    rm -rf "$TMP/x" && mkdir -p "$TMP/x"
    unzip -q "$TMP/$zip" -d "$TMP/x"

    mkdir -p "$OUT/$abi"
    install -m 0644 "$TMP/x/proot" "$OUT/$abi/libproot.so"
    install -m 0644 "$TMP/x/loader" "$OUT/$abi/libproot-loader.so"
    if [ "$has_m32" = "yes" ] && [ -f "$TMP/x/loader-m32" ]; then
        install -m 0644 "$TMP/x/loader-m32" "$OUT/$abi/libproot-loader32.so"
    fi
}

fetch_abi arm64-v8a   proot-aarch64.zip d621d71fb68bf07accbada37ffc4208cf4a963eed70916ee68f848cbd9555cc3 yes
fetch_abi armeabi-v7a proot-arm.zip     0c382c0512c3d536dc0685f3f6264b326073c071ebdd961e3346799aae8dd5b3 no
fetch_abi x86_64      proot-x86_64.zip  ef06aeb47f5bb9c96bb9019fe8efa320ed199151020428b2335af6035c05f166 yes
fetch_abi x86         proot-x86.zip     640da6a26dec3e86d3bdf4f3b9d8f6dd0466ba7be0de36b1ca6e508229610f36 no

echo "Listo. jniLibs actualizados en $OUT"
