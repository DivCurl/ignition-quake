#!/usr/bin/env bash
# Build the Quake engine: id Software's WinQuake (software renderer) compiled to a
# WebAssembly (WASI reactor) module, with the headless platform layer from engine/.
#
# Usage: scripts/build-engine.sh            (Windows: run from Git Bash)
# Needs: scripts/get-toolchain.sh run once (wasi-sdk and the Quake source in vendor/).
# Output: engine/build/quake.wasm (headless-renderer packages it into its jar).
#
# Environment: WASI_SDK  wasi-sdk folder (default: the one in vendor/)
#              OPT       optimization flags (default -O2)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENGINE_DIR="$ROOT/engine"
VENDOR_SRC="$ROOT/vendor/quake-src/WinQuake"
OUT="$ENGINE_DIR/build"
SRC="$OUT/src/WinQuake"
OBJ="$OUT/obj"
OPT="${OPT:--O2}"

if [ -z "${WASI_SDK:-}" ]; then
  for d in "$ROOT"/vendor/wasi-sdk-*; do [ -d "$d" ] && WASI_SDK="$d"; done
fi
if [ -z "${WASI_SDK:-}" ] || [ ! -d "$WASI_SDK" ]; then
  echo "wasi-sdk not found in vendor/. Run scripts/get-toolchain.sh first, or set WASI_SDK." >&2
  exit 1
fi
if [ ! -d "$VENDOR_SRC" ]; then
  echo "Quake source not found in vendor/quake-src. Run scripts/get-toolchain.sh first." >&2
  exit 1
fi
CC="$WASI_SDK/bin/clang"
[ -x "$CC" ] || CC="$WASI_SDK/bin/clang.exe"

# Work on a copy of id's source so vendor/ stays pristine: LF line endings, then our patches.
# Empty the folders rather than delete them: on Windows a shell or editor open in one would block it
mkdir -p "$SRC" "$OBJ"
rm -rf "$SRC"/* "$OBJ"/*
for f in "$VENDOR_SRC"/*.c "$VENDOR_SRC"/*.h "$VENDOR_SRC"/progdefs.q1 "$VENDOR_SRC"/progdefs.q2; do
  tr -d '\r' < "$f" > "$SRC/$(basename "$f")"
done
for p in "$ENGINE_DIR"/patches/*.patch; do
  patch -s -p0 -d "$OUT/src" < "$p"
done

# Same file set as Makefile.linuxi386's software build, with the headless sys/vid/input/sound/cd
# drivers and the gateway network driver (net_headless, in place of net_bsd/net_udp) from engine/
FILES="cl_demo cl_input cl_main cl_parse cl_tent chase cmd common console crc cvar
draw d_edge d_fill d_init d_modech d_part d_polyse d_scan d_sky d_sprite d_surf d_vars
d_zpoint host host_cmd keys menu mathlib model net_dgrm net_loop net_main net_vcr
nonintel pr_cmds pr_edict pr_exec r_aclip r_alias r_bsp r_light r_draw
r_efrag r_edge r_misc r_main r_sky r_sprite r_surf r_part r_vars screen sbar sv_main
sv_phys sv_move sv_user zone view wad world snd_dma snd_mem snd_mix"

# gnu89: the 1996 code relies on implicit declarations and defines its own true/false.
# setjmp/longjmp (Host_Error, Host_EndGame, every demo end) uses the Wasm exception-handling
# proposal in its current encoding; Chicory can't parse the legacy one.
CFLAGS="$OPT -std=gnu89 -fno-strict-aliasing -fwrapv -w -I$SRC
  -mllvm -wasm-enable-sjlj -mllvm -wasm-use-legacy-eh=false"

objs=()
for f in $FILES; do
  "$CC" $CFLAGS -c "$SRC/$f.c" -o "$OBJ/$f.o"
  objs+=("$OBJ/$f.o")
done
for f in sys_headless vid_headless in_headless draw_scaled snd_headless cd_headless net_headless sv_report; do
  "$CC" $CFLAGS -c "$ENGINE_DIR/$f.c" -o "$OBJ/$f.o"
  objs+=("$OBJ/$f.o")
done

# --wrap=fopen: every fopen goes through __wrap_fopen in sys_headless.c, which retries a read with
# the file name matched in any case.
"$CC" $OPT -mexec-model=reactor -o "$OUT/quake.wasm" "${objs[@]}" \
  -Wl,-z,stack-size=4194304 -Wl,--wrap=fopen -lsetjmp -lm

echo "Built $OUT/quake.wasm ($(wc -c < "$OUT/quake.wasm") bytes)"
