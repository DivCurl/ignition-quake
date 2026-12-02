# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# A real game through nginx in headless Chrome (the machine's GPU; scripts/lib/BrowserCheck.java,
# DevTools on a free port in 9250-9269), per nginx variant, with the proxy trusted and not. The
# start page through nginx (port 18114), its own Start button starts the game (pop-ups refused, so
# the game plays in the same tab), the play page runs about 45 s with a few seconds of walking; the
# page's WebSockets and failed or non-GET requests are recorded by an init script. Prints one line
# per run, "plays" or "refused", against what each setup should do (as proxytest.py's passes()).
#
# Setup as proxytest.py. Usage: python -I spike/proxy/browsertest.py [VARIANT[:trusted|:not]...]
# (default: every variant trusted, and every variant not)
import json, os, re, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
ARGS = sys.argv[1:]
sys.path.insert(0, HERE)
import proxytest as pt  # noqa: E402  (logs in; imported, it runs no checks of its own)

CHROME = "C:/Program Files/Google/Chrome/Application/chrome.exe"
INIT = r"""(() => {
  window.open = () => null;
  const W = window.WebSocket; window.__ws = [];
  window.WebSocket = class extends W { constructor(u, p) { super(u, p); const r = {u: String(u).replace(/^.*\/system\//, '').slice(0, 40), ev: [], n: 0}; window.__ws.push(r);
    this.addEventListener('open', () => r.ev.push('open'));
    this.addEventListener('close', e => r.ev.push('close ' + e.code));
    this.addEventListener('message', () => r.n++); } };
  const F = window.fetch; window.__fx = [];
  window.fetch = function (...a) { const u = String(a[0] && a[0].url || a[0]); const m = (a[1] && a[1].method) || (a[0] && a[0].method) || 'GET';
    return F.apply(this, a).then(r => { if (m !== 'GET' || r.status >= 400) window.__fx.push(r.status + ' ' + m + ' ' + u.replace(/^.*\/system\//, '').slice(0, 40)); return r; }); };
})();"""
# BrowserCheck prints a value up to its first closing brace: a plain string, its parts by " | "
EVAL = ("(() => { const w = (window.__ws || []).find(r => r.u.startsWith('quake-net'));"
        " return [location.pathname, w ? w.ev.join(' ') : 'none', w ? w.n : 0, (window.__fx || []).slice(-4).join('; ')].join(' | '); })()")
KEYS = "40:w:2000,43:ArrowLeft:800,44:Control:600"

runs = []
for a in ARGS or [v + ":trusted" for v in pt.VARIANTS] + [v + ":not" for v in pt.VARIANTS]:
    v, _, t = a.partition(":")
    runs.append((v, t != "not"))

fails = 0
for variant, on in runs:
    pt.nginx(variant)
    pt.trust(on)
    png = os.path.join(tempfile.gettempdir(), "quake-proxy-%s-%s.png" % (variant, "trusted" if on else "not"))
    cmd = ["java", os.path.join(ROOT, "scripts", "lib", "BrowserCheck.java"), CHROME, pt.HN, "60", png, "--gpu", "--quiet",
           "--window", "1280,720", "--init", INIT, "--run", "6|document.getElementById('spStart').click();",
           "--keys", KEYS, "--eval", EVAL]
    r = subprocess.run(cmd, capture_output=True, text=True, env=pt.env(), timeout=240)
    m = re.search(r"^eval: (.*)$", r.stdout, re.M)
    try:
        path, events, msgs, fx = json.loads(m.group(1)).split(" | ")
    except Exception:
        path, events, msgs, fx = "", "none", "0", (r.stdout + r.stderr)[-300:]
    played = path.endswith("/play") and events.startswith("open") and int(msgs) > 100
    want = pt.passes(variant, on, False)
    ok = played == want
    fails += 0 if ok else 1
    print("%-4s %-11s %-7s %-7s %s, socket %s, %s messages; %s" % ("ok" if ok else "FAIL", variant, "trusted" if on else "not",
          "plays" if played else "refused", path, events, msgs, fx), flush=True)
    for g in json.loads(pt.req("host", "GET", pt.HG + "health", pt.AC)["b"]).get("running", []):   # end the game
        pt.req("host", "POST", pt.HG + "admin/end", pt.AC, "game=" + g["id"])
print("failed", fails)
sys.exit(1 if fails else 0)
