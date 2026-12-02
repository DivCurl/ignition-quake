#!/usr/bin/env bash
# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# The Metrics page and the connection log on a test gateway, end to end:
#   1. admin only: every page and route answers 403 without the admin's cookie;
#   2. the admin's login (the setup code from the gateway's log), then the same routes answer; a
#      signed-in player's cookie and requests from another site are still refused;
#   3. X-Forwarded-For from a trusted proxy (the address the gateway sees from here) is believed,
#      every header line read from the right; from an untrusted one ignored; the admin and sign-in
#      lockouts count by the forwarded address;
#   4. real games in headless Chrome (scripts/lib/BrowserCheck.java): a signed-in player's
#      single-player game, an anonymous one in Scourge of Armagon, and a deathmatch with a host and
#      a guest who joins from its shared link; the admin ends them all; then the history (players,
#      games by mode, frame rates, maps, sessions) and the log (each page's connection, names,
#      browsers, games, maps), and the CSV;
#   5. screenshots of the pages at 1920 (PageShots.java) to media/mockups/metrics/;
#   6. the log's limits on the gateway (500 start page visits a day from one address, hammered 16
#      at a time), retention, Off and Delete All Now.
#
# Usage: spike/metrics/gateway-check.sh [CONTAINER] [PORT]
#   CONTAINER default quake-test-metrics, PORT 18111. Output in spike/metrics/build/gateway.
# DevTools ports: BrowserCheck takes free ones in 9250-9269 (so the browsers start a few seconds
# apart, each port taken before the next looks); PageShots 9265.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && (pwd -W 2>/dev/null || pwd))"   # a path Windows programs read too
NAME="${1:-quake-test-metrics}"
PORT="${2:-18111}"
OUT="$ROOT/spike/metrics/build/gateway"
SHOTS="$ROOT/media/mockups/metrics"
BASE="http://127.0.0.1:$PORT/system/quake/"
CHROME="${CHROME:-C:/Program Files/Google/Chrome/Application/chrome.exe}"
CHECK="$ROOT/scripts/lib/BrowserCheck.java"
SHOT="$ROOT/spike/metrics/PageShots.java"
PW="metrics-check-pw"
JAR="$OUT/admin.cookies"
IGN=/usr/local/bin/ignition/user-lib/quake
LOGDIR=$IGN/connections
rm -rf "$OUT"; mkdir -p "$OUT" "$SHOTS"
FAILS=0
ok() { echo "  ok   $*"; }
bad() { echo "  FAIL $*"; FAILS=$((FAILS + 1)); }
expect() { if [ "$1" = "$2" ]; then ok "$3 ($1)"; else bad "$3: $1, expected $2"; fi; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
adm() { curl -s -b "$JAR" -c "$JAR" "$@"; }
py() { python -I -c "$1"; }
dexec() { MSYS_NO_PATHCONV=1 docker exec "$NAME" sh -c "$1"; }

echo "1. Admin only (no cookie)"
for p in metrics "metrics/history?range=24h" connections connections/list connections/csv connections/state; do
    expect "$(code "$BASE$p")" 403 "GET $p"
done
for p in connections/settings connections/delete; do
    expect "$(code -X POST -d keepDays=0 "$BASE$p")" 403 "POST $p"
done
curl -s "${BASE}metrics" | grep -q 'id="adminDialog"' && ok "the 403 page offers the admin login" || bad "no login on the 403 page"
curl -s "${BASE}metrics" | grep -q '<title>Ignition Quake - Metrics</title>' && ok "its title" || bad "the 403 page's title"
curl -s "${BASE}connections" | grep -q '<title>Ignition Quake - Connections</title>' && ok "the Connections 403 page's title" || bad "the Connections 403 page's title"

echo "2. The admin's login; a player and another site refused"
setup=$(MSYS_NO_PATHCONV=1 docker logs "$NAME" 2>&1 | grep -o 'setup code for the master password[^:]*: [A-Z0-9-]*' | tail -1 | sed 's/.*: //')
adm -o /dev/null "$BASE"   # a browser id
r=$(adm -X POST --data-urlencode "code=$setup" --data-urlencode "password=$PW" "${BASE}admin/setup")
echo "$r" | grep -q '"ok":true' && ok "master password set" || { r=$(adm -X POST --data-urlencode "password=$PW" "${BASE}admin/login"); echo "$r" | grep -q '"ok":true' && ok "logged in" || bad "login: $r"; }
for p in metrics "metrics/history?range=24h" connections connections/list connections/state connections/csv; do
    expect "$(code -b "$JAR" "$BASE$p")" 200 "GET $p as the admin"
done
curl -s -b "$JAR" "$BASE" | grep -q '/metrics">\[Metrics\]' && ok "start page: [Metrics] in the stats bar for the admin" || bad "no [Metrics] link"
curl -s "$BASE" | grep -q '\[Metrics\]' && bad "[Metrics] shown to a player" || ok "no [Metrics] link for a player"
curl -s "$BASE" | grep -q 'This gateway records connections (address, time, name) for its admin.' && ok "footer notice while recording" || bad "no footer notice"
PJAR="$OUT/player.cookies"
curl -s -c "$PJAR" -b "$PJAR" -o /dev/null "$BASE"
curl -s -c "$PJAR" -b "$PJAR" -X POST -d name=Bolt -d password=bolt-pass-1 -d create=1 "${BASE}player/signin" > "$OUT/bolt.json"
grep -q quake_signin "$PJAR" && ok "a player signed in (Bolt)" || bad "player sign-in: $(cat "$OUT/bolt.json")"
for p in metrics "metrics/history?range=24h" connections/list connections/csv connections/state; do
    expect "$(code -b "$PJAR" "$BASE$p")" 403 "GET $p as a signed-in player"
done
expect "$(code -b "$PJAR" -X POST -d keepDays=0 "${BASE}connections/settings")" 403 "POST connections/settings as a player"
expect "$(code -b "$PJAR" -X POST "${BASE}connections/delete")" 403 "POST connections/delete as a player"
expect "$(code -b "$JAR" -H 'Origin: http://evil.example' "${BASE}metrics/history?range=24h")" 403 "GET history from another site's page (Origin), with the admin's cookie"
expect "$(code -b "$JAR" -H 'Sec-Fetch-Site: cross-site' "${BASE}connections/csv")" 403 "GET csv with Sec-Fetch-Site: cross-site, with the admin's cookie"
expect "$(code -b "$JAR" -H 'Origin: http://evil.example' -X POST -d keepDays=0 "${BASE}connections/settings")" 403 "POST settings from another site, with the admin's cookie"
expect "$(code -b "$JAR" -H 'Origin: http://evil.example' -X POST "${BASE}connections/delete")" 403 "POST delete from another site, with the admin's cookie"
adm "${BASE}connections/state" > "$OUT/state.json"
YOU=$(py "import json; print(json.load(open(r'$OUT/state.json'))['you'])")
echo "  the gateway sees this machine as $YOU"

echo "3. Trusted proxies and the lockouts"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST -d keepDays=30 --data-urlencode "proxies=$YOU" "${BASE}connections/settings")" 200 "trust $YOU"
curl -s -o /dev/null -H 'X-Forwarded-For: 192.168.40.12' -A 'Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0' "$BASE"
curl -s -o /dev/null -H 'X-Forwarded-For: 6.6.6.6' -H 'X-Forwarded-For: 192.168.40.14' -A 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/19.0 Safari/605.1.15' "$BASE"
# the admin lockout counts by the forwarded address: five wrong from one, then the right one from another still gets in
for i in 1 2 3 4 5; do curl -s -o /dev/null -H 'X-Forwarded-For: 192.168.40.50' -X POST -d password=wrong "${BASE}admin/login"; done
expect "$(code -H 'X-Forwarded-For: 192.168.40.50' -X POST --data-urlencode "password=$PW" "${BASE}admin/login")" 429 "admin login locked for 192.168.40.50 after five wrong"
expect "$(code -H 'X-Forwarded-For: 192.168.40.51' -X POST --data-urlencode "password=$PW" "${BASE}admin/login")" 200 "but not for 192.168.40.51 behind the same proxy"
# sign-ins too: five that find nobody from one address, then another address behind the proxy may still try
for i in 1 2 3 4 5; do curl -s -o /dev/null -H 'X-Forwarded-For: 192.168.40.60' -X POST -d name=Nobody$i -d password=nobody-pass "${BASE}player/signin"; done
expect "$(code -H 'X-Forwarded-For: 192.168.40.60' -X POST -d name=Bolt -d password=bolt-pass-1 "${BASE}player/signin")" 429 "sign-in locked for 192.168.40.60 after five misses"
expect "$(code -H 'X-Forwarded-For: 192.168.40.61' -X POST -d name=Bolt -d password=bolt-pass-1 "${BASE}player/signin")" 200 "but not for 192.168.40.61"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST -d keepDays=30 --data-urlencode 'proxies=10.99.99.99' "${BASE}connections/settings")" 200 "trust only 10.99.99.99"
curl -s -o /dev/null -H 'X-Forwarded-For: 192.168.40.13' -A 'curl/8.9.1' "$BASE"
# untrusted: the header is ignored, so 192.168.40.50's lockout doesn't reach this machine's own address
expect "$(code -b "$JAR" -H 'X-Forwarded-For: 192.168.40.50' -X POST --data-urlencode "password=$PW" "${BASE}admin/login")" 200 "an untrusted X-Forwarded-For doesn't pick another address's lockout"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST -d keepDays=30 --data-urlencode 'proxies=proxy.example.com' "${BASE}connections/settings")" 400 "a name refused"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST -d keepDays=14 -d proxies= "${BASE}connections/settings")" 400 "keepDays 14 refused"
adm -X POST -d keepDays=30 -d proxies= "${BASE}connections/settings" > /dev/null
adm "${BASE}connections/list" > "$OUT/list-proxies.json"
py "
import json
rows = json.load(open(r'$OUT/list-proxies.json'))['rows']
t = [r for r in rows if r['addr'] == '192.168.40.12']
two = [r for r in rows if r['addr'] == '192.168.40.14']
u = [r for r in rows if r['ua'].startswith('Other (curl')]
print('  ok   trusted: 192.168.40.12 via ' + t[0]['via'] + ', ' + t[0]['ua'] if t and t[0]['via'] == '$YOU' else '  FAIL trusted proxy row: ' + str(t))
print('  ok   two header lines: the rightmost, 192.168.40.14 (' + two[0]['ua'] + '), not 6.6.6.6' if two and not any(r['addr'] == '6.6.6.6' for r in rows) else '  FAIL two lines: ' + str(two))
print('  ok   untrusted: the header ignored, ' + u[0]['addr'] + ' (' + u[0]['ua'] + ')' if u and u[0]['addr'] == '$YOU' and not u[0]['via'] and not any(r['addr'] == '192.168.40.13' for r in rows) else '  FAIL untrusted row: ' + str(u))
" | tee -a "$OUT/py.txt"

