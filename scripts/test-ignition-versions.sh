#!/usr/bin/env bash
# Install the module on one or more Ignition versions in Docker and smoke-test each one: start
# page, health, the client and game data, a single-player game played in headless Chrome with
# GLQuake and with the software renderer, and a deathmatch hosted and joined by its link. Prints a
# summary table for the README's compatibility section.
#
# Usage: scripts/test-ignition-versions.sh <version>... [options]   (Windows: Git Bash, or
#        scripts\test-ignition-versions.ps1)
#
#   e.g.  scripts/test-ignition-versions.sh 8.3.0 8.3.1
#
# Options:
#   --port PORT     host port for the test gateways (default 18100)
#   --seconds N     how long to play each game (default 15)
#   --keep          keep each gateway running afterwards (default: delete it)
#   --modl FILE     module to test (default: newest ignition-module/build/quake-perspective-v*.modl)
#   --signed        test the newest -signed.modl
#
# Each version runs in its own container, quake-test-<version>, one after another; an existing
# container of that name is deleted. Images not yet on this machine are downloaded (about 1.5 GB
# each). The smoke test (scripts/lib/SmokeTest.java) needs Java 11 or later on the PATH and Google
# Chrome (CHROME=path for another place or browser).
set -euo pipefail
. "$(dirname "$0")/lib/gateway.sh"

VERSIONS=()
PORT=18100
SECONDS_PLAY=15
KEEP=false
MODL=""
SIGNED=false
while [ $# -gt 0 ]; do
    case "$1" in
        --port)    PORT="$2"; shift ;;
        --seconds) SECONDS_PLAY="$2"; shift ;;
        --keep)    KEEP=true ;;
        --modl)    MODL="$2"; shift ;;
        --signed)  SIGNED=true ;;
        -*) die "unknown option $1" ;;
        *)  VERSIONS+=("$1") ;;
    esac
    shift
done
[ ${#VERSIONS[@]} -gt 0 ] || { sed -n '2,22p' "$0"; exit 1; }

require_docker
command -v java >/dev/null 2>&1 || die "java not found on the PATH (needed for the smoke test)"
modl=$(find_modl "$MODL" "$SIGNED")
setup_opts=(--port "$PORT" --modl "$modl" -y)
$SIGNED && setup_opts+=(--signed)
echo "Module: $(basename "$modl")"

rows=()
failed=0
for v in "${VERSIONS[@]}"; do
    name="quake-test-${v//[^A-Za-z0-9]/-}"
    echo
    echo "=== Ignition $v ($name, port $PORT) ==="
    # Another container on the port would stop this one starting (its own old container is replaced)
    busy=$(docker ps --filter "publish=$PORT" --format '{{.Names}}' | grep -vx "$name" || true)
    [ -z "$busy" ] || die "port $PORT is in use by container '$busy' (docker rm -f $busy, or use --port)"
    t0=$SECONDS
    if ! "$ROOT/scripts/setup-ignition-container.sh" "$name" --image "$v" "${setup_opts[@]}"; then
        rows+=("| Ignition $v | Fail | Module did not start (docker logs $name) |")
        failed=$((failed + 1))
        $KEEP || docker rm -f "$name" >/dev/null 2>&1 || true
        continue
    fi
    jre=$(docker exec "$name" sh -c "$IGN/lib/runtime/jre-nix/bin/java -version 2>&1" | head -1 | sed -E 's/.*version "([^"]+)".*/\1/' || true)

    set +e
    out=$(java "$(hostpath "$ROOT/scripts/lib/SmokeTest.java")" "http://127.0.0.1:$PORT" "$SECONDS_PLAY" \
        "$(hostpath "$ROOT/scripts/lib/BrowserCheck.java")" ${CHROME:+"$CHROME"} 2>&1)
    rc=$?
    set -e
    echo "$out" | grep -v '^RESULT'
    result=$(echo "$out" | grep '^RESULT' | tail -1)
    val() { echo "$result" | tr ' ' '\n' | sed -n "s/^$1=//p"; }

    # Errors and exceptions the module logged during the run
    errors=$(docker logs "$name" 2>&1 | grep -E 'Quake|quake' | grep -cE '\| E \[|Exception' || true)
    echo "  module errors in the gateway log: $errors"

    gw="Ignition $(val ignition | tr '_' ' ') gateway (Docker, Linux, Java ${jre:-?})"
    if [ "$rc" -eq 0 ] && [ "${errors:-0}" -eq 0 ]; then
        rows+=("| $gw | Tested | Smoke test passed: single player in the start map after $(val gl) s (GLQuake) and $(val soft) s (software), a deathmatch joined by link after $(val join) s |")
    else
        rows+=("| $gw | Fail | See the output above; $errors module errors logged |")
        failed=$((failed + 1))
    fi
    echo "  took $((SECONDS - t0))s"
    if $KEEP; then
        echo "  kept: http://127.0.0.1:$PORT/system/quake (docker rm -f $name to remove)"
        PORT=$((PORT + 1))   # the next one needs its own port
        setup_opts[1]="$PORT"
    else
        docker rm -f "$name" >/dev/null
    fi
done

echo
echo "| Gateway | Status | Notes |"
echo "|---|---|---|"
printf '%s\n' "${rows[@]}"
[ "$failed" -eq 0 ] || { echo; echo "$failed version(s) failed."; exit 1; }
