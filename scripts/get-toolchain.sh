#!/usr/bin/env bash
# Download the toolchains and sources into vendor/ (gitignored). Run once.
#
#   wasi-sdk 34  (clang for wasm32-wasi; about 600 MB download, 1.5 GB extracted): the game's
#   servers on the gateway
#   Emscripten SDK 7.0.1  (about 700 MB download): the browser client
#   id Software's Quake source (GPL), pinned commit: the servers' engine
#   Qwasm (Quake-WASM, GPL), pinned commit: the browser client's WinQuake and GLQuake
#   GL4ES (MIT), pinned commit: GLQuake's OpenGL on WebGL
#
# Then: scripts/build-engine.sh, scripts/build-gl4es.sh, scripts/build-client.sh.
#
# Usage: scripts/get-toolchain.sh            (Windows: run from Git Bash)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR="$ROOT/vendor"
WASI_SDK_VERSION=34
# The source trees: folder, repository, what the pin is, commit
SOURCES=(
  "quake-src https://github.com/id-Software/Quake.git master bf4ac424ce754894ac8f1dae6a3981954bc9852d"
  "quake-wasm https://github.com/GMH-Code/Quake-WASM.git master f56b5e71e4be8effede29bae1785a5306dcc0249"
  "gl4es https://github.com/ptitSeb/gl4es.git master 8b1a3da5d2331d0f88b70be25963182d46eed857"
)
EMSDK_REPO=https://github.com/emscripten-core/emsdk.git
EMSCRIPTEN_VERSION=7.0.1

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) os=windows ;;
  Linux) os=linux ;;
  Darwin) os=macos ;;
  *) echo "Unsupported OS: $(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
  x86_64|amd64) arch=x86_64 ;;
  aarch64|arm64) arch=arm64 ;;
  *) echo "Unsupported CPU: $(uname -m)" >&2; exit 1 ;;
esac

mkdir -p "$VENDOR"
name="wasi-sdk-$WASI_SDK_VERSION.0-$arch-$os"
if [ -d "$VENDOR/$name" ]; then
  echo "wasi-sdk: $VENDOR/$name already present"
else
  url="https://github.com/WebAssembly/wasi-sdk/releases/download/wasi-sdk-$WASI_SDK_VERSION/$name.tar.gz"
  echo "wasi-sdk: downloading $url"
  curl -fL --progress-bar -o "$VENDOR/$name.tar.gz" "$url"
  tar -xzf "$VENDOR/$name.tar.gz" -C "$VENDOR"
  rm -f "$VENDOR/$name.tar.gz"
fi

# A source tree at its pinned commit: folder, repository, what the pin is, commit
source_at() {
  local dir="$VENDOR/$1"
  if [ -d "$dir/.git" ]; then
    git -C "$dir" cat-file -e "$4^{commit}" 2>/dev/null || git -C "$dir" fetch -q --tags origin
  else
    echo "$1: cloning $2"
    git clone -q "$2" "$dir"
  fi
  git -C "$dir" -c advice.detachedHead=false checkout -q "$4"
  echo "$1 at $3 ($(git -C "$dir" rev-parse --short HEAD))"
}

for s in "${SOURCES[@]}"; do
  # shellcheck disable=SC2086
  set -- $s
  source_at "$1" "$2" "$3" "$4"
done

if [ -d "$VENDOR/emsdk/.git" ]; then
  echo "Emscripten SDK: $VENDOR/emsdk already present"
else
  echo "Emscripten SDK: cloning $EMSDK_REPO"
  git clone -q "$EMSDK_REPO" "$VENDOR/emsdk"
fi
(cd "$VENDOR/emsdk" && ./emsdk install "$EMSCRIPTEN_VERSION" > /dev/null && ./emsdk activate "$EMSCRIPTEN_VERSION" > /dev/null)
echo "Emscripten SDK $EMSCRIPTEN_VERSION active in $VENDOR/emsdk"
