# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# The module behind a real reverse proxy: nginx (quake-test-nginx, host port 18114) in front of
# quake-test-proxy (18113), on the network quake-test-proxynet with two client containers
# (quake-test-client1 .21, client2 .22). For each nginx variant, with the proxy trusted and not:
# the start page, the address the gateway sees (forged X-Forwarded-For too), same-origin POSTs from
# the host (port 18114) and a client (port 80), a cross-site Origin and a forged X-Forwarded-Host,
# the network's WebSocket for a real game; then lockouts per client and the connection log. Prints
# a line per check, and "failed N" at the end (the results also go to quake-proxy-results.json in the
# temp folder).
#
# Setup (Git Bash, from the repository; MSYS_NO_PATHCONV=1 for the docker cp):
#   docker network create --subnet 172.31.253.0/24 quake-test-proxynet
#   scripts/setup-ignition-container.sh quake-test-proxy --port 18113 -y
#   docker network connect --ip 172.31.253.5 quake-test-proxynet quake-test-proxy
#   docker run -d --name quake-test-nginx --network quake-test-proxynet --ip 172.31.253.10 -p 18114:80 nginx:1.27.5-alpine
#   for i in 1 2; do docker run -d --name quake-test-client$i --network quake-test-proxynet \
#     --ip 172.31.253.2$i python:3.13-alpine sleep infinity; docker cp spike/proxy/pc.py quake-test-client$i:/pc.py; done
#   docker create --name quake-test-haproxy --network quake-test-proxynet --ip 172.31.253.11 haproxy:3.0.5-alpine   (for --haproxy)
#   docker cp spike/proxy/haproxy.cfg quake-test-haproxy:/usr/local/etc/haproxy/haproxy.cfg; docker start quake-test-haproxy
# Usage: python -I spike/proxy/proxytest.py [VARIANT...] [--no-lockouts] [--long] [--haproxy]   (the lockouts hold 5 minutes)
# --long: a long forged X-Forwarded-For and a long User-Agent through nginx; --haproxy: the forged
# X-Forwarded-For through HAProxy, which adds a line of its own rather than append to the client's.
# Then spike/proxy/browsertest.py plays a game through each variant.
# Afterwards: docker rm -f quake-test-nginx quake-test-haproxy quake-test-client1 quake-test-client2 quake-test-proxy;
# docker network rm quake-test-proxynet
import json, os, re, secrets, subprocess, sys, tempfile, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import pc  # noqa: E402

ADMIN_PW = "proxy-test-pw-1"
PLAY_PW = "play-proxy-123"
NGINX_IP, C1, C2 = "172.31.253.10", "172.31.253.21", "172.31.253.22"
HG = "http://127.0.0.1:18113/system/quake/"        # the host, straight to the gateway
HN = "http://127.0.0.1:18114/system/quake/"        # the host, through nginx
CN = "http://quake-test-nginx/system/quake/"       # a client container, through nginx (port 80)
CG = "http://quake-test-proxy:8088/system/quake/"  # a client container, straight to the gateway
ORIGIN_HG, ORIGIN_HN, ORIGIN_CN = "http://127.0.0.1:18113", "http://127.0.0.1:18114", "http://quake-test-nginx"
WS = "ws://127.0.0.1:18114/system/quake-net?game="
VARIANTS = {
    "default": "",
    "xfh": "        proxy_set_header X-Forwarded-Host $host;",
    "host": "        proxy_set_header Host $host;",
    "http_host": "        proxy_set_header Host $http_host;",
    "host_xfh": "        proxy_set_header Host $host;\n        proxy_set_header X-Forwarded-Host $http_host;",
    "recommended": "        proxy_set_header Host $http_host;\n        proxy_set_header X-Forwarded-Host $http_host;",
}


def passes(variant, trusted, port80):
    """Whether the page's own origin should pass: the browser's Host with its port, or what a
    trusted proxy says (its X-Forwarded-Host). A host without a port is the default port (80 here)."""
    if variant in ("http_host", "recommended"):
        return True
    if variant == "default":
        return False   # Host is the upstream's name, and no X-Forwarded-Host
    if variant == "xfh":
        return trusted and port80   # X-Forwarded-Host is $host, without the port
    if variant == "host":
        return port80               # $host drops the port: the default port alone, trusted or not
    return trusted or port80        # host_xfh: X-Forwarded-Host ($http_host) from a trusted proxy


