/*
 * Copyright (C) 2026 Mike Dillmann (DivCurl)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.quake.gateway;

import com.quake.headless.NetHub;
import org.eclipse.jetty.ee10.websocket.server.JettyWebSocketServlet;
import org.eclipse.jetty.ee10.websocket.server.JettyWebSocketServletFactory;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketClose;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketError;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketMessage;
import org.eclipse.jetty.websocket.api.annotations.OnWebSocketOpen;
import org.eclipse.jetty.websocket.api.annotations.WebSocket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The browser client's network: ws://.../system/quake-net?game=ID, one per play page. The page
 * becomes a host on the gateway's {@link NetHub} with an address of its own, so Quake's client in the
 * browser talks to its game's server on the gateway as an engine there would. A page reaches only its
 * own game's server: a single-player game only from the browser that started it (or the admin), a
 * match from anyone allowed to play. A browser's page gets the address it had in that game before,
 * when it is free, so a reload or a reconnect after a crash takes the player's place back on the
 * server (id's rule), rather than waiting out the old connection. Each page in a game is a session
 * in the Metrics page's history and a connection in the admin's log.
 *
 * <pre>
 * page -> gateway  [1][source port u16][to address u32][to port u16] packet
 *                  [2][port u16]  the page's engine opened a socket on that port
 *                  [3][port u16]  and closed it
 *                  "ping:T"       (text) for the round trip, every 2 s
 *                  "fps:N,N,..."  (text) the frame rates of the last seconds in a level, every 5 s
 * gateway -> page  [1][to port u16][from address u32][from port u16] packet
 *                  "addr:N"       the page's address, once, when the socket opens
 *                  "pong:T"       for each "ping:T" the page sends (every 2 s): its round trip
 *                  "error:TEXT"   the page may not play (play password); the socket closes
 * </pre>
 *
 * Like UDP, nothing is guaranteed: packets past the size limit, or for a page that has stopped
 * reading, are dropped rather than queued.
 */
public class QuakeNetServlet extends JettyWebSocketServlet {

    private static final Logger logger = LoggerFactory.getLogger("Quake.Net");

    /** NetQuake's biggest packet is 8 bytes of header and 1024 of data (MAX_DATAGRAM); some room left. */
    static final int MAX_PACKET = 1400;
    /** Packets sent to a page and not yet written out; past this the page isn't reading, so drop. */
    static final int MAX_UNSENT = 256;

    // Totals for the health page: pages connected, and bytes of packets each way since the start
    static final AtomicInteger PAGES = new AtomicInteger();
    static final java.util.concurrent.atomic.AtomicLong BYTES_TO_PAGES = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong BYTES_FROM_PAGES = new java.util.concurrent.atomic.AtomicLong();

