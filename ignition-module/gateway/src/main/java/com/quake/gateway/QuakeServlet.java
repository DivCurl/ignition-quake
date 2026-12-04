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

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pages and small JSON endpoints under /system/quake.
 *
 * <pre>
 * GET  /system/quake                  start page: start or host a game, running matches and games
 * GET  /system/quake/play?game=ID     play page: Quake's client in the browser, on that game's server
 *                                     (network over /system/quake-net)
 * GET  /system/quake/client/FILE      the browser client (qnet.js, play.js, quake-gl/soft .js/.wasm)
 * GET  /system/quake/data/GAME/pakN.pak  a game's paks, for the browser client
 * GET  /system/quake/controls         controls reference
 * GET  /system/quake/licenses[/NAME]  this module's license and those of what it includes (from the jar)
 * GET  /system/quake/health           JSON: engine, game data, games
 * GET  /system/quake/static/FILE      bundled scripts
 * GET  /system/quake/music/GAME/trackNN.ogg  CD music from <game>/music (range requests)
 * GET  /system/quake/branding/FILE    optional start page logos from user-lib/quake/branding/
 * GET  /system/quake/admin/state      JSON: setup, login and play password state (settings when logged in)
 * POST /system/quake/admin/ACTION     setup, login, logout, password, settings, generate, end
 * POST /system/quake/auth             form field password -> play pass cookie (when a play password is on)
 * GET  /system/quake/join?match=ID    a match link: asks for a name (none when signed in), then joins
 * GET  /system/quake?match=ID         start page with that match picked, to join with other settings
 * POST /system/quake/start            form fields game, name (nobody signed in), skill, and mode: single
 *                                     (map, loadout=1: the full loadout; or load=SLOT: one
 *                                     of the signed-in player's saves of that game) -> {"game":ID}, in
 *                                     the signed-in player's folder or a folder of the game's own;
 *                                     deathmatch or coop, with map, maxPlayers, fragLimit, timeLimit,
 *                                     join (0: server only) -> {"match":ID[,"game":ID]}
 * POST /system/quake/join             form fields match, name (nobody signed in) -> {"game":ID}
 * POST /system/quake/end?game=ID      end a single-player game (its browser's, or the admin; a match's
 *                                     page leaves it by disconnecting); end?match=ID: end a match
 *                                     (its host's browser, or the admin)
 * POST /system/quake/player/signin    name, password: signs in ({"name":NAME}), or {"new":true} for a
 *                                     name and password not seen before; create=1 makes the player
 *                                     (keep=1: with this browser's anonymous game's saves)
 * POST /system/quake/player/signout   signs out (this browser's game in the player's folder ends)
 * POST /system/quake/player/deletesave  game, save: deletes one of the signed-in player's saves
 * GET  /system/quake/saves.json?game=ID  that single-player game's saves, for its page (the menus)
 * GET  /system/quake/metrics, connections  the admin's Metrics and Connections pages, their data
 * POST /system/quake/connections/ACTION    and the connection log's settings (MetricsRoutes)
 * </pre>
 *
 * POSTs must come from a page this gateway served (Origin checked). With a play password on,
 * start, join, play, end, the network, the game data and music, signing in and deleting saves need
 * the play pass cookie or a logged-in admin.
 *
 * Ignition includes the servlet name in getPathInfo(), so paths arrive as "/quake/...".
 */
public class QuakeServlet extends HttpServlet {

    private static final Pattern STATIC_NAME = Pattern.compile("[a-z0-9-]+\\.(js|css|svg|jpg)");

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = route(req);
        SessionManager sm = GatewayHook.getSessionManager();
        if (path.startsWith("static/")) {
            serveStatic(path.substring("static/".length()), resp);
            return;
        }
        if (path.startsWith("branding/")) {
            serveBranding(sm, path.substring("branding/".length()), resp);
            return;
        }
        if (path.startsWith("client/")) {
            serveClient(path.substring("client/".length()), resp);
            return;
        }
        if ((path.startsWith("data/") || path.startsWith("music/")) && sm != null && !playAllowed(sm, req)) {
            resp.sendError(403);   // the game's files go to those who may play (the play password)
            return;
        }
        if (path.startsWith("data/")) {
            serveData(sm, path.substring("data/".length()), req, resp);
            return;
        }
        if (path.startsWith("licenses/")) {
            serveLicense(path.substring("licenses/".length()), resp);
            return;
        }
        if (path.startsWith("music/")) {
            if (sm == null) {
                resp.sendError(404);
            } else {
                MusicFiles.serve(sm.getQuakeDir(), path.substring("music/".length()), req, resp);
            }
            return;
        }
        if (path.equals("admin/state")) {
            if (sm != null) {
                sm.getConnections().seen(browserId(req));   // the start page's own request: its visit goes on
            }
            adminState(sm, req, resp);
            return;
        }
        if (MetricsRoutes.handlesGet(path)) {   // the admin's Metrics and Connections pages
            MetricsRoutes.get(sm, path, req, resp);
            return;
        }
        if (path.startsWith("demo/") && GatewayHook.extension() != null) {   // the demo build's routes
            GatewayHook.extension().handle(path.substring(5), false, browserId(req), sm != null && isAdmin(sm, req), req, resp);
            return;
        }
        switch (path) {
            case "": {
                String viewer = playerId(req, resp);   // give a new browser its id
                Players.Info me = signedIn(sm, req);
                if (sm != null) {   // a visit in the connection log (while it records)
                    sm.getConnections().visit(viewer, sm.getConnections().where(req), me == null ? null : me.name);
                }
                html(resp, Pages.landing(sm, sm != null && isAdmin(sm, req), req.getParameter("match"), viewer, me));
                return;
            }
            case "play": {   // a game: a player's own single-player game, or a match
                MatchSession m = sm != null ? sm.getMatch(req.getParameter("game")) : null;
                boolean mine = m != null && (m.getSettings().mode != MatchSession.Mode.SINGLE || canControl(sm, req, m));
                if (m == null || m.isEnded() || !playAllowed(sm, req) || !mine) {
                    resp.sendRedirect(req.getContextPath() + "/system/quake");
                    return;
                }
                playerId(req, resp);
                Players.Info me = signedIn(sm, req);
                html(resp, Pages.play(m, MusicFiles.tracksJson(sm.getQuakeDir(), m.getSettings().game),
                        SessionManager.paksJson(sm.getQuakeDir(), m.getSettings().game), me != null ? me.name : null));
                return;
            }
            case "join":   // a match link: a name, then the match
                if (sm == null) {
                    resp.sendRedirect(req.getContextPath() + "/system/quake");
                    return;
                }
                playerId(req, resp);
                html(resp, Pages.join(sm.getMatch(req.getParameter("match")), signedIn(sm, req)));
                return;
            case "controls":
                html(resp, ControlsPage.html());
                return;
            case "licenses":
                html(resp, Pages.licenses());
                return;
            case "saves.json": {   // a single-player game's saves, for its own page's menus
                MatchSession m = sm != null ? sm.getMatch(req.getParameter("game")) : null;
                if (m == null || m.getSettings().mode != MatchSession.Mode.SINGLE || !canControl(sm, req, m)
                        || m.getUserdir() == null) {
                    json(resp, 200, "{\"saves\":{}}");
                    return;
                }
                StringBuilder j = new StringBuilder("{\"saves\":{");
                for (Players.Save s : Players.saves(m.getUserdir().toPath())) {
                    if (s.game.equals(m.getSettings().game)) {
                        j.append(j.charAt(j.length() - 1) == '{' ? "" : ",").append(Pages.jsonString(s.slot)).append(':')
                         .append(Pages.jsonString(s.title));
                    }
                }
                json(resp, 200, j.append("}}").toString());
                return;
            }
            case "health":
                json(resp, 200, health(sm, sm != null && isAdmin(sm, req)));
                return;
            default:
                resp.sendError(404);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = route(req);
        SessionManager sm = GatewayHook.getSessionManager();
        if (sm == null) {
            json(resp, 503, "{\"error\":\"The Quake module is not running\"}");
            return;
        }
        if (!isSameOrigin(req)) {
            error(resp, 403, "Requests must come from this gateway's own pages.");
            return;
        }
        if (path.startsWith("demo/") && GatewayHook.extension() != null) {   // the demo build's routes
            GatewayHook.extension().handle(path.substring(5), true, browserId(req), isAdmin(sm, req), req, resp);
            return;
        }
        sm.getConnections().seen(browserId(req));   // the start page's actions: its visit goes on
        if (MetricsRoutes.handlesPost(path)) {   // Admin Settings' connection log
            MetricsRoutes.post(sm, path, req, resp);
            return;
        }
        if (path.startsWith("admin/")) {
            adminPost(sm, path.substring("admin/".length()), req, resp);
            return;
        }
        if (path.equals("auth")) {
            auth(sm, req, resp);
            return;
        }
        if (path.equals("player/signout")) {
            // This browser's game in the player's folder ends too: the next person at this browser
            // mustn't continue it, or load and overwrite the player's saves through it
            Players.Info me = signedIn(sm, req);
            String browser = browserId(req);
            if (me != null && browser != null) {
                for (MatchSession m : sm.listMatches()) {
                    if (!m.isEnded() && browser.equals(m.getSettings().owner) && me.dir.toFile().equals(m.getUserdir())) {
                        m.stop("The player signed out");
                    }
                }
            }
            setCookie(req, resp, Players.COOKIE, "", 0, "Lax");
            ok(resp, null);
            return;
        }
        if (!playAllowed(sm, req)) {
            json(resp, 401, "{\"error\":\"The play password is needed.\",\"needPassword\":true}");
            return;
        }
        if (path.equals("player/signin")) {
            signIn(sm, req, resp);
            return;
        }
        if (path.equals("player/deletesave")) {
            Players.Info me = signedIn(sm, req);
            if (me == null) {
                error(resp, 401, "Sign in to delete saves.");
                return;
            }
            try {
                if (sm.getPlayers().deleteSave(me, req.getParameter("game"), req.getParameter("save"))) {
                    ok(resp, null);
                } else {
                    error(resp, 404, "No such save.");
                }
            } catch (IOException e) {
                error(resp, 500, "Could not delete the save.");
            }
            return;
        }
        switch (path) {
            case "start": {
                SessionManager.Game g = offeredGame(sm, param(req, "game", "id1"));
                if (g == null) {
                    error(resp, 400, "That game is not in the Quake folder.");
                    return;
                }
                Players.Info me = signedIn(sm, req);
                String name = playerName(req, me);
                if (name == null) {
                    error(resp, 400, "A name is 1 to 15 letters, digits, spaces, dots, dashes or underscores.");
                    return;
                }
                String browser = playerId(req, resp);
                MatchSession.Settings ms = new MatchSession.Settings();
                ms.game = g.dir;
                ms.gameLabel = g.label;
                ms.hostName = name.isEmpty() ? null : name;
                ms.skill = clampInt(param(req, "skill", "1"), 0, 3, 1);
                String mode = param(req, "mode", "single");
                if (mode.equals("single")) {
                    // A game of one's own: a single-player server, owned by this browser, in the player's folder
                    ms.mode = MatchSession.Mode.SINGLE;
                    ms.maxPlayers = 1;
                    ms.fragLimit = 0;
                    ms.timeLimit = 0;
                    ms.map = param(req, "map", "start").trim().toLowerCase(Locale.ROOT);
                    ms.owner = browser;
                    // The full loadout (kit=1 from a start page cached before it was renamed)
                    ms.loadout = "1".equals(req.getParameter("loadout")) || "1".equals(req.getParameter("kit"));
                    String load = req.getParameter("load");
                    if (load != null) {   // one of the signed-in player's saves
                        java.nio.file.Path sav = me == null ? null : Players.saveFile(me.dir, g.dir, load);
                        String map = sav == null ? "" : Players.saveHead(sav)[1];
                        if (map.isEmpty()) {
                            error(resp, 404, me == null ? "Sign in to load your saves." : "That save can't be read.");
                            return;
                        }
                        ms.load = load;
                        ms.map = map;
                        ms.loadout = false;   // the save has what the player had
                    }
                    try {
                        MatchSession m = sm.startSingle(ms, me);
                        json(resp, 200, "{" + q("game") + ":" + Pages.jsonString(m.getId()) + "}");
                    } catch (IllegalStateException e) {
                        error(resp, 503, e.getMessage());
                    }
                    return;
                }
                // Host a match: its server, which every player's own browser client joins
                ms.mode = mode.equals("coop") ? MatchSession.Mode.COOP : MatchSession.Mode.DEATHMATCH;
                ms.map = param(req, "map", ms.mode == MatchSession.Mode.COOP ? "start" : "dm1").trim().toLowerCase(Locale.ROOT);
                ms.maxPlayers = clampInt(param(req, "maxPlayers", "8"), 2, 16, 8);
                ms.fragLimit = clampInt(param(req, "fragLimit", "20"), 0, 999, 20);
                ms.timeLimit = clampInt(param(req, "timeLimit", "15"), 0, 999, 15);
                // Only the admin may start a match that never stops: nobody else could end it
                ms.persistent = "1".equals(req.getParameter("persistent")) && isAdmin(sm, req);
                ms.owner = browser;   // the host's browser may end it from the start page
                boolean hostJoins = !"0".equals(param(req, "join", "1"));
                try {
                    MatchSession m = sm.createMatch(ms);
                    m.rememberName(browser, ms.hostName);   // for the admin's connection log
                    // The host's page opens the match as any player's does; "Start Server Only" opens none
                    json(resp, 200, "{" + q("match") + ":" + Pages.jsonString(m.getId())
                            + (hostJoins ? "," + q("game") + ":" + Pages.jsonString(m.getId()) : "") + "}");
                } catch (IllegalStateException e) {
                    error(resp, 503, e.getMessage());
                }
                return;
            }
            case "join": {
                String joinName = playerName(req, signedIn(sm, req));
                if (joinName == null) {
                    error(resp, 400, "A name is 1 to 15 letters, digits, spaces, dots, dashes or underscores.");
                    return;
                }
                MatchSession m = sm.getMatch(req.getParameter("match"));
                if (m == null || m.isEnded() || m.getSettings().mode == MatchSession.Mode.SINGLE) {
                    error(resp, 404, "That match has ended.");
                    return;
                }
                if (m.getPlayers().size() >= m.getSettings().maxPlayers) {
                    error(resp, 503, "That match is full (" + m.getSettings().maxPlayers + " players).");
                    return;
                }
                m.rememberName(playerId(req, resp), joinName);   // for the admin's connection log
                json(resp, 200, "{" + q("game") + ":" + Pages.jsonString(m.getId()) + "}");
                return;
            }
            case "end": {
                if (req.getParameter("match") != null) {   // the start page's End on a match: its host, or the admin
                    MatchSession match = sm.getMatch(req.getParameter("match"));
                    if (match == null || match.isEnded() || match.getSettings().mode == MatchSession.Mode.SINGLE) {
                        error(resp, 404, "That match has ended.");
                        return;
                    }
                    if (!canControl(sm, req, match)) {
                        error(resp, 403, "Only the match's host, or the gateway admin, can end it.");
                        return;
                    }
                    match.stop(isAdmin(sm, req) ? "Ended by the gateway admin" : "Ended by its host");
                    ok(resp, null);
                    return;
                }
                MatchSession m = sm.getMatch(req.getParameter("game"));
                if (m != null && m.getSettings().mode == MatchSession.Mode.SINGLE) {
                    if (!canControl(sm, req, m)) {
                        error(resp, 403, "That game was started in another browser.");
                        return;
                    }
                    m.stop("Game closed");
                }
                ok(resp, null);   // leaving a match is the page's own disconnect
                return;
            }
            default:
                resp.sendError(404);
        }
    }

    /** "name" as a JSON key. */
    private static String q(String key) {
        return Pages.jsonString(key);
    }

    /** A game the start page offers (Quake, a mission pack, a mod), by its folder; null if not there. */
    private static SessionManager.Game offeredGame(SessionManager sm, String dir) {
        for (SessionManager.Game g : sm.availableGames()) {
            if (g.dir.equalsIgnoreCase(dir)) {
                return g;
            }
        }
        return null;
    }

    /**
     * The name to play under: the signed-in player's, or the name field's for nobody signed in ("" for
     * none: Quake's "player"). Null if the field's name has characters a name can't.
     */
    private static String playerName(HttpServletRequest req, Players.Info me) {
        if (me != null) {
            return me.name;
        }
        String n = param(req, "name", "").trim().replaceAll("\\s+", " ");
        return n.isEmpty() ? "" : Players.checkName(n) == null ? n : null;
    }

    /** The signed-in player (the sign-in cookie's), or null. */
    static Players.Info signedIn(SessionManager sm, HttpServletRequest req) {
        return sm == null ? null : sm.getPlayers().find(cookie(req, Players.COOKIE));
    }

    private static final String BUSY = "The gateway is busy checking other passwords. Try again in a moment.";

    /**
     * Signs in with a name and password: the player they find, or {"new": true} for a name and
     * password not seen before (the page asks whether to make the player); create=1 makes it, and
     * keep=1 has this browser's anonymous game's saves go to the new player.
     */
    private static void signIn(SessionManager sm, HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String name = req.getParameter("name"), pw = req.getParameter("password");
        String bad = Players.checkName(name);
        if (bad == null) {
            bad = Players.checkPassword(pw);
        }
        if (bad != null) {
            error(resp, 400, bad);
            return;
        }
        AccessControl ac = sm.getAccess();
        String addr = "player:" + clientAddr(sm, req);      // counted apart from the play and admin passwords
        String newAddr = "newplayer:" + clientAddr(sm, req);
        boolean create = "1".equals(req.getParameter("create"));
        if (ac.isLockedOut(addr) || (create && ac.isLockedOut(newAddr))) {
            error(resp, 429, TOO_MANY);
            return;
        }
        if (!ac.tryHashing()) {
            error(resp, 429, BUSY);
            return;
        }
        Players players = sm.getPlayers();
        String id;
        try {
            id = players.id(name, pw);
        } finally {
            ac.doneHashing();
        }
        Players.Info i = players.find(id);
        if (i == null) {
            // A name and password that find nobody count, as a wrong password would: asking and
            // creating alike, so neither is a free guess at someone else's password
            ac.recordFailure(addr);
            MatchSession anon = anonymousGame(sm, browserId(req));
            if (!create) {
                json(resp, 200, "{\"new\":true,\"name\":" + Pages.jsonString(name.trim()) + ",\"anonSaves\":"
                        + (anon != null ? Players.saveCount(anon.getUserdir().toPath()) : 0) + "}");
                return;
            }
            ac.recordFailure(newAddr);   // new players: five every five minutes from an address
            try {
                i = players.create(id, name);
            } catch (IOException e) {
                error(resp, 500, "Could not create the player on the gateway.");
                return;
            }
            if (anon != null && "1".equals(req.getParameter("keep"))) {
                anon.keepSavesIn(i.dir);
                try {
                    Players.copySaves(anon.getUserdir().toPath(), i.dir);   // now, and again as it ends
                } catch (IOException e) {
                    // copied as it ends
                }
            }
        } else {
            ac.clearFailures(addr);
        }
        setCookie(req, resp, Players.COOKIE, id, 365L * 24 * 60 * 60, "Lax");
        json(resp, 200, "{\"name\":" + Pages.jsonString(i.name) + "}");
    }

    /** This browser's running anonymous single-player game, or null. */
    private static MatchSession anonymousGame(SessionManager sm, String browser) {
        if (browser == null) {
            return null;
        }
        for (MatchSession m : sm.listMatches()) {
            if (!m.isEnded() && m.getSettings().anonymous && browser.equals(m.getSettings().owner)) {
                return m;
            }
        }
        return null;
    }

    private static int clampInt(String v, int min, int max, int dflt) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(v.trim())));
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    private static final Pattern PLAYER_ID = Pattern.compile("[a-f0-9]{32}");
    /**
     * The browser's player id from the quake_player cookie, creating one on first visit. Each player
     * gets their own folder for saves and config.cfg; a browser that starts games without a player
     * name is a player of its own.
     */
    static String playerId(HttpServletRequest req, HttpServletResponse resp) {
        String id = browserId(req);
        if (id == null) {
            id = java.util.UUID.randomUUID().toString().replace("-", "");
        }
        // Path=/system so the network (/system/quake-net) receives it too
        resp.addHeader("Set-Cookie", "quake_player=" + id + "; Path=/system; Max-Age=315360000; HttpOnly; SameSite=Lax"
                + (req.isSecure() ? "; Secure" : ""));
        return id;
    }

    /** The browser's id from its quake_player cookie, or null. */
    static String browserId(HttpServletRequest req) {
        String v = cookie(req, "quake_player");
        return v != null && PLAYER_ID.matcher(v).matches() ? v : null;
    }

    /**
     * Whether this browser may open, play or end a single-player game: the browser that started it,
     * or a logged-in admin. The start page lists every game, but only these get its link.
     */
    static boolean canControl(SessionManager sm, HttpServletRequest req, MatchSession m) {
        String id = browserId(req);
        return isAdmin(sm, req) || (id != null && id.equals(m.getSettings().owner));
    }

    // ── Access control ───────────────────────────────────────────────────────

    static final String ADMIN_COOKIE = "quake_admin";
    static final String PLAY_COOKIE = "quake_play";
    private static final String TOO_MANY = "Too many attempts. Wait a few minutes and try again.";
    private static final org.slf4j.Logger accessLog = org.slf4j.LoggerFactory.getLogger("Quake.Access");

    static String cookie(HttpServletRequest req, String name) {
        jakarta.servlet.http.Cookie[] cookies = req.getCookies();
        if (cookies != null) {
            for (jakarta.servlet.http.Cookie c : cookies) {
                if (name.equals(c.getName())) {
                    return c.getValue();
                }
            }
        }
        return null;
    }

    /**
     * The client's address, which the password lockouts count by: behind a trusted proxy (Admin
     * Settings, Connection Log) the address it forwards, so one player's wrong guesses don't lock
     * out everyone behind the proxy.
     */
    static String clientAddr(SessionManager sm, HttpServletRequest req) {
        return sm.getConnections().address(req);
    }

    static boolean isAdmin(SessionManager sm, HttpServletRequest req) {
        return sm.getAccess().isAdmin(cookie(req, ADMIN_COOKIE));
    }

    /** No play password, a current play pass, or a logged-in admin. */
    static boolean playAllowed(SessionManager sm, HttpServletRequest req) {
        AccessControl ac = sm.getAccess();
        return ac.playAllowed(cookie(req, PLAY_COOKIE)) || ac.isAdmin(cookie(req, ADMIN_COOKIE));
    }

    /**
     * Both cookies cover /system so they also reach the network at /system/quake-net. The
     * admin cookie is SameSite=Strict, so other sites can't act as a logged-in admin.
     */
    private static void setCookie(HttpServletRequest req, HttpServletResponse resp, String name, String value,
                                  long maxAge, String sameSite) {
        resp.addHeader("Set-Cookie", name + "=" + value + "; Path=/system; Max-Age=" + maxAge
                + "; HttpOnly; SameSite=" + sameSite + (req.isSecure() ? "; Secure" : ""));
    }

    /**
     * POSTs, and the network's WebSocket, must come from a page this gateway served: the Origin
     * is the host the browser asked for (the Host header, or what a trusted proxy says it was:
     * ConnectionLog.sameHost).
     */
    static boolean isSameOrigin(HttpServletRequest req) {
        String origin = req.getHeader("Origin");
        if (origin == null) {
            return true;   // older browsers leave it out on same-origin requests; SameSite covers cookies
        }
        try {
            String authority = java.net.URI.create(origin).getRawAuthority();
            SessionManager sm = GatewayHook.getSessionManager();
            if (sm != null) {
                return sm.getConnections().sameHost(req, authority);
            }
            return authority != null && authority.equalsIgnoreCase(req.getHeader("Host"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The play password for a play pass, kept as a cookie for 30 days or until the password changes. */
    private static void auth(SessionManager sm, HttpServletRequest req, HttpServletResponse resp) throws IOException {
        AccessControl ac = sm.getAccess();
        if (!ac.isPlayRequired()) {
            ok(resp, null);
            return;
        }
        String addr = "play:" + clientAddr(sm, req);   // counted apart from the admin's attempts
        if (ac.isLockedOut(addr)) {
            error(resp, 429, TOO_MANY);
            return;
        }
        String epoch = ac.playEpoch();
        if (!ac.verifyPlayPassword(req.getParameter("password"))) {
            ac.recordFailure(addr);
            error(resp, 401, "That is not the play password.");
            return;
        }
        ac.clearFailures(addr);
        String pass = ac.issuePlayPass(epoch);
        if (pass == null) {
            error(resp, 409, "The play password just changed. Enter the new one.");
            return;
        }
        setCookie(req, resp, PLAY_COOKIE, pass, AccessControl.playPassSeconds(), "Lax");
        ok(resp, null);
    }

    private static void adminState(SessionManager sm, HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (sm == null) {
            error(resp, 503, "The Quake module is not running.");
            return;
        }
        AccessControl ac = sm.getAccess();
        boolean admin = isAdmin(sm, req);
        StringBuilder j = new StringBuilder("{");
        j.append("\"setupRequired\":").append(!ac.isSetUp())
         .append(",\"admin\":").append(admin)
         .append(",\"playRequired\":").append(ac.isPlayRequired())
         .append(",\"playAllowed\":").append(playAllowed(sm, req))
         .append(",\"persistent\":").append(ac.isPersistent());
        if (admin) {
            AccessControl.Settings st = ac.getSettings();
            j.append(",\"playPassword\":").append(Pages.jsonString(ac.getPlayPassword()))
             .append(",\"maxGames\":").append(st.maxGames)
             .append(",\"idleMinutes\":").append(st.idleMinutes)
             .append(",\"savesKeptDays\":").append(st.savesKeptDays);
            // Game events as tags (GameTags): saved with the other settings
            GameReports reports = GatewayHook.gameReports();
            GameTags t = reports == null ? null : reports.tags();
            j.append(",\"tags\":{\"available\":").append(t != null).append(",\"provider\":").append(Pages.jsonString(GameTags.PROVIDER))
             .append(",\"enabled\":").append(t != null && t.enabled()).append(",\"names\":").append(t != null && t.names())
             .append(",\"exists\":").append(t != null && t.providerExists()).append('}');
            if (GatewayHook.extension() != null) {   // a demo build: its demo mode in Admin Settings
                j.append(",\"demo\":true");
            }
        }
        json(resp, 200, j.append('}').toString());
    }

    private static void adminPost(SessionManager sm, String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        AccessControl ac = sm.getAccess();
        String addr = "admin:" + clientAddr(sm, req);
        switch (action) {
            case "setup": {
                if (ac.isLockedOut(addr)) {
                    error(resp, 429, TOO_MANY);
                    return;
                }
                if (!ac.tryHashing()) {
                    error(resp, 429, BUSY);
                    return;
                }
                String err;
                try {
                    err = ac.setMasterWithSetupCode(req.getParameter("code"), req.getParameter("password"));
                } finally {
                    ac.doneHashing();
                }
                if (err != null && err.startsWith("The setup code")) {
                    ac.recordFailure(addr);
                    error(resp, 401, err);
                    return;
                }
                if (err != null && !AccessControl.isSaveWarning(err)) {
                    error(resp, 400, err);
                    return;
                }
                ac.clearFailures(addr);
                accessLog.info("Quake: master password set with the setup code");
                setCookie(req, resp, ADMIN_COOKIE, ac.createAdminSession(), AccessControl.adminSessionSeconds(), "Strict");
                ok(resp, err);
                return;
            }
            case "login":
                if (!ac.isSetUp()) {
                    error(resp, 409, "No master password has been set yet.");
                    return;
                }
                if (ac.isLockedOut(addr)) {
                    error(resp, 429, TOO_MANY);
                    return;
                }
                if (!ac.tryHashing()) {
                    error(resp, 429, BUSY);
                    return;
                }
                int generation = ac.masterGeneration();
                boolean right;
                try {
                    right = ac.verifyMaster(req.getParameter("password"));
                } finally {
                    ac.doneHashing();
                }
                if (!right) {
                    ac.recordFailure(addr);
                    error(resp, 401, "That is not the master password.");
                    return;
                }
                ac.clearFailures(addr);
                String session = ac.createAdminSession(generation);
                if (session == null) {
                    error(resp, 409, "The master password just changed. Log in with the new one.");
                    return;
                }
                setCookie(req, resp, ADMIN_COOKIE, session, AccessControl.adminSessionSeconds(), "Strict");
                ok(resp, null);
                return;
            case "logout":
                ac.endAdminSession(cookie(req, ADMIN_COOKIE));
                setCookie(req, resp, ADMIN_COOKIE, "", 0, "Strict");
                ok(resp, null);
                return;
            default:
                break;
        }

        // Everything below needs a logged-in admin
        if (!isAdmin(sm, req)) {
            error(resp, 401, "Log in to Admin Settings first.");
            return;
        }
        switch (action) {
            case "password": {
                if (ac.isLockedOut(addr)) {
                    error(resp, 429, TOO_MANY);
                    return;
                }
                if (!ac.tryHashing()) {
                    error(resp, 429, BUSY);
                    return;
                }
                String err;
                try {
                    err = ac.changeMaster(req.getParameter("current"), req.getParameter("password"));
                } finally {
                    ac.doneHashing();
                }
                if (err != null && err.startsWith("The current")) {
                    ac.recordFailure(addr);
                    error(resp, 401, err);
                    return;
                }
                if (err != null && !AccessControl.isSaveWarning(err)) {
                    error(resp, 400, err);
                    return;
                }
                accessLog.info("Quake: master password changed; other admin logins ended");
                setCookie(req, resp, ADMIN_COOKIE, ac.createAdminSession(), AccessControl.adminSessionSeconds(), "Strict");
                ok(resp, err);
                return;
            }
            case "settings": {
                AccessControl.Settings st = new AccessControl.Settings();
                try {
                    st.maxGames = Integer.parseInt(param(req, "maxGames", "").trim());
                    st.idleMinutes = Integer.parseInt(param(req, "idleMinutes", "").trim());
                    st.savesKeptDays = Integer.parseInt(param(req, "savesKeptDays", Integer.toString(st.savesKeptDays)).trim());
                } catch (NumberFormatException e) {
                    error(resp, 400, "Max games, the idle timeout and the days saves are kept must be whole numbers.");
                    return;
                }
                boolean required = "true".equals(req.getParameter("playRequired"));
                String playPw = req.getParameter("playPassword");
                if (required && (playPw == null || playPw.trim().length() < AccessControl.MIN_PLAY_LENGTH)) {
                    error(resp, 400, "The play password must be at least " + AccessControl.MIN_PLAY_LENGTH + " characters.");
                    return;
                }
                String err = ac.updateSettings(st);
                if (err != null && !AccessControl.isSaveWarning(err)) {
                    error(resp, 400, err);
                    return;
                }
                sm.applySettings(ac.getSettings());
                String perr = ac.updatePlay(required, playPw);
                if (perr != null && !AccessControl.isSaveWarning(perr)) {
                    error(resp, 400, perr);
                    return;
                }
                accessLog.info("Quake: admin settings saved (max games {}, idle timeout {} min, saves kept {} days, play password {})",
                        st.maxGames, st.idleMinutes, st.savesKeptDays, ac.isPlayRequired() ? "on" : "off");
                // Game events as tags: when the page sends them (and the gateway has them)
                GameReports reports = GatewayHook.gameReports();
                GameTags tags = reports == null ? null : reports.tags();
                String terr = null;
                if (tags != null && req.getParameter("tagsEnabled") != null) {
                    terr = tags.update("true".equals(req.getParameter("tagsEnabled")), "true".equals(req.getParameter("tagNames")));
                }
                ok(resp, err != null ? err : perr != null ? perr : terr);
                return;
            }
            case "generate":
                json(resp, 200, "{\"password\":" + Pages.jsonString(ac.generatePlayPassword()) + "}");
                return;
            case "end": {   // a match (?match=ID) or a single-player game (?game=ID)
                MatchSession m = sm.getMatch(param(req, "match", req.getParameter("game")));
                if (m == null || m.isEnded()) {
                    error(resp, 404, "That game is not running.");
                    return;
                }
                boolean single = m.getSettings().mode == MatchSession.Mode.SINGLE;
                accessLog.info("Quake: admin ended {} {}", single ? "game" : "match", m.shortId());
                m.stop("Ended by the gateway admin");
                ok(resp, null);
                return;
            }
            default:
                resp.sendError(404);
        }
    }

    private static void ok(HttpServletResponse resp, String warning) throws IOException {
        json(resp, 200, warning == null ? "{\"ok\":true}" : "{\"ok\":true,\"warning\":" + Pages.jsonString(warning) + "}");
    }

    private static void error(HttpServletResponse resp, int status, String msg) throws IOException {
        json(resp, status, "{\"error\":" + Pages.jsonString(msg) + "}");
    }

    // ── The browser client ───────────────────────────────────────────────────

    private static final Pattern CLIENT_NAME = Pattern.compile("[a-z0-9-]+\\.(js|wasm|html)");
    private static final Pattern PAK_NAME = Pattern.compile("pak[0-9]\\.pak");

    /** The client's files, packaged in the module (client/build/web, client/web). */
    private void serveClient(String name, HttpServletResponse resp) throws IOException {
        if (!CLIENT_NAME.matcher(name).matches()) {
            resp.sendError(404);
            return;
        }
        try (InputStream in = QuakeServlet.class.getResourceAsStream("/client/" + name)) {
            if (in == null) {
                resp.sendError(404);
                return;
            }
            resp.setContentType(name.endsWith(".wasm") ? "application/wasm"
                    : name.endsWith(".js") ? "text/javascript; charset=UTF-8" : "text/html; charset=UTF-8");
            resp.setHeader("Cache-Control", "no-cache");
            try (OutputStream out = resp.getOutputStream()) {
                in.transferTo(out);
            }
        }
    }

    /**
     * Game data for the browser client: data/GAME/pakN.pak, a pak of a game the start page offers
     * (names matched in any case). Only paks: the client reads everything else from them.
     */
    private static void serveData(SessionManager sm, String path, HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        int slash = path.indexOf('/');
        String game = slash > 0 ? path.substring(0, slash) : "";
        String name = slash > 0 ? path.substring(slash + 1).toLowerCase(Locale.ROOT) : "";
        boolean offered = false;
        if (sm != null) {
            for (SessionManager.Game g : sm.availableGames()) {
                offered |= g.dir.equals(game);
            }
        }
        java.io.File f = offered && PAK_NAME.matcher(name).matches()
                ? SessionManager.anyCase(SessionManager.anyCase(sm.getQuakeDir(), game), name) : null;
        if (f == null || !f.isFile()) {
            resp.sendError(404);
            return;
        }
        resp.setContentType("application/octet-stream");
        resp.setHeader("Cache-Control", "no-cache");
        resp.setDateHeader("Last-Modified", f.lastModified());   // with the size, tells the page's cache it changed
        resp.setContentLengthLong(f.length());
        try (OutputStream out = resp.getOutputStream()) {
            DATA_SERVED.addAndGet(java.nio.file.Files.copy(f.toPath(), out));
        }
    }

    /** Game data sent to browsers since the module started, in bytes (the start page shows it). */
    static final java.util.concurrent.atomic.AtomicLong DATA_SERVED = new java.util.concurrent.atomic.AtomicLong();

    private static final Pattern LICENSE_NAME = Pattern.compile("[A-Za-z0-9-]+(\\.(txt|md))?");

    /** A license text, from the jar (the list is on the licenses page). */
    private static void serveLicense(String name, HttpServletResponse resp) throws IOException {
        if (!LICENSE_NAME.matcher(name).matches()) {
            resp.sendError(404);
            return;
        }
        try (InputStream in = QuakeServlet.class.getResourceAsStream("/licenses/" + name)) {
            if (in == null) {
                resp.sendError(404);
                return;
            }
            resp.setContentType("text/plain; charset=UTF-8");
            resp.setHeader("Cache-Control", "public, max-age=86400");
            try (OutputStream out = resp.getOutputStream()) {
                in.transferTo(out);
            }
        }
    }

    /** A branding image, only one the start page lists (so nothing else in the folder is served). */
    private static void serveBranding(SessionManager sm, String name, HttpServletResponse resp) throws IOException {
        if (sm == null || !sm.brandingFiles().contains(name)) {
            resp.sendError(404);
            return;
        }
        java.io.File f = new java.io.File(SessionManager.anyCase(sm.getQuakeDir(), "branding"), name);
        String n = name.toLowerCase(Locale.ROOT);
        resp.setContentType(n.endsWith(".svg") ? "image/svg+xml" : n.endsWith(".png") ? "image/png" : "image/jpeg");
        resp.setHeader("Cache-Control", "public, max-age=86400");
        resp.setContentLengthLong(f.length());
        try (OutputStream out = resp.getOutputStream()) {
            java.nio.file.Files.copy(f.toPath(), out);
        }
    }

    /** Path after "/quake/", without a trailing slash. */
    private static String route(HttpServletRequest req) {
        String p = req.getPathInfo();
        if (p == null) {
            return "";
        }
        if (p.startsWith("/quake")) {
            p = p.substring("/quake".length());
        }
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    /** Health JSON. The game data folder (a path on the gateway) is shown to the admin only. */
    private static String health(SessionManager sm, boolean admin) {
        if (sm == null) {
            return "{\"module\":\"not running\"}";
        }
        String data = sm.checkGameData();
        Runtime rt = Runtime.getRuntime();
        // Every running server: players' single-player games and matches (ids only for the admin:
        // a single-player game's id opens it)
        StringBuilder running = new StringBuilder("[");
        for (MatchSession m : sm.listMatches()) {
            if (m.isEnded()) {
                continue;
            }
            if (running.length() > 1) {
                running.append(',');
            }
            boolean single = m.getSettings().mode == MatchSession.Mode.SINGLE;
            running.append(String.format(Locale.ROOT, "{\"id\":%s,\"mode\":\"%s\",\"game\":%s,\"map\":%s,\"players\":%d,"
                            + "\"maxPlayers\":%d,\"pages\":%d,\"address\":%s,\"cpuPercent\":%.2f}",
                    Pages.jsonString(single && !admin ? m.shortId() : m.getId()), m.getSettings().modeLabel(),
                    Pages.jsonString(m.getSettings().game), Pages.jsonString(m.getMap()), m.getPlayers().size(),
                    m.getSettings().maxPlayers, m.getPages(), Pages.jsonString(m.getAddress()), m.getCpuPercent()));
        }
        running.append(']');
        return String.format(Locale.ROOT,
                "{\"engine\":%s,\"compileMs\":%d,\"gameData\":%s,\"gameDataFolder\":%s,\"musicTracks\":%d,"
                        + "\"games\":%d,\"maxGames\":%d,\"matches\":%d,\"maxMatches\":%d,"
                        + "\"gateway\":{\"cores\":%d,\"cpuPercent\":%.1f,\"heapUsedMB\":%d,\"heapMaxMB\":%d,"
                        + "\"gcPauses\":%d,\"gcPauseMs\":%d,\"gcMaxPauseMs\":%d},"
                        + "\"net\":{\"pages\":%d,\"bytesToPages\":%d,\"bytesFromPages\":%d},\"running\":%s}",
                Pages.jsonString(sm.engineStatus()), sm.getCompileMs(), Pages.jsonString(data == null ? "ok" : data),
                Pages.jsonString(admin ? sm.getQuakeDir().getAbsolutePath() : null), MusicFiles.count(sm.getQuakeDir(), "id1"),
                sm.runningSingle(), sm.getMaxGames(), sm.runningMatches(), SessionManager.MAX_MATCHES,
                rt.availableProcessors(), sm.getProcessCpuPercent(), (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20,
                sm.getGcPauses(), sm.getGcPauseMs(), sm.getGcMaxPauseMs(),
                QuakeNetServlet.PAGES.get(), QuakeNetServlet.BYTES_TO_PAGES.get(), QuakeNetServlet.BYTES_FROM_PAGES.get(), running);
    }

    private static String param(HttpServletRequest req, String name, String def) {
        String v = req.getParameter(name);
        return v == null || v.isEmpty() ? def : v;
    }

    private void serveStatic(String name, HttpServletResponse resp) throws IOException {
        if (!STATIC_NAME.matcher(name).matches()) {
            resp.sendError(404);
            return;
        }
        try (InputStream in = QuakeServlet.class.getResourceAsStream("/static/" + name)) {
            if (in == null) {
                resp.sendError(404);
                return;
            }
            if (name.endsWith(".svg") || name.endsWith(".jpg")) {
                resp.setContentType(name.endsWith(".svg") ? "image/svg+xml" : "image/jpeg");
                resp.setHeader("Cache-Control", "public, max-age=86400");
            } else {
                resp.setContentType(name.endsWith(".js") ? "text/javascript; charset=UTF-8" : "text/css; charset=UTF-8");
                resp.setHeader("Cache-Control", "no-cache");
            }
            try (OutputStream out = resp.getOutputStream()) {
                in.transferTo(out);
            }
        }
    }

    private static void html(HttpServletResponse resp, String body) throws IOException {
        resp.setContentType("text/html; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(body);
    }

    private static void json(HttpServletResponse resp, int status, String body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(body);
    }
}
