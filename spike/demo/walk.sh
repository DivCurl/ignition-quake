#!/usr/bin/env bash
# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# The demo's walk-through, headless: three Chromes at once (Walk.java, on the GPU). The left one is
# the presenter's Perspective window (QuakeShowcase/overview at half the screen, its compact layout), the
# right one the game: the start page, then the demo match (co-op on e1m1), played. A third takes
# the dashboard at 1920x1080. They keep in step through the demo's own state (demo/state: the
# line's state, the plant's alarms), so each waits for what the step shows: walk, a chat line from
# Perspective, sustained thunderbolt fire (the Lead Smelter past its limit: the High alarm),
# acknowledge, rockets at the presenter's own feet (the Windup Furnace: "Integral Windup"), a death
# (Man Down and the toast), the respawn, the manual trip, clear, restart the level. At each step
# both windows are captured and SideBySide.java puts each pair on one 1920x1080 picture.
#
#   bash spike/demo/walk.sh [PORT] [RUN]     (default 18112, runs/walk; a gateway set up with
#                                             scripts/setup-ignition-container.sh NAME --demo)
# DevTools ports 9250 to 9252 (QUAKE_CDP_BASE to change them).
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")"
PORT="${1:-18112}"
RUN="runs/${2:-walk}"
BASE="http://127.0.0.1:$PORT"
CDP="${QUAKE_CDP_BASE:-9250}"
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

# Waits (in the page, up to 2 minutes) until the demo's state j meets a condition
until_() { echo "js new Promise(r=>{const t0=Date.now(),t=setInterval(()=>fetch('/system/quake/demo/state',{cache:'no-store'}).then(x=>x.json()).then(j=>{const a=(j.alarm&&j.alarm.alarms)||[];const has=p=>a.some(x=>x.path===p);const acked=p=>a.some(x=>x.path===p&&x.acked);if($1){clearInterval(t);r('ok: $2 · '+j.mirror.line)}else if(Date.now()-t0>120000){clearInterval(t);r('TIMEOUT: $2')}}).catch(()=>{}),250)})"; }
FOLLOWING=$(until_ "j.mirror.line!=='Waiting for a player'" "following")
RUNNING=$(until_ "j.mirror.state==='running'" "running")
SMELTER=$(until_ "has('Lead Smelter Overheat')" "smelter alarm")
SMELTER_ACKED=$(until_ "acked('Lead Smelter Overheat')" "smelter acknowledged")
WINDUP=$(until_ "has('Integral Windup')" "windup alarm")
DOWN=$(until_ "j.mirror.manDown" "man down")
UP=$(until_ "!j.mirror.manDown&&j.mirror.state!=='waiting'" "respawned")
TRIP=$(until_ "j.mirror.trip&&j.mirror.value>78.3" "tripped")
RESTARTED=$(until_ "j.mirror.state==='starting'" "restarted")
# A Perspective button by its text; a plant alarm row by its text, then the table's Acknowledge
CLICK="(t=>{const b=[...document.querySelectorAll('button')].find(x=>x.innerText.trim().startsWith(t));if(b){b.click();return 'clicked '+t}return 'no button '+t})"
ACK="(t=>{const h=[...document.querySelectorAll('*')].filter(e=>e.children.length===0&&e.textContent.includes(t)&&e.closest('.ia_table__body__row'));if(!h.length)return 'no table row';const r=h[0].closest('.ia_table__body__row');r.querySelector('label.ia_checkbox').click();setTimeout(()=>document.querySelector('button.ackAlarmsButton').click(),700);return 'checked, acknowledging'})"
STATE="js JSON.stringify({line:(document.getElementById('demoLineState')||{}).textContent,banner:getComputedStyle(document.querySelector('.demo-banner')).display,bannerText:(document.getElementById('demoBannerText')||{}).textContent,pulse:document.querySelector('.demo-pulse').className})"
PLANT="js fetch('/system/quake/demo/state').then(r=>r.json()).then(j=>JSON.stringify({value:j.mirror.value,line:j.mirror.line,alarms:j.alarm.alarms}))"
REPORT="js fetch('/system/quake/demo/report').then(r=>r.text()).then(t=>t.split(String.fromCharCode(10)).filter(l=>/^[PKOD]/.test(l)).join(' | '))"

