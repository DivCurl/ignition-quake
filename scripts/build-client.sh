#!/usr/bin/env bash
# Build the browser client: Qwasm (id's WinQuake with SDL 2, for Emscripten; vendor/quake-wasm)
# with this port's changes (client/patches/, client/*.c), as two builds that share everything but
# the renderer:
#
#   client/build/web/quake-gl.js, .wasm     GLQuake, drawing with WebGL through GL4ES
#   client/build/web/quake-soft.js, .wasm   the software renderer, drawing into a canvas
#
# Needs: the Emscripten SDK (EMSDK, default vendor/emsdk) and, for the GL build, GL4ES built by
# scripts/build-gl4es.sh (vendor/gl4es-build). Without GL4ES only the software build is made.
#
# Usage: scripts/build-client.sh [soft|gl]   (default: both)
# Environment: EMSDK   Emscripten SDK folder
#              OPT     optimization flags (default -O3)
#              LDEXTRA extra link flags (e.g. -sASSERTIONS for debugging)
set -euo pipefail
shopt -s inherit_errexit   # a failed compile inside $(...) stops the build

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EMSDK="${EMSDK:-$ROOT/vendor/emsdk}"
VENDOR_SRC="$ROOT/vendor/quake-wasm/WinQuake"
GL4ES="${GL4ES:-$ROOT/vendor/gl4es-build}"
OUT="$ROOT/client/build"
SRC="$OUT/src"
WEB="$OUT/web"
OPT="${OPT:--O3}"
WHICH="${1:-all}"

# shellcheck disable=SC1091
source "$EMSDK/emsdk_env.sh" > /dev/null 2>&1 || true
command -v emcc > /dev/null || { echo "emcc not found: set EMSDK to an Emscripten SDK folder" >&2; exit 1; }
[ -d "$VENDOR_SRC" ] || { echo "Qwasm not found in vendor/quake-wasm: run scripts/get-toolchain.sh" >&2; exit 1; }

# A copy of Qwasm's source with LF endings, then our patches; vendor/ stays as fetched.
mkdir -p "$SRC" "$WEB"
find "$SRC" -mindepth 1 -delete
for f in "$VENDOR_SRC"/*.c "$VENDOR_SRC"/*.h "$VENDOR_SRC"/progdefs.q1 "$VENDOR_SRC"/progdefs.q2; do
  tr -d '\r' < "$f" > "$SRC/$(basename "$f")"
done
# The engine's patch 06 (id's connect right after a demo starts; Qwasm already fixes what patches 02
# and 05 do), then the client's own
for p in "$ROOT"/engine/patches/06-*.patch "$ROOT"/client/patches/*.patch; do
  [ -e "$p" ] || continue
  patch -s -p1 -d "$SRC" < "$p"
done
# The gateway network driver, shared with the engine on the gateway (the browser branch talks to
# client/web/qnet.js), and the client's own files
cp "$ROOT/engine/net_headless.c" "$SRC/"
for f in "$ROOT"/client/*.c; do
  [ -e "$f" ] || continue
  cp "$f" "$SRC/"
done

# id's code and Qwasm's SDL layer, shared by both builds
COMMON="chase cl_demo cl_input cl_main cl_parse cl_tent cmd common console crc cvar host host_cmd
keys mathlib menu net_dgrm net_loop net_main net_vcr pr_cmds pr_edict pr_exec r_part sbar snd_dma
snd_mem snd_mix sv_main sv_move sv_phys sv_user view wad world zone snd_sdl sys_sdl vid_sdl"
COMMON="$COMMON net_headless"   # in place of id's net_bsd and net_udp
COMMON="$COMMON page"           # client/page.c: what the play page calls
if [ -e "$SRC/cd_web.c" ]; then COMMON="$COMMON cd_web"; else COMMON="$COMMON cd_null"; fi

SOFT="d_edge d_fill d_init d_modech d_part d_polyse d_scan d_sky d_sprite d_surf d_vars d_zpoint
draw model nonintel r_aclip r_alias r_bsp r_draw r_edge r_efrag r_light r_main r_misc r_sky
r_sprite r_surf r_vars screen"
GL="gl_draw gl_mesh gl_model gl_refrag gl_rlight gl_rmain gl_rmisc gl_rsurf gl_screen gl_test gl_warp"

# Asyncify, only along the call path from the main loop to the two loops that wait for the network
# (connect, and the server search before it: client/patches/01). Everything else runs unchanged.
ASYNC_FUNCS='"main_loop","Host_Frame","_Host_Frame","Cbuf_Execute","Cmd_ExecuteString","Host_Connect_f",'
ASYNC_FUNCS+='"CL_EstablishConnection","NET_Connect","Datagram_Connect","_Datagram_Connect",'
# _Host_Frame calls inside its setjmp go through Emscripten's invoke_v and dynCall_v
ASYNC_FUNCS+='"dynCall_v"'
ASYNCIFY="${ASYNCIFY_FLAGS:--sASYNCIFY -sASYNCIFY_ONLY=[$ASYNC_FUNCS]}"

# id's 1996 C relies on implicit declarations; newer clang makes these errors unless turned off
CFLAGS="$OPT -ffast-math -fno-strict-aliasing -w -Wno-implicit-function-declaration -Wno-int-conversion
  -Wno-incompatible-pointer-types -sUSE_SDL=2 -DSDL -I$SRC"
LDFLAGS="$OPT -sUSE_SDL=2 -sINITIAL_MEMORY=64MB -sSTACK_SIZE=2MB -sALLOW_MEMORY_GROWTH
  -sFORCE_FILESYSTEM -lidbfs.js -sEXPORTED_RUNTIME_METHODS=FS,addRunDependency,removeRunDependency,ccall
  -sENVIRONMENT=web -sEXIT_RUNTIME $ASYNCIFY ${LDEXTRA:-}"

compile() {   # compile <objdir> <extra cflags> <files...>
  local dir="$1" extra="$2"; shift 2
  mkdir -p "$dir"
  local objs=() f
  for f in "$@"; do
    emcc $CFLAGS $extra -c "$SRC/$f.c" -o "$dir/$f.o"
    objs+=("$dir/$f.o")
  done
  echo "${objs[@]}"
}

build() {   # build soft|gl
  local kind="$1" extra="" files="" link=""
  if [ "$kind" = gl ]; then
    [ -f "$GL4ES/lib/libGL.a" ] || { echo "GL4ES not built ($GL4ES): skipping the GL build (scripts/build-gl4es.sh)"; return 0; }
    extra="-DGLQUAKE -I$GL4ES/include"; files="$GL"; link="$GL4ES/lib/libGL.a -sFULL_ES2=1"
  else
    files="$SOFT"
  fi
  # shellcheck disable=SC2086
  local objs; objs=$(compile "$OUT/obj-$kind" "$extra" $COMMON $files)
  # shellcheck disable=SC2086
  emcc $objs $link $LDFLAGS -o "$WEB/quake-$kind.js"
  echo "Built $WEB/quake-$kind.js ($(wc -c < "$WEB/quake-$kind.wasm") bytes of wasm)"
}

case "$WHICH" in
  soft) build soft ;;
  gl) build gl ;;
  all) build soft; build gl ;;
  *) echo "usage: $0 [soft|gl]" >&2; exit 1 ;;
esac