    /** Ignition wraps the request; Jetty 12's WebSocket upgrade needs the raw one. */
    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        HttpServletRequest unwrapped = req;
        while (unwrapped instanceof HttpServletRequestWrapper) {
            unwrapped = (HttpServletRequest) ((HttpServletRequestWrapper) unwrapped).getRequest();
        }
        super.service(unwrapped, resp);
    }

    @Override
    protected void configure(JettyWebSocketServletFactory factory) {
        factory.setIdleTimeout(Duration.ofSeconds(120));
        factory.setMaxBinaryMessageSize(MAX_PACKET + 9);
        factory.setMaxTextMessageSize(256);
        factory.setCreator((req, resp) -> {
            HttpServletRequest http = req.getHttpServletRequest();
            SessionManager sm = GatewayHook.getSessionManager();
            MatchSession game = sm != null ? sm.getMatch(http.getParameter("game")) : null;
            boolean allowed = game != null && !game.isEnded() && QuakeServlet.isSameOrigin(http) && QuakeServlet.playAllowed(sm, http)
                    && (game.getSettings().mode != MatchSession.Mode.SINGLE || QuakeServlet.isAdmin(sm, http)
                        || java.util.Objects.equals(QuakeServlet.browserId(http), game.getSettings().owner));
            Handler h = new Handler(allowed, game, QuakeServlet.browserId(http));
            if (allowed) {   // for the connection log: where from, and who (a sign-in's name)
                h.where = sm.getConnections().where(http);
                Players.Info me = QuakeServlet.signedIn(sm, http);
                h.signedName = me == null ? null : me.name;
            }
            return h;
        });
    }

    /** The page each browser has open in each game ("game/browser"): a new one replaces it. */
    private static final java.util.Map<String, Handler> BY_BROWSER = new java.util.concurrent.ConcurrentHashMap<>();
    /** Ports a page may open: Quake's client uses one or two */
    static final int MAX_PORTS = 8;
    /**
     * Packets a page may send in a second (Quake's client sends one a frame: the play page's Frame
     * Rate, up to 250), and to the server's port 26000 (connects)
     */
    static final int MAX_PACKETS_PER_SECOND = 400;
    static final int MAX_CONNECTS_PER_SECOND = 5;
    static final int SERVER_PORT = 26000;

    @WebSocket
    public static class Handler {

        private final boolean allowed;
        private final MatchSession game;
        private final String browser;
        private volatile Session ws;
        private volatile NetHub.Host host;
        private final AtomicInteger unsent = new AtomicInteger();
        private final java.util.Set<Integer> ports = new java.util.HashSet<>();
        private long second;
        private int packets, connects;
        private long lastPong, lastFps;
        /** Where the page connected from and its sign-in name; its session and connection (null: none) */
        volatile ConnectionLog.Where where;
        volatile String signedName;
        private String session, logged;

        Handler(boolean allowed, MatchSession game, String browser) {
            this.allowed = allowed;
            this.game = game;
            this.browser = browser;
        }

        private String key() {
            return browser == null ? null : game.getId() + "/" + browser;
        }

        /**
         * This page's place goes to the same browser's newer page (a reload, or a reconnect after a
         * network drop that left this socket half open): its address is freed for the new page.
         */
        private void replaced() {
            leave();
            Session s = ws;
            if (s != null) {
                s.close();
            }
        }

        private void leave() {
            NetHub.Host h;
            String s, c;
            synchronized (this) {
                h = host;
                host = null;
                s = session;
                c = logged;
                session = null;
                logged = null;
            }
            if (h != null) {
                h.close();
                PAGES.decrementAndGet();
                game.pageClosed();
            }
            SessionManager sm = GatewayHook.getSessionManager();
            if (sm != null) {
                if (s != null) {
                    sm.getUsage().unlinked(s);
                }
                if (c != null) {
                    sm.getConnections().closed(c);
                }
            }
        }

        /** The page is in the game: a session for the Metrics page, a connection in the admin's log. */
        private void record(SessionManager sm) {
            String key = (browser != null ? browser : "page-" + System.identityHashCode(this)) + ":" + game.getId();
            sm.getUsage().linked(key);
            String c = null;
            if (where != null) {
                MatchSession.Settings ms = game.getSettings();
                boolean single = ms.mode == MatchSession.Mode.SINGLE;
                // The sign-in name; in a match, else the name typed to host or join it; else Anonymous
                String name = signedName != null ? signedName : single ? null : game.joinedName(browser);
                String mode = single ? ms.game : ms.mode == MatchSession.Mode.COOP ? "coop" : "deathmatch";
                c = sm.getConnections().opened(browser, name, signedName != null, game.getId(), single ? "single" : "match",
                        mode, game.getMap(), where);
            }
            boolean gone;
            synchronized (this) {
                gone = host == null;   // replaced or closed meanwhile
                if (!gone) {
                    session = key;
                    logged = c;
                }
            }
            if (gone) {
                sm.getUsage().unlinked(key);
                sm.getConnections().closed(c);
            }
        }

        @OnWebSocketOpen
        public void onOpen(Session session) {
            ws = session;
            SessionManager sm = GatewayHook.getSessionManager();
            if (!allowed || sm == null) {
                session.sendText(sm == null ? "error:The Quake module is not running"
                        : "error:This game has ended, belongs to another browser, or needs the play password", Callback.NOOP);
                session.close();
                return;
            }
            if (key() != null) {
                Handler old = BY_BROWSER.put(key(), this);
                if (old != null && old != this) {
                    old.replaced();
                }
            }
            int cap = game.getSettings().mode == MatchSession.Mode.SINGLE ? 2 : game.getSettings().maxPlayers + 4;
            if (game.getPages() >= cap) {
                session.sendText("error:This game has as many pages open as it takes", Callback.NOOP);
                session.close();
                return;
            }
            Integer before = game.addressOf(browser);
            NetHub.Host h = before != null ? sm.getHub().rejoin(before) : null;
            if (h == null) {
                h = sm.getHub().join();   // a new browser, or its old address is in use (another tab)
            }
            game.rememberAddress(browser, h.address());
            h.setReceiver(this::toPage);
            synchronized (this) {
                host = h;
            }
            PAGES.incrementAndGet();
            game.pageOpened();
            session.sendText("addr:" + h.address(), Callback.NOOP);
            logger.debug("Quake: browser client joined the network at {}", h.addressString());
            GameReports reports = GatewayHook.gameReports();
            if (reports != null) {   // whose name the game event tags may give this address (null: anonymous)
                reports.linked(game.getId(), h.addressString(), signedName);
            }
            Extension x = GatewayHook.extension();
            if (x != null && browser != null) {   // a build with an extension (the demo build's featured player)
                x.linked(game.getId(), browser, h.addressString());
            }
            record(sm);
        }

        /** A packet for the page: sent unless too many are still waiting to go out. */
        private void toPage(int toPort, int fromAddr, int fromPort, byte[] data) {
            Session s = ws;
            if (s == null || !s.isOpen() || unsent.get() >= MAX_UNSENT) {
                return;   // dropped, as a full UDP buffer would
            }
            ByteBuffer b = ByteBuffer.allocate(9 + data.length);
            b.put((byte) 1).putShort((short) toPort).putInt(fromAddr).putShort((short) fromPort).put(data).flip();
            unsent.incrementAndGet();
            BYTES_TO_PAGES.addAndGet(9 + data.length);
            game.countTraffic(true, 9 + data.length);
            s.sendBinary(b, Callback.from(unsent::decrementAndGet, x -> unsent.decrementAndGet()));
        }

        /**
         * "ping:T", answered "pong:T": the play page's round trip. More than 4 a second are ignored.
         * "fps:N,N,...": the page's frame rates, a second each, about every 5 s while it shows a level
         * (for the Metrics page's history).
         */
        @OnWebSocketMessage
        public void onText(String message) {
            Session s = ws;
            if (s == null || host == null || message == null) {
                return;
            }
            if (message.startsWith("fps:") && message.length() <= 80) {
                long now = System.nanoTime();
                SessionManager sm = GatewayHook.getSessionManager();
                if (sm == null || now - lastFps < 3_000_000_000L) {
                    return;
                }
                lastFps = now;
                String[] parts = message.substring(4).split(",", 11);
                for (int i = 0; i < Math.min(10, parts.length); i++) {
                    try {
                        int f = Integer.parseInt(parts[i].trim());
                        if (f > 0 && f <= 1000) {
                            sm.getHistory().fps(f);
                        }
                    } catch (NumberFormatException e) {
                        // not a number: skipped
                    }
                }
                return;
            }
            if (!message.startsWith("ping:") || message.length() > 40) {
                return;
            }
            long now = System.nanoTime();
            if (now - lastPong < 250_000_000L || unsent.get() >= MAX_UNSENT) {
                return;
            }
            lastPong = now;
            unsent.incrementAndGet();
            s.sendText("pong:" + message.substring(5), Callback.from(unsent::decrementAndGet, x -> unsent.decrementAndGet()));
        }

        @OnWebSocketMessage
        public void onBinary(ByteBuffer msg, Callback callback) {
            try {
                NetHub.Host h = host;
                if (h == null || msg.remaining() < 3) {
                    return;
                }
                int type = msg.get() & 255;
                int port = msg.getShort() & 0xffff;
                if (type == 1 && msg.remaining() >= 6) {
                    int addr = msg.getInt();
                    int toPort = msg.getShort() & 0xffff;
                    if (msg.remaining() > MAX_PACKET || addr != game.getAddressInt() || !ports.contains(port)) {
                        return;   // only this page's own game's server, from a port it opened
                    }
                    // A page that floods (the server takes connects one a frame) is dropped past the
                    // rates, as a congested link would
                    long now = System.currentTimeMillis() / 1000;
                    if (now != second) {
                        second = now;
                        packets = 0;
                        connects = 0;
                    }
                    if (++packets > MAX_PACKETS_PER_SECOND || (toPort == SERVER_PORT && ++connects > MAX_CONNECTS_PER_SECOND)) {
                        return;
                    }
                    byte[] data = new byte[msg.remaining()];
                    msg.get(data);
                    BYTES_FROM_PAGES.addAndGet(9 + data.length);
                    game.countTraffic(false, 9 + data.length);
                    h.sendFrom(port, addr, toPort, data);
                } else if (type == 2) {
                    if (ports.size() < MAX_PORTS && ports.add(port)) {
                        h.bind(port);
                    }
                } else if (type == 3) {
                    if (ports.remove(port)) {
                        h.unbind(port);
                    }
                }
            } finally {
                callback.succeed();
            }
        }

        @OnWebSocketClose
        public void onClose(int status, String reason) {
            if (key() != null) {
                BY_BROWSER.remove(key(), this);
            }
            leave();
        }

        @OnWebSocketError
        public void onError(Throwable cause) {
            logger.debug("Quake net WebSocket error: {}", cause.getMessage());
        }
    }
}
