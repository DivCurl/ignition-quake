// Copyright (C) 2026 Mike Dillmann (DivCurl)
// GNU General Public License v3 or later; see LICENSE.
//
// The browser client's network: one WebSocket to the gateway, which makes this page a host on the
// gateway's network (an address 10.x.y.z of its own, as every engine there has). The engine's
// network driver (engine/net_headless.c, browser branch) calls these functions as Module.qnet.
//
// Binary messages, numbers big-endian:
//   page -> gateway  [1][source port u16][to address u32][to port u16] packet
//                    [2][port u16]  a socket opened on that port
//                    [3][port u16]  that socket closed
//   gateway -> page  [1][to port u16][from address u32][from port u16] packet
// Text from the gateway: "addr:N" once, this page's address, right after the WebSocket opens;
// "pong:T" for each "ping:T" the page sends (every 2 s), for the round trip (qnet.rtt, ms). The play
// page also sends "fps:N,N,..." (qnet.text), its frame rates for the gateway's Metrics page.

(function () {
  'use strict';

  const QUEUE_MAX = 512;          // packets waiting per socket; older ones are dropped, as UDP would
  const EPHEMERAL = 40000;        // first port for "any free port", as on the gateway

  let ws = null;
  let myAddr = 0;
  let pinger = 0;
  const byHandle = new Map();     // handle -> socket {port, queue}
  const byPort = new Map();       // port -> socket
  let nextHandle = 1;
  let nextPort = EPHEMERAL;

  function control(type, port) {
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    const b = new Uint8Array(3);
    b[0] = type;
    b[1] = port >> 8;
    b[2] = port & 255;
    ws.send(b);
  }

  function onPacket(buf) {
    qnet.bytesIn += buf.byteLength;
    const v = new DataView(buf);
    if (buf.byteLength < 9 || v.getUint8(0) !== 1) return;
    const s = byPort.get(v.getUint16(1));
    if (!s) return;
    s.queue.push({ addr: v.getInt32(3), port: v.getUint16(7), data: new Uint8Array(buf, 9) });
    if (s.queue.length > QUEUE_MAX) s.queue.shift();
  }

  const qnet = {
    bytesIn: 0,    // packet bytes each way, for the page's stats
    bytesOut: 0,
    rtt: -1,       // the last round trip to the gateway, ms (-1 before the first)

    /** Opens the WebSocket; resolves with this page's address once the gateway has given it. */
    connect(url) {
      return new Promise((resolve, reject) => {
        let settled = false;
        const settle = (fn, v) => { if (!settled) { settled = true; clearTimeout(timer); fn(v); } };
        // A gateway that never answers (or a proxy that drops the socket quietly) fails in 15 s
        const timer = setTimeout(() => {
          settle(reject, new Error('The gateway did not answer'));
          if (ws) ws.close();
        }, 15000);
        ws = new WebSocket(url);
        ws.binaryType = 'arraybuffer';
        ws.onmessage = (e) => {
          if (typeof e.data === 'string') {
            if (e.data.startsWith('pong:')) {
              qnet.rtt = performance.now() - parseFloat(e.data.substring(5));
            } else if (e.data.startsWith('addr:')) {
              myAddr = parseInt(e.data.substring(5), 10) | 0;
              settle(resolve, myAddr);
              clearInterval(pinger);
              pinger = setInterval(() => {
                if (ws && ws.readyState === WebSocket.OPEN) ws.send('ping:' + performance.now().toFixed(1));
              }, 2000);
            } else if (e.data.startsWith('error:')) {
              settle(reject, new Error(e.data.substring(6)));
            }
            return;
          }
          onPacket(e.data);
        };
        ws.onerror = () => settle(reject, new Error('The connection to the gateway failed'));
        ws.onclose = () => {
          clearInterval(pinger);
          if (!settled) settle(reject, new Error('The gateway closed the connection'));
          else if (qnet.onclose) qnet.onclose();
        };
      });
    },

    /** Leaves the gateway's network: the game has ended here, so its server stops counting this page. */
    shutdown() {
      clearInterval(pinger);
      if (!ws) return;
      ws.onclose = null;
      ws.close();
      ws = null;
    },

    /** A text message to the gateway ("fps:..."), if the WebSocket is open. */
    text(s) {
      if (ws && ws.readyState === WebSocket.OPEN) ws.send(s);
    },

    /** This page's address as a dotted string (10.x.y.z). */
    addressString() {
      return [myAddr >>> 24, (myAddr >> 16) & 255, (myAddr >> 8) & 255, myAddr & 255].join('.');
    },

    myaddr() { return myAddr; },

    open(port) {
      if (port === 0) {
        while (byPort.has(nextPort)) nextPort = nextPort >= 65535 ? EPHEMERAL : nextPort + 1;
        port = nextPort;
        nextPort = nextPort >= 65535 ? EPHEMERAL : nextPort + 1;
      } else if (port < 0 || port > 65535 || byPort.has(port)) {
        return -1;
      }
      const s = { port: port, queue: [] };
      const h = nextHandle++;
      byHandle.set(h, s);
      byPort.set(port, s);
      control(2, port);
      return h;
    },

    close(h) {
      const s = byHandle.get(h);
      if (!s) return;
      byHandle.delete(h);
      byPort.delete(s.port);
      control(3, s.port);
    },

    port(h) {
      const s = byHandle.get(h);
      return s ? s.port : 0;
    },

    send(h, addr, port, data) {
      const s = byHandle.get(h);
      if (!s || !ws || ws.readyState !== WebSocket.OPEN) return -1;
      const b = new Uint8Array(9 + data.length);
      const v = new DataView(b.buffer);
      v.setUint8(0, 1);
      v.setUint16(1, s.port);
      v.setInt32(3, addr);
      v.setUint16(7, port);
      b.set(data, 9);
      ws.send(b);
      qnet.bytesOut += b.length;
      return data.length;   // sent, as UDP reports it
    },

    recv(h) {
      const s = byHandle.get(h);
      return s && s.queue.length ? s.queue.shift() : null;
    },

    pending(h) {
      const s = byHandle.get(h);
      return s ? s.queue.length : 0;
    },

    onclose: null,
  };

  window.Module = window.Module || {};
  window.Module.qnet = qnet;
})();