echo "4. Real games: two single-player games and a deathmatch"
since=$(date -u +%Y-%m-%dT%H:%M:%SZ)
SIGNIN="(()=>{const x=new XMLHttpRequest();x.open('POST','/system/quake/player/signin',false);x.setRequestHeader('Content-Type','application/x-www-form-urlencoded');x.send('name=Atlas&password=atlas-pass-1&create=1');return x.status})()"
java "$CHECK" "$CHROME" "$BASE" 55 "$OUT/atlas.png" --gpu --window 1280,800 \
    --run "2|$SIGNIN;;3|document.getElementById('spStart').click()" --eval "JSON.stringify(Module.quakeStats)" > "$OUT/atlas.log" 2>&1 &
A=$!
sleep 6   # BrowserCheck picks a free DevTools port: one Chrome up before the next looks
java "$CHECK" "$CHROME" "$BASE" 55 "$OUT/anon.png" --gpu --window 1280,800 \
    --run "2|(()=>{const g=document.getElementById('spGame');g.value='hipnotic';g.dispatchEvent(new Event('change'));return g.value})();;3|document.getElementById('spStart').click()" \
    --eval "JSON.stringify(Module.quakeStats)" > "$OUT/anon.log" 2>&1 &
B=$!
sleep 6
java "$CHECK" "$CHROME" "$BASE" 75 "$OUT/host.png" --gpu --window 1280,800 \
    --run "2|(()=>{const n=document.getElementById('player');n.value='Host1';n.dispatchEvent(new Event('input'));const m=document.getElementById('mpMap');m.value='dm1';return m.value})();;3|document.getElementById('mpHost').click()" \
    --eval "JSON.stringify(Module.quakeStats)" > "$OUT/host.log" 2>&1 &