results = []
fails = 0


def env():
    return dict(os.environ, MSYS_NO_PATHCONV="1")


def run(where, reqs):
    if where == "host":
        return [pc.one(r) for r in reqs]
    out = subprocess.run(["docker", "exec", where, "python", "-I", "/pc.py", json.dumps(reqs)],
                         capture_output=True, text=True, env=env())
    if out.returncode != 0:
        raise RuntimeError(out.stderr)
    return json.loads(out.stdout)


def req(where, m, u, h=None, d=None):
    return run(where, [{"m": m, "u": u, "h": h or {}, "d": d}])[0]


def record(variant, trust, what, got, want):
    global fails
    ok = want is None or got == want
    if not ok:
        fails += 1
    results.append(dict(variant=variant, trust=trust, what=what, got=got, want=want, ok=ok))
    print("%-4s %-11s %-7s %-62s %s%s" % ("ok" if ok else "FAIL", variant, trust, what, got,
                                         "" if want is None or ok else "  (expected %s)" % (want,)), flush=True)


def nginx(variant):
    conf = open(os.path.join(HERE, "nginx.conf.in")).read().replace("VARIANT_LINES", VARIANTS[variant])
    path = os.path.join(tempfile.gettempdir(), "quake-proxy-default.conf")
    open(path, "w", newline="\n").write(conf)
    subprocess.run(["docker", "cp", path, "quake-test-nginx:/etc/nginx/conf.d/default.conf"], check=True, env=env())
    subprocess.run(["docker", "exec", "quake-test-nginx", "nginx", "-s", "reload"], check=True, capture_output=True, env=env())
    time.sleep(1.5)


def login():
    logs = subprocess.run(["docker", "logs", "quake-test-proxy"], capture_output=True, text=True, env=env())
    codes = re.findall(r"setup code[^:]*: ([A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4})", logs.stdout + logs.stderr)
    r = req("host", "POST", HG + "admin/setup", d="code=%s&password=%s" % (codes[-1] if codes else "", ADMIN_PW))
    if "quake_admin" not in r["c"]:
        r = req("host", "POST", HG + "admin/login", d="password=" + ADMIN_PW)
    if "quake_admin" not in r["c"]:
        raise RuntimeError("admin login failed: %s" % r)
    return {"Cookie": "quake_admin=" + r["c"]["quake_admin"]}


AC = login()
st = json.loads(req("host", "GET", HG + "admin/state", AC)["b"])


def trust(on):
    r = req("host", "POST", HG + "connections/settings", AC, "keepDays=30&proxies=" + (NGINX_IP if on else ""))
    assert r["s"] == 200, r


def play(required):
    r = req("host", "POST", HG + "admin/settings", AC, "maxGames=%s&idleMinutes=%s&savesKeptDays=%s&playRequired=%s&playPassword=%s"
            % (st["maxGames"], st["idleMinutes"], st["savesKeptDays"], "true" if required else "false", PLAY_PW if required else ""))
    assert r["s"] == 200, r


def auth(where, base, pw, h=None):
    return req(where, "POST", base + "auth", h, "password=" + pw)["s"]


def you(where, base, extra=None):
    j = json.loads(req(where, "GET", base + "connections/state", dict(AC, **(extra or {})))["b"])
    return j["you"] + (" via " + j["via"] if j["via"] else "")


def code(got):
    """A POST's status as the matrix shows it: "403" when refused, else "passed"."""
    return "403" if got == 403 else "passed"


