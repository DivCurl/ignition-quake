# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# TIC-101's walk in numbers, from loop.sh's state.jsonl (the demo's state 4 times a second): each
# phase's time, PV's range against SP, time in the band, WINDUP, the alarms, and the 2-minute scores
# (the player's against the PID twin's) when the phase ended.
#
#   python -I spike/demo/loop-summary.py runs/loop/state.jsonl
import json
import sys

rows = []
for line in open(sys.argv[1], encoding="utf-8"):
    try:
        r = json.loads(line)
    except ValueError:
        continue
    if r.get("s") and r["s"].get("mirror"):
        rows.append((r["t"], r["s"]["mirror"], [a["path"] for a in (r["s"].get("alarm") or {}).get("alarms", [])]))
if not rows:
    sys.exit("no state")
t0 = rows[0][0]
phase, start, cur = None, 0, []


def report(name, part):
    if not part:
        return
    m = [p[1] for p in part]
    inband = sum(1 for x in m if abs(x["pv"] - x["sp"]) <= x["band"]) * 100.0 / len(m)
    dev = max(abs(x["pv"] - x["sp"]) for x in m)
    al = sorted({a for p in part for a in p[2]})
    last = m[-1]
    print("%-9s %5.0f-%5.0f s  PV %.1f..%.1f (SP %s)  in band %3.0f %%  max |e| %.1f  windup %3.0f %%  IAE %s/%s  tol %s/%s  %s" % (
        name, part[0][0] - t0, part[-1][0] - t0, min(x["pv"] for x in m), max(x["pv"] for x in m),
        "/".join("%g" % v for v in sorted({x["sp"] for x in m})), inband, dev, sum(1 for x in m if x["windup"]) * 100.0 / len(m),
        last["iae"], last["iaePid"], last["inTol"], last["inTolPid"], ", ".join(al) or "no alarms"))


for t, m, al in rows:
    p = "waiting" if m["mode"] != "MAN: PLAYER" else "windup" if m["windup"] else "alarm" if al else "holding"
    if p != phase:
        report(phase, cur)
        phase, cur = p, []
    cur.append((t, m, al))
report(phase, cur)