C=$!
id=""
for i in $(seq 1 60); do
    id=$(adm "${BASE}health" | py "import json,sys; g=json.load(sys.stdin)['running']; m=[x['id'] for x in g if x['mode']=='Deathmatch']; print(m[0] if m else '')" 2>/dev/null)
    [ -n "$id" ] && break
    sleep 2
done
echo "  match: ${id:-none}"
java "$CHECK" "$CHROME" "${BASE}join?match=$id" 50 "$OUT/guest.png" --gpu --window 1280,800 \
    --run "2|document.getElementById('joinName').value='Guest2';;3|document.getElementById('joinBtn').click()" \
    --eval "JSON.stringify(Module.quakeStats)" > "$OUT/guest.log" 2>&1 &
D=$!
sleep 40
adm "${BASE}health" > "$OUT/health-playing.json"
py "
import json
g = json.load(open(r'$OUT/health-playing.json'))['running']
print('  playing: ' + ', '.join('%s %s %s (%d pages)' % (x['mode'], x['game'], x['map'], x['pages']) for x in g))
"
wait $A $B $C $D
grep -h "^eval:" "$OUT"/{atlas,anon,host,guest}.log | cut -c1-200 | sed 's/^/  /'
echo "  the admin ends every game"
for g in $(adm "${BASE}health" | py "import json,sys; print(' '.join(x['id'] for x in json.load(sys.stdin)['running']))"); do
    adm -o /dev/null -w "  ended ${g:0:8}: %{http_code}\n" -X POST -d "game=$g" "${BASE}admin/end"
