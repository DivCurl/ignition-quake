#!/usr/bin/env bash
# Build GL4ES (vendor/gl4es) for Emscripten as a static library, for the GLQuake browser client:
# it turns GLQuake's OpenGL 1.x calls into OpenGL ES 2, which the browser runs as WebGL.
#
# Output: vendor/gl4es-build/lib/libGL.a and vendor/gl4es-build/include/
#
# The same settings as GL4ES's documented Emscripten build (COMPILE.md: emcmake cmake with NOX11,
# NOEGL, STATICLIB), compiled with emcc directly so no CMake is needed. The source list is read from
# GL4ES's own src/CMakeLists.txt.
#
# Usage: scripts/build-gl4es.sh
# Environment: EMSDK   Emscripten SDK folder (default vendor/emsdk)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EMSDK="${EMSDK:-$ROOT/vendor/emsdk}"
GL4ES_SRC="$ROOT/vendor/gl4es"
OUT="$ROOT/vendor/gl4es-build"

# shellcheck disable=SC1091
source "$EMSDK/emsdk_env.sh" > /dev/null 2>&1 || true
command -v emcc > /dev/null || { echo "emcc not found: set EMSDK to an Emscripten SDK folder" >&2; exit 1; }
[ -d "$GL4ES_SRC/src" ] || { echo "GL4ES not found in vendor/gl4es: run scripts/get-toolchain.sh" >&2; exit 1; }

# GL_SRC entries from src/CMakeLists.txt: "${CMAKE_CURRENT_SOURCE_DIR}/gl/....c"
mapfile -t SRCS < <(sed -n '/^SET(GL_SRC/,/^)/p' "$GL4ES_SRC/src/CMakeLists.txt" \
  | grep -o '{CMAKE_CURRENT_SOURCE_DIR}/[^ )]*\.c' | sed 's#{CMAKE_CURRENT_SOURCE_DIR}/##')
[ "${#SRCS[@]}" -gt 50 ] || { echo "could not read GL4ES's source list (${#SRCS[@]} files)" >&2; exit 1; }
SRCS+=("glx/hardext.c")   # what CMake adds when not building for Linux (Emscripten included)

CFLAGS="-O2 -std=gnu99 -w -DNOX11 -DEGL_NO_X11 -DNOEGL -DNO_GBM -DSTATICLIB -DDEFAULT_ES=2
  -I$GL4ES_SRC/include -I$GL4ES_SRC/src -I$GL4ES_SRC/src/util -I$GL4ES_SRC/src/glx"

rm -rf "$OUT"
mkdir -p "$OUT/obj" "$OUT/lib"
objs=()
for f in "${SRCS[@]}"; do
  o="$OUT/obj/$(echo "$f" | tr '/' '_' | sed 's/\.c$/.o/')"
  # shellcheck disable=SC2086
  emcc $CFLAGS -c "$GL4ES_SRC/src/$f" -o "$o"
  objs+=("$o")
done
emar rcs "$OUT/lib/libGL.a" "${objs[@]}"
cp -r "$GL4ES_SRC/include" "$OUT/include"
echo "Built $OUT/lib/libGL.a (${#SRCS[@]} files, $(wc -c < "$OUT/lib/libGL.a") bytes)"