# Imported (browsertest.py): the login and helpers alone, no checks
MAIN = __name__ == "__main__"
only = ([a for a in sys.argv[1:] if not a.startswith("--")] or list(VARIANTS)) if MAIN else []
for variant in only:
    nginx(variant)
    for on in (False, True):
        t = "trusted" if on else "not"
        trust(on)
        bid = secrets.token_hex(16)
        ck = {"Cookie": "quake_player=" + bid}
        want18114 = "passed" if passes(variant, on, False) else "403"
        want80 = "passed" if passes(variant, on, True) else "403"
        r = req("host", "GET", HN, ck)
        record(variant, t, "GET start page via nginx", "%d%s" % (r["s"], "" if "ignition quake" in r["b"].lower() else " (no title)"), "200")
        # The address the gateway sees
        record(variant, t, "address: client1 via nginx", you("quake-test-client1", CN), C1 + " via " + NGINX_IP if on else NGINX_IP)
        record(variant, t, "address: client1 via nginx, XFF 203.0.113.9 forged",
               you("quake-test-client1", CN, {"X-Forwarded-For": "203.0.113.9"}), C1 + " via " + NGINX_IP if on else NGINX_IP)
        record(variant, t, "address: client1 straight, XFF forged", you("quake-test-client1", CG, {"X-Forwarded-For": "203.0.113.9"}), C1)
        # Same-origin POSTs: the page's origin is where the browser addressed nginx
        record(variant, t, "POST player/signout, Origin :18114",
               code(req("host", "POST", HN + "player/signout", dict(ck, Origin=ORIGIN_HN), "")["s"]), want18114)
        record(variant, t, "POST player/signin (asks), Origin :18114",
               code(req("host", "POST", HN + "player/signin", dict(ck, Origin=ORIGIN_HN),
                        "name=Proxy%s&password=proxy-pw-%s" % (variant[:3], bid[:8]))["s"]), want18114)
        record(variant, t, "POST start (no such game: 400), Origin :18114",
               code(req("host", "POST", HN + "start", dict(ck, Origin=ORIGIN_HN), "game=nope")["s"]), want18114)
        record(variant, t, "POST start, client1, Origin quake-test-nginx (port 80)",
               code(req("quake-test-client1", "POST", CN + "start", dict(ck, Origin=ORIGIN_CN), "game=nope")["s"]), want80)
        record(variant, t, "POST player/signout, Origin evil.example",
               code(req("host", "POST", HN + "player/signout", dict(ck, Origin="http://evil.example"), "")["s"]), "403")
        # A client's own X-Forwarded-Host: nginx passes it on unless it sets the header itself, and
        # only a trusted proxy's is believed (browsers can't send it cross-site without a preflight)
        believed = on and variant in ("default", "host", "http_host")
        record(variant, t, "POST start, Origin evil + forged X-Forwarded-Host",
               code(req("host", "POST", HN + "start", dict(ck, **{"Origin": "http://evil.example", "X-Forwarded-Host": "evil.example"}),
                        "game=nope")["s"]), "passed" if believed else "403")
        # The network's WebSocket for a real game, started straight at the gateway by this browser
        g = req("host", "POST", HG + "start", dict(ck, Origin=ORIGIN_HG), "game=id1&map=start&name=Proxy")
        game = json.loads(g["b"]).get("game") if g["s"] == 200 else None
        if game is None:
            record(variant, t, "start a game straight at the gateway", "%d %s" % (g["s"], g["b"][:80]), "200")
            continue
        w = req("host", "WS", WS + game, dict(ck, Origin=ORIGIN_HN))
        record(variant, t, "WebSocket, Origin :18114", "refused" if w["first"].startswith("text error") else "%d accepted" % w["s"],
               "101 accepted" if want18114 == "passed" else "refused")
        w = req("host", "WS", WS + game, dict(ck, Origin="http://evil.example"))
        record(variant, t, "WebSocket, Origin evil.example", "refused" if w["first"].startswith("text error") else "%d accepted" % w["s"], "refused")
        req("host", "POST", HG + "end", dict(ck, Origin=ORIGIN_HG), "game=" + game)