done
echo "  waiting 80 s: the minute's row, the games' ends, the sessions' and connections' minute of grace"
sleep 80
adm "${BASE}metrics/history?range=24h" > "$OUT/history-24h.json"
adm "${BASE}metrics/history?range=7d" > "$OUT/history-7d.json"
adm "${BASE}metrics/history?range=30d" > "$OUT/history-30d.json"
adm "${BASE}metrics/history?range=1y" > "$OUT/history-1y.json"
adm "${BASE}connections/list" > "$OUT/list-games.json"
adm -o "$OUT/connections.csv" -D "$OUT/csv.headers" "${BASE}connections/csv?tz=America/New_York"
py "
import json, csv, io
def chk(ok, what): print(('  ok   ' if ok else '  FAIL ') + what)
h = json.load(open(r'$OUT/history-24h.json')); s = h['summary']
chk(len(h['t']) == 1440, '24h: %d points' % len(h['t']))
for r in ('7d', '30d', '1y'):
    x = json.load(open(r'$OUT/history-%s.json' % r))
    chk(x['range'] == r and len(x['t']) > 0 and len(x['t']) == len(x['players']), '%s: %d points, step %d s' % (r, len(x['t']), x['step']))
chk(s['peak'] >= 3, 'peak players %s' % s['peak'])
chk(max(v or 0 for v in h['games']) >= 2, 'games at once up to %s' % max(v or 0 for v in h['games']))
chk(s['games'].get('single', 0) >= 2 and s['games'].get('match', 0) >= 1, 'games ended by mode %s' % s['games'])
maps = {m['map']: m for m in h['maps']}
chk('start' in maps and 'hipnotic/start' in maps and 'dm1' in maps, 'maps %s' % [(m['map'], m['title'], m['games'], m['minutes']) for m in h['maps']])
chk(bool(maps.get('dm1', {}).get('title')), 'dm1 titled %r' % maps.get('dm1', {}).get('title'))
chk(s['sessionCount'] >= 4, 'sessions %s, median %s min, longest %s' % (s['sessionCount'], s['sessionMedian'], s['sessionLongest']))
chk(s['fps50'] is not None and s['fps50'] > 10, 'frame rate median %s, slowest 5%% %s' % (s['fps50'], s['fps5']))
chk(s['playMinutes'] >= 1, 'play time %s min' % s['playMinutes'])
chk(max(v or 0 for v in h['servers']) > 0, 'game servers CPU up to %s%%' % max(v or 0 for v in h['servers']))
chk(h['store']['bytes'] > 0, 'store %d bytes' % h['store']['bytes'])
print('  stalls %s, heap %s/%s MB, gc %s%%' % (s['stalls'], s['heapMB'], s['heapMaxMB'], s['gcPercent']))
rows = json.load(open(r'$OUT/list-games.json'))['rows']
games = [r for r in rows if r['game'] != 'start']
by = {r['name']: r for r in games}
chk(sorted(by) == ['Anonymous', 'Atlas', 'Guest2', 'Host1'], 'game connections: %s' % sorted((r['name'], r['game'], r['mode']) for r in games))
want = {'Atlas': ('single', 'id1', True), 'Anonymous': ('single', 'hipnotic', False), 'Host1': ('match', 'deathmatch', False), 'Guest2': ('match', 'deathmatch', False)}
for n, (g, mode, signed) in want.items():
    r = by.get(n)
    chk(r is not None and r['game'] == g and r['mode'] == mode and r['signed'] == signed and r['t1'] is not None and not r['open']
        and r['ua'].startswith('Chrome') and r['addr'] and r['map'],
        '%s: %s %s, %s s, %s, %s, map %s%s' % (n, r and r['game'], r and r['mode'], r and r['t1'] and (r['t1'] - r['t0']) // 1000, r and r['addr'], r and r['ua'], r and r['map'], r and r['lastMap'] and ' to ' + r['lastMap'] or ''))
chk(by.get('Host1', {}).get('match') == by.get('Guest2', {}).get('match') == '$id'[:8], 'host and guest in match ' + '$id'[:8])
visits = [r for r in rows if r['game'] == 'start']
chk(len(visits) >= 4, 'start page visits: %d' % len(visits))
text = open(r'$OUT/connections.csv', encoding='utf-8-sig').read()
cs = list(csv.reader(io.StringIO(text)))
chk(cs[0][:4] == ['Start', 'End', 'Seconds', 'Name'] and len(cs) - 1 == len(rows), 'CSV: %d rows (the list: %d), columns %s' % (len(cs) - 1, len(rows), cs[0]))
hm = [c for c in cs if len(c) > 9 and c[3] == 'Host1']
chk(hm and hm[0][8] == 'Match' and hm[0][9] == 'Deathmatch' and hm[0][11] == 'dm1' and hm[0][13] == 'America/New_York', 'CSV row: %s' % (hm[0] if hm else None))
an = [c for c in cs if len(c) > 9 and c[3] == 'Anonymous' and c[8] == 'Single Player']
chk(an and an[0][9] == 'Scourge of Armagon', 'CSV anonymous row: %s' % (an[0] if an else None))
" | tee -a "$OUT/py.txt"
grep -i "content-disposition" "$OUT/csv.headers" | sed 's/^/  /'
MSYS_NO_PATHCONV=1 docker logs --since "$since" "$NAME" > "$OUT/gateway.log" 2>&1
n=$(grep -c "192\.168\.40\." "$OUT/gateway.log")
expect "$n" 0 "the forwarded addresses in the gateway's log"
grep -i "exception\|error" "$OUT/gateway.log" | grep -i "history\|connection\|metric" | head -5

echo "5. Screenshots (1920)"
login="eval:fetch('/system/quake/admin/login',{method:'POST',body:new URLSearchParams({password:'$PW'})}).then(r=>r.status)"
grab="eval:fetch('/system/quake/metrics/history?range=24h').then(r=>r.json()).then(j=>{window.__d=j;return j.t.length})"
hover="eval:(()=>{const s=document.querySelector('#mxPlayers svg');const r=s.querySelector('rect[fill=transparent]');const b=r.getBoundingClientRect();const d=window.__d;let i=0,m=-1;d.players.forEach((v,k)=>{if(v!=null&&v>=m){m=v;i=k}});const x=b.left+b.width*(d.t[i]-d.t[0])/(d.t[d.t.length-1]-d.t[0]);r.dispatchEvent(new MouseEvent('mousemove',{clientX:x,clientY:b.top+20,bubbles:true}));return 'hover '+i})()"
QUAKE_CHROME_GPU=1 QUAKE_CDP_PORT=9265 QUAKE_WINDOW=1920,1080 java "$SHOT" "$CHROME" "$SHOTS" \
    "go:${BASE}metrics" wait:3 shot:1-admin-only-1920 \
    "go:$BASE" wait:3 "$login" "go:${BASE}metrics" wait:4 "$grab" "$hover" wait:1 shot:2-metrics-24h-1920 \
    "eval:document.querySelector('[data-range=\"7d\"]').click();1" wait:3 shot:3-metrics-7d-1920 \
    "eval:document.getElementById('mxTable').click();1" wait:2 shot:4-metrics-table-1920 \
    "go:${BASE}connections" wait:4 shot:5-connections-1920 \
    "go:$BASE" wait:4 shot:6-start-1920 \
    "eval:window.openAdminSettings();1" wait:3 "eval:document.getElementById('sConn').scrollIntoView({block:'center'});1" wait:1 shot:7-admin-settings-1920 \
    > "$OUT/shots.log" 2>&1
grep -c "^screenshot" "$OUT/shots.log" | sed 's/^/  screenshots: /'
grep "eval:" "$OUT/shots.log" | sed 's/^/  /'

echo "6. Limits (a hammer), retention, Off, Delete All Now"
before=$(adm "${BASE}connections/state" | py "import json,sys; j=json.load(sys.stdin); print(j['count'], j['refused'])")
t0=$(date +%s)
seq 1 520 | xargs -P 16 -I{} curl -s -o /dev/null -A 'curl/8.9.1' "$BASE"   # a new browser each time: no cookie
t1=$(date +%s)
after=$(adm "${BASE}connections/state" | py "import json,sys; j=json.load(sys.stdin); print(j['count'], j['refused'])")
py "
b = [int(x) for x in '$before'.split()]; a = [int(x) for x in '$after'.split()]
visits = a[0] - b[0]
print(('  ok   ' if visits < 500 and a[1] - b[1] >= 20 and visits + a[1] - b[1] == 520 else '  FAIL ') + '520 cookie-less visits from one address, 16 at a time ($((t1 - t0)) s): %d more recorded (the address\'s earlier visits today count too), %d refused' % (visits, a[1] - b[1]))
" | tee -a "$OUT/py.txt"
expect "$(code -b "$JAR" "${BASE}")" 200 "the start page still answers after the hammer"
old=$(date -d '-40 days' +%Y-%m-%d)
dexec "echo '{\"id\":\"old\",\"t0\":1}' > $LOGDIR/$old.jsonl"
adm -o /dev/null -X POST -d keepDays=30 -d proxies= "${BASE}connections/settings"
dexec "test -f $LOGDIR/$old.jsonl" && bad "30 days: the 40-day-old file is still there" || ok "30 days: the 40-day-old file deleted"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST -d keepDays=0 -d proxies= "${BASE}connections/settings")" 200 "Off"
dexec "echo '{\"id\":\"old\",\"t0\":1}' > $LOGDIR/$old.jsonl"
before=$(adm "${BASE}connections/state" | py "import json,sys; print(json.load(sys.stdin)['count'])")
curl -s -o /dev/null -A 'Mozilla/5.0 Off-check' "$BASE"
curl -s "$BASE" | grep -q 'records connections' && bad "Off: the notice is still on the start page" || ok "Off: no notice on the start page"
sleep 20
dexec "test -f $LOGDIR/$old.jsonl" && ok "Off: nothing deleted" || bad "Off: the old file was deleted"
after=$(adm "${BASE}connections/state" | py "import json,sys; print(json.load(sys.stdin)['count'])")
expect "$after" "$before" "Off: a new visit isn't recorded (connections)"
expect "$(adm -o /dev/null -w '%{http_code}' -X POST "${BASE}connections/delete")" 200 "Delete All Now"
n=$(dexec "ls $LOGDIR | wc -l")
expect "$n" 0 "the connections folder is empty"
adm -o /dev/null -X POST -d keepDays=30 -d proxies= "${BASE}connections/settings"
curl -s "$BASE" | grep -q 'records connections' && ok "on again: the notice is back" || bad "on again: no notice"
dexec "ls -la $IGN/metrics/history/" | sed 's/^/  /'

echo
F=$((FAILS + $(cat "$OUT/py.txt" 2>/dev/null | grep -c FAIL)))
[ -s "$OUT/py.txt" ] || F=$((F + 1))
[ "$F" = 0 ] && echo PASS || echo "FAIL: $F"
