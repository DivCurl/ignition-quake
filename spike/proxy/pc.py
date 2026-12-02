# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# HTTP requests for the proxy test (proxytest.py), made from wherever this runs (the host, or a client container).
# argv[1]: a JSON list of {"m": method, "u": url, "h": {headers}, "d": form body}; "m": "WS" makes a
# WebSocket handshake. Prints a JSON list of {"s": status, "b": body (cut), "c": {cookie: value}}; a
# WebSocket's also has "first": what the server sent first within 2 s ("text error:...", "close CODE",
# "binary", or "nothing": the network refuses in-band, with an error text, after the handshake).
import base64, json, os, socket, sys, urllib.error, urllib.parse, urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def ws(url, headers):
    p = urllib.parse.urlsplit(url)
    s = socket.create_connection((p.hostname, p.port or 80), timeout=15)
    key = base64.b64encode(os.urandom(16)).decode()
    lines = ["GET %s?%s HTTP/1.1" % (p.path, p.query), "Host: %s" % p.netloc, "Upgrade: websocket",
             "Connection: Upgrade", "Sec-WebSocket-Key: " + key, "Sec-WebSocket-Version: 13"]
    lines += ["%s: %s" % kv for kv in headers.items()]
    s.sendall(("\r\n".join(lines) + "\r\n\r\n").encode())
    data = b""
    while b"\r\n\r\n" not in data:
        chunk = s.recv(4096)
        if not chunk:
            break
        data += chunk
    head = data.split(b"\r\n", 1)[0].decode(errors="replace")
    status = int(head.split()[1]) if len(head.split()) > 1 else 0
    first = ""
    if status == 101:
        rest = data.split(b"\r\n\r\n", 1)[1]
        s.settimeout(2)
        try:
            while len(rest) < 2 or len(rest) < 2 + (rest[1] & 127):
                chunk = s.recv(4096)
                if not chunk:
                    break
                rest += chunk
        except socket.timeout:
            pass
        if len(rest) >= 2:
            op, n = rest[0] & 15, rest[1] & 127
            body = rest[2:2 + n] if n < 126 else rest[4:4 + 120]
            if op == 1:
                first = "text " + body.decode(errors="replace")[:80]
            elif op == 8:
                first = "close %d" % (int.from_bytes(body[:2], "big") if len(body) >= 2 else 0)
            else:
                first = "binary" if op == 2 else "op %d" % op
        else:
            first = "nothing"
    s.close()
    return {"s": status, "b": head, "c": {}, "first": first}


def one(r):
    if r["m"] == "WS":
        return ws(r["u"], r.get("h", {}))
    data = r.get("d")
    req = urllib.request.Request(r["u"], data=None if data is None else data.encode(), method=r["m"])
    for k, v in r.get("h", {}).items():
        req.add_header(k, v)
    if data is not None:
        req.add_header("Content-Type", "application/x-www-form-urlencoded")
    opener = urllib.request.build_opener(NoRedirect)
    try:
        resp = opener.open(req, timeout=60)
        status, body, hdrs = resp.status, resp.read(), resp.headers
    except urllib.error.HTTPError as e:
        status, body, hdrs = e.code, e.read(), e.headers
    cookies = {}
    for sc in hdrs.get_all("Set-Cookie") or []:
        nv = sc.split(";", 1)[0]
        if "=" in nv:
            k, v = nv.split("=", 1)
            cookies[k.strip()] = v.strip()
    return {"s": status, "b": body[:20000].decode(errors="replace"), "c": cookies}


if __name__ == "__main__":
    print(json.dumps([one(r) for r in json.loads(sys.argv[1])]))
