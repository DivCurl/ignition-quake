#!/usr/bin/env bash
# Copy the game data (paks and music) and the optional start page logos into a running test
# gateway's user-lib/quake/.
#
# Usage: scripts/deploy-assets.sh <container-name> [--data DIR] [--branding DIR]
#        (Windows: Git Bash, or scripts\deploy-assets.ps1)
#
#   --data DIR      game data in the standard layout (default assets/quake-data; create it with
#                   scripts/import-game-data.sh)
#   --branding DIR  optional start page logos (default assets/branding; up to 3 images)
#
# New games use the new data at once; no restart is needed.
set -euo pipefail
. "$(dirname "$0")/lib/gateway.sh"

[ $# -ge 1 ] && [ "${1#-}" = "$1" ] || { sed -n '2,12p' "$0"; exit 1; }
NAME="$1"; shift
DATA="$ROOT/assets/quake-data"
BRANDING="$ROOT/assets/branding"
while [ $# -gt 0 ]; do
    case "$1" in
        --data) DATA="$2"; shift ;;
        --branding) BRANDING="$2"; shift ;;
        *) die "unknown option $1" ;;
    esac
    shift
done

require_docker
require_container "$NAME"
copy_data "$NAME" "$DATA"
copy_branding "$NAME" "$BRANDING"
