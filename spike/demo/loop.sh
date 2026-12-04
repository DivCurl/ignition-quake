#!/usr/bin/env bash
# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# TIC-101's walk, headless, in the co-op demo match on e1m1: the presenter joins (god mode, unseen
# by the monsters), looks at the floor and holds the Lead Smelter in its band with single shotgun
# blasts (loop-walk.js); the setpoint steps on its own, then twice from the dashboard's stepper; the
# shells run out (WINDUP lit, PV dips); the shotgun held down overshoots into the Lead Smelter
# Overheat alarm; then, god mode off, rockets at the presenter's own feet heat the Windup Furnace
# (Integral Windup). Three Chromes on the GPU (Walk.java): the game, and the dashboard at 1920x1080
# (it clicks) and at 960x1080 (it watches), each captured at every step, with the demo's state 4
# times a second in state.jsonl.
#
#   bash spike/demo/loop.sh [PORT] [RUN]     (default 18112, runs/loop; a gateway set up with
#                                             scripts/setup-ignition-container.sh NAME --demo)
# DevTools ports 9253 to 9255 (QUAKE_CDP_BASE to change them).
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")"
PORT="${1:-18112}"
RUN="runs/${2:-loop}"
BASE="http://127.0.0.1:$PORT"
CDP="${QUAKE_CDP_BASE:-9253}"
CHROME="C:/Program Files/Google/Chrome/Application/chrome.exe"
WALK="$(cygpath -w "$PWD/Walk.java")"
mkdir -p "$RUN" runs/profile-right
w() { cygpath -w "$PWD/$1"; }

ID=$(curl -s -m 5 "$BASE/system/quake" | python -I -c "import re,sys
h=sys.stdin.read()
m=re.search(r'<tr data-match=\"([0-9a-f-]+)\"[^>]*><td>[0-9a-f]+<br><span class=\"muted\">by Demo</span>', h)
print(m.group(1) if m else '')")
[ -n "$ID" ] || { echo "no demo match on $BASE" >&2; exit 1; }
echo "demo match $ID"

PAGE="$BASE/data/perspective/client/QuakeShowcase/overview"
JS="$(tr '\n' ' ' < loop-walk.js)"
# Waits (in the page, up to 5 minutes) until the demo's state meets a condition (m the mirror, a the alarms)
waitfor() { echo "js new Promise(r=>{const t0=Date.now();const f=()=>fetch('/system/quake/demo/state',{cache:'no-store'}).then(x=>x.json()).then(d=>{const m=d.mirror,a=(d.alarm&&d.alarm.alarms)||[];const has=p=>a.some(x=>x.path===p);if($1)r('after '+(Date.now()-t0)+' ms: PV '+m.pv+' SP '+m.sp+' OUT '+m.out+' PID '+m.pid+' windup '+m.windup+' IAE '+m.iae+'/'+m.iaePid+' tol '+m.inTol+'/'+m.inTolPid+' alarms '+a.map(x=>x.path).join(','));else if(Date.now()-t0>300000)r('timed out');else setTimeout(f,200)}).catch(()=>setTimeout(f,200));f()})"; }
# In the band for 12 s on end (60 answers 200 ms apart), the line running
INBAND="(window.__ib=(m.mode==='MAN: PLAYER'&&Math.abs(m.pv-m.sp)<=1.5&&!m.windup&&m.state==='running'?(window.__ib||0)+1:0))>=60"
# The dashboard's SP stepper: two clicks 2.6 s apart, toward the middle of 64 to 74 (DemoLink takes one command per 2 s)
STEP="js fetch('/system/quake/demo/state',{cache:'no-store'}).then(x=>x.json()).then(async d=>{const t=d.mirror.sp>=72?'\\u2212':'+';const b=()=>[...document.querySelectorAll('button')].find(x=>x.innerText.trim()===t);if(!b())return 'no '+t+' button';b().click();await new Promise(r=>setTimeout(r,2600));b().click();return 'clicked '+t+' twice from SP '+d.mirror.sp})"

cat > "$RUN/game.txt" <<EOF
size 1280 800
page $BASE/system/quake
sleep 6000
join $ID Presenter
waitload
cmd con_notifytime 12
js $JS
js L.start()
$(waitfor "$INBAND")
shot mirror-inband.png view
$(waitfor "m.sp!==72")
sleep 30000
js L.dry(8000);'going dry'
sleep 4000
shot mirror-windup.png view
sleep 6000
js L.log()
$(waitfor "$INBAND")
js L.spray(3000)
$(waitfor "has('Lead Smelter Overheat')")
sleep 800
shot mirror-overshoot.png view
sleep 15000
js L.hurt()
$(waitfor "has('Integral Windup')")
sleep 1000
shot mirror-damaged.png view
js L.stop()
js L.log()
EOF

cat > "$RUN/wide.txt" <<EOF
size 1920 1080
page $PAGE
sleep 8000
$(waitfor "$INBAND")
sleep 1000
shot hold.png view
$(waitfor "m.sp!==72")
sleep 8000
shot autostep.png view
$STEP
sleep 12000
shot spwrite.png view
$(waitfor "m.windup")
sleep 2500
shot windup.png view
$(waitfor "has('Lead Smelter Overheat')")
sleep 2000
shot overshoot.png view
$(waitfor "has('Integral Windup')")
sleep 2000
shot damage.png view
EOF

cat > "$RUN/compact.txt" <<EOF
size 960 1080
page $PAGE
sleep 8000
$(waitfor "$INBAND")
sleep 1000
shot hold.png view
$(waitfor "m.sp!==72")
sleep 8000
shot autostep.png view
sleep 15000
shot spwrite.png view
$(waitfor "m.windup")
sleep 2500
shot windup.png view
$(waitfor "has('Lead Smelter Overheat')")
sleep 2000
shot overshoot.png view
$(waitfor "has('Integral Windup')")
sleep 2000
shot damage.png view
EOF

QUAKE_CDP_PORT=$CDP java "$WALK" "$CHROME" "$(w "$RUN/game.txt")" "$(w "$RUN/game")" "$(w runs/profile-right)" > "$RUN/game.log" 2>&1 &
GAME=$!
mkdir -p "$RUN/game" "$RUN/wide" "$RUN/compact"
QUAKE_CDP_PORT=$((CDP + 1)) java "$WALK" "$CHROME" "$(w "$RUN/wide.txt")" "$(w "$RUN/wide")" > "$RUN/wide.log" 2>&1 &
WIDE=$!
QUAKE_CDP_PORT=$((CDP + 2)) java "$WALK" "$CHROME" "$(w "$RUN/compact.txt")" "$(w "$RUN/compact")" > "$RUN/compact.log" 2>&1 &
COMPACT=$!

# The demo's state 4 times a second while the presenter plays
: > "$RUN/state.jsonl"
while kill -0 $GAME 2>/dev/null; do
    printf '{"t":%s,"s":' "$(date +%s.%N | cut -c1-14)" >> "$RUN/state.jsonl"
    curl -s -m 2 "$BASE/system/quake/demo/state" >> "$RUN/state.jsonl" || printf 'null' >> "$RUN/state.jsonl"
    echo "}" >> "$RUN/state.jsonl"
    sleep 0.25
done
wait $GAME $WIDE $COMPACT || true
grep -h "^  \|rror" "$RUN/game.log" "$RUN/wide.log" "$RUN/compact.log" | cut -c1-400 || true
python -I loop-summary.py "$RUN/state.jsonl" || true
ls "$RUN"/game "$RUN"/wide "$RUN"/compact 2>/dev/null