cat > "$RUN/left.txt" <<EOF
size 960 1080
page $BASE/data/perspective/client/QuakeShowcase/overview
sleep 9000
shot s01.png view
$FOLLOWING
$RUNNING
sleep 1500
shot s02.png view
sleep 3000
shot s03.png view
js ${CLICK}('Send')
sleep 2000
shot s04.png view
$SMELTER
sleep 1500
shot s05.png view
$PLANT
js ${ACK}('Lead Smelter Overheat')
sleep 4000
shot s06.png view
$WINDUP
sleep 1500
shot s07.png view
$PLANT
$DOWN
sleep 2000
shot s08.png view
$PLANT
$UP
sleep 1500
shot s09.png view
js ${CLICK}('Trip')
$TRIP
sleep 1000
shot s10.png view
$PLANT
js ${CLICK}('Clear')
sleep 4000
js ${CLICK}('Restart Level')
$RESTARTED
sleep 2000
shot s11.png view
$PLANT
EOF

cat > "$RUN/right.txt" <<EOF
size 960 1080
page $BASE/system/quake
sleep 9000
shot s01.png view
join $ID Presenter
waitload
cmd notarget; con_notifytime 12
$RUNNING
sleep 1500
shot s02.png view
cmd +forward
sleep 1200
shot s03.png view
cmd -forward
sleep 3500
shot s04.png view
cmd give 8; give c 100; impulse 8
sleep 1000
cmd +attack
$SMELTER
sleep 1500
shot s05.png view
cmd -attack
$STATE
$SMELTER_ACKED
sleep 3000
shot s06.png view
cmd give 7; give r 20; give h 200; impulse 7
sleep 800
cmd +lookdown
sleep 900
cmd -lookdown
cmd +attack
sleep 150
cmd -attack
sleep 900
cmd +attack
sleep 150
cmd -attack
sleep 900
cmd +attack
sleep 150
cmd -attack
$WINDUP
sleep 1500
shot s07.png view
$STATE
cmd give h 5
sleep 300
cmd +attack
sleep 150
cmd -attack
$DOWN
sleep 2000
shot s08.png view
$STATE
$REPORT
sleep 1500
cmd +jump
sleep 200
cmd -jump
$UP
sleep 1500
shot s09.png view
$TRIP
sleep 1000
shot s10.png view
$STATE
$RESTARTED
sleep 2000
shot s11.png view
$STATE
EOF

cat > "$RUN/wide.txt" <<EOF
size 1920 1080
page $BASE/data/perspective/client/QuakeShowcase/overview
sleep 6000
$FOLLOWING
$RUNNING
sleep 3000
shot normal.png view
$SMELTER
sleep 1500
shot alarm.png view
$WINDUP
sleep 1500
shot windup.png view
$DOWN
sleep 2000
shot down.png view
$TRIP
sleep 1000
shot trip.png view
$RESTARTED
sleep 2000
shot restart.png view
EOF

QUAKE_CDP_PORT=$CDP java "$WALK" "$CHROME" "$(w "$RUN/left.txt")" "$(w "$RUN/left")" > "$RUN/left.log" 2>&1 &
LEFT=$!
QUAKE_CDP_PORT=$((CDP + 1)) java "$WALK" "$CHROME" "$(w "$RUN/right.txt")" "$(w "$RUN/right")" "$(w runs/profile-right)" > "$RUN/right.log" 2>&1 &
RIGHT=$!
QUAKE_CDP_PORT=$((CDP + 2)) java "$WALK" "$CHROME" "$(w "$RUN/wide.txt")" "$(w "$RUN/wide")" > "$RUN/wide.log" 2>&1 &
WIDE=$!

wait $LEFT $RIGHT $WIDE || true
for n in 01 02 03 04 05 06 07 08 09 10 11; do
    if [ -f "$RUN/left/s$n.png" ] && [ -f "$RUN/right/s$n.png" ]; then
        java SideBySide.java "$RUN/left/s$n.png" "$RUN/right/s$n.png" "$RUN/step-$n.png" || echo "step $n not composed"
    fi
done
grep -h "^  \|rror" "$RUN/left.log" "$RUN/right.log" "$RUN/wide.log" | cut -c1-300
ls "$RUN"
