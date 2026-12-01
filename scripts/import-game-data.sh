#!/usr/bin/env bash
# Copy Quake game data from an install into the standard layout the module uses.
#
# Usage: scripts/import-game-data.sh <your Quake folder> [destination]     (Windows: Git Bash)
#
# The destination (default assets/quake-data, gitignored) gets exactly what belongs in a
# gateway's user-lib/quake/ folder, with lower-case names:
#
#   id1/        pak0.pak, pak1.pak, music/track02.ogg ...   (pak0.pak required)
#   hipnotic/   pak0.pak, music/...                          (Mission Pack 1, optional)
#   rogue/      pak0.pak, music/...                          (Mission Pack 2, optional)
#
# Folder and file names may be in any case in the source. CD music is taken from <game>/music,
# or from rerelease/<game>/music where the 2021 re-release keeps it. Only .pak files and
# trackNN.ogg/.mp3 files are copied; the re-release's own paks (a newer format) are not.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${1:-}"
DEST="${2:-$ROOT/assets/quake-data}"
[ -n "$SRC" ] && [ -d "$SRC" ] || { sed -n '2,15p' "$0"; exit 1; }
SRC="$(cd "$SRC" && pwd)"

lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }

# Subfolder of $1 named $2 in any case, or nothing.
subdir() {
    local d
    for d in "$1"/*/; do
        [ -d "$d" ] && [ "$(lower "$(basename "$d")")" = "$2" ] && { echo "${d%/}"; return 0; }
    done
    return 0
}

md5() { if command -v md5sum >/dev/null; then md5sum "$1" | cut -d' ' -f1; else md5 -q "$1"; fi; }

copied=0
for game in id1 hipnotic rogue; do
    gdir=$(subdir "$SRC" "$game")
    [ -n "$gdir" ] || continue
    paks=0
    for f in "$gdir"/*; do
        case "$(lower "$(basename "$f")")" in
            pak[0-9].pak)
                mkdir -p "$DEST/$game"
                cp -f "$f" "$DEST/$game/$(lower "$(basename "$f")")"
                paks=$((paks + 1)) ;;
        esac
    done
    [ $paks -gt 0 ] || continue
    copied=$((copied + 1))

    # CD music: <game>/music, else rerelease/<game>/music
    music=$(subdir "$gdir" music)
    if [ -z "$music" ]; then
        re=$(subdir "$SRC" rerelease)
        [ -n "$re" ] && rg=$(subdir "$re" "$game") && [ -n "$rg" ] && music=$(subdir "$rg" music)
    fi
    tracks=0
    if [ -n "$music" ]; then
        for f in "$music"/*; do
            case "$(lower "$(basename "$f")")" in
                track[0-9][0-9].ogg|track[0-9][0-9].mp3)
                    mkdir -p "$DEST/$game/music"
                    cp -f "$f" "$DEST/$game/music/$(lower "$(basename "$f")")"
                    tracks=$((tracks + 1)) ;;
            esac
        done
    fi
    echo "$game: $paks pak(s), $tracks music track(s)"
done

[ -f "$DEST/id1/pak0.pak" ] || { echo "ERROR: no id1/pak0.pak found under $SRC" >&2; exit 1; }

# Name the version from the paks' checksums
case "$(md5 "$DEST/id1/pak0.pak")" in
    5906e5998fc3d896ddaf5e6a62e03abb) v="Quake 1.06 pak0" ;;
    *) v="unrecognized pak0 (not 1.06; may still work)" ;;
esac
if [ -f "$DEST/id1/pak1.pak" ]; then
    case "$(md5 "$DEST/id1/pak1.pak")" in
        d76b3e5678f0b64ac74ce5e340e6a685) v="$v, registered pak1: full game" ;;
        *) v="$v, unrecognized pak1" ;;
    esac
else
    v="$v, no pak1: shareware episode only"
fi
echo "Imported into $DEST: $v"