# Long headers: a forged X-Forwarded-For past 4 KB can't hide the proxy's own entry, and a long
# User-Agent costs the gateway no more than a short one
if MAIN and "--long" in sys.argv:
    nginx("recommended")
    trust(True)
    forged = ", ".join(["203.0.113.9"] * 400) + ", 203.0.113.77"
    record("long", "trusted", "address: client1 via nginx, 5 KB XFF forged",
           you("quake-test-client1", CN, {"X-Forwarded-For": forged}), C1 + " via " + NGINX_IP)

    def timed(ua, n=10):
        t0 = time.time()
        codes = {req("host", "GET", HN, {"User-Agent": ua})["s"] for _ in range(n)}
        return codes, (time.time() - t0) * 1000 / n

    timed("warm-up/1.0", 3)
    short_codes, short_ms = timed("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/142.0.0.0 Safari/537.36")
    long_codes, long_ms = timed("Mozilla/5.0 x Version/" + "1" * 7000 + "x")
    record("long", "trusted", "GET start page via nginx, 7,000-digit User-Agent", sorted(long_codes), [200])
    print("     long User-Agent %.0f ms a request, a short one %.0f ms" % (long_ms, short_ms))
    record("long", "trusted", "7,000-digit User-Agent costs under 50 ms more", long_ms < short_ms + 50, True)
    trust(False)

# HAProxy's option forwardfor adds a line of its own after the client's: a long forged first line
# must not push it out
if MAIN and "--haproxy" in sys.argv:
    HAPROXY_IP = "172.31.253.11"
    CH = "http://quake-test-haproxy/system/quake/"
    r = req("host", "POST", HG + "connections/settings", AC, "keepDays=30&proxies=" + HAPROXY_IP)
    assert r["s"] == 200, r
    record("haproxy", "trusted", "address: client1 via HAProxy", you("quake-test-client1", CH), C1 + " via " + HAPROXY_IP)
    record("haproxy", "trusted", "address: client1 via HAProxy, XFF forged",
           you("quake-test-client1", CH, {"X-Forwarded-For": "203.0.113.77"}), C1 + " via " + HAPROXY_IP)
    forged = ", ".join(["203.0.113.9"] * 400) + ", 203.0.113.77"
    record("haproxy", "trusted", "address: client1 via HAProxy, 5 KB XFF forged",
           you("quake-test-client1", CH, {"X-Forwarded-For": forged}), C1 + " via " + HAPROXY_IP)
    trust(False)

if MAIN and "--no-lockouts" not in sys.argv:
    nginx("recommended")
    for on in (True, False):
        t = "trusted" if on else "not"
        trust(on)
        play(True)
        codes = [auth("quake-test-client1", CN, "wrong-%d-guess" % i) for i in range(5)]
        record("lockout", t, "client1 via nginx: five wrong play passwords", ",".join(map(str, codes)), "401,401,401,401,401")
        record("lockout", t, "client1 via nginx: a sixth guess", auth("quake-test-client1", CN, "sixth-guess"), 429)
        record("lockout", t, "client2 via nginx: the right password", auth("quake-test-client2", CN, PLAY_PW), 200 if on else 429)
        if on:   # client1 is locked out by its own address: a forged X-Forwarded-For doesn't help
            record("lockout", t, "client1 straight, XFF forged: the right password",
                   auth("quake-test-client1", CG, PLAY_PW, {"X-Forwarded-For": "198.51.100.7"}), 429)
            record("lockout", t, "client1 via nginx, XFF forged: the right password",
                   auth("quake-test-client1", CN, PLAY_PW, {"X-Forwarded-For": "198.51.100.7"}), 429)
        play(False)
    # The connection log: client2's visit through nginx (trusted) is logged with its address
    trust(True)
    req("quake-test-client2", "GET", CN, {"Cookie": "quake_player=" + secrets.token_hex(16)})
    rows = json.loads(req("host", "GET", HG + "connections/list?address=" + C2 + "&limit=5", AC)["b"]).get("rows", [])
    record("log", "trusted", "connection log: client2's start page visit",
           rows[0]["addr"] + " via " + rows[0]["via"] if rows else "none", C2 + " via " + NGINX_IP)

if MAIN:
    json.dump(results, open(os.path.join(tempfile.gettempdir(), "quake-proxy-results.json"), "w"), indent=1)
    print("failed", fails)
    sys.exit(1 if fails else 0)
