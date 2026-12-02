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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The metrics history's readings from what the module knows (every 10 seconds, on the history's
 * thread). Players are play pages connected to a game on the gateway (QuakeNetServlet), single
 * player or match; games are games with at least one page connected, by mode ("single", "match":
 * deathmatch and co-op). A game ends when its server stops; it's counted then, once on each map it
 * was played on, with the minutes someone was in it there (games nobody played in aren't counted).
 * A map of a mission pack or a mod is kept with its game's folder ("hipnotic/start"), as their
 * maps share names with Quake's. A session is one page in one game, from its WebSocket's opening
 * to its last closing (a page that comes back within a minute, a reload, goes on with the same
 * session).
 */
final class UsageSource implements History.Source {

    /** A page that closed and comes back this soon goes on with its session */
    static final long REJOIN_MS = 60_000L;
    private static final int MAX_SESSIONS = 5000;
    /** A map's name as the server reports it */
    private static final Pattern MAP = Pattern.compile("[A-Za-z0-9_]{1,32}");

    private final SessionManager sm;

    /** A game as seen so far (the history's thread only) */
    private static final class Game {
        final String mode;
        final Map<String, Long> mapMs = new TreeMap<>();
        int maxPlayers;
        long lastSeen, stalls;

        Game(String mode) {
            this.mode = mode;
        }
    }

    /** A page in a game: its links (a page reconnecting may overlap the old one) */
    private static final class Session {
        final long start;
        int links;
        long closedAt;

        Session(long start) {
            this.start = start;
        }
    }

    private final Map<String, Game> games = new HashMap<>();
    private final Map<String, Session> sessions = new HashMap<>();

    UsageSource(SessionManager sm) {
        this.sm = sm;
    }

    /** A play page's WebSocket joined a game (key: the browser and the game). */
    synchronized void linked(String key) {
        Session s = sessions.get(key);
        if (s == null) {
            if (sessions.size() >= MAX_SESSIONS) {
                return;
            }
            s = new Session(System.currentTimeMillis());
            sessions.put(key, s);
        }
        s.links++;
        s.closedAt = 0;
    }

    /** That WebSocket left the game. */
    synchronized void unlinked(String key) {
        Session s = sessions.get(key);
        if (s != null && s.links > 0 && --s.links == 0) {
            s.closedAt = System.currentTimeMillis();
        }
    }

    static String mode(MatchSession m) {
        return m.getSettings().mode == MatchSession.Mode.SINGLE ? "single" : "match";
    }

    /** A map as the history keeps it: Quake's by name, a mission pack's or mod's with its folder. */
    static String mapKey(String game, String map) {
        return "id1".equals(game) ? map : game + "/" + map;
    }

    @Override
    public History.Reading read(long now, History h) {
        History.Reading r = new History.Reading();
        int cores = Runtime.getRuntime().availableProcessors();
        int linked = 0;
        double servers = 0;
        Set<String> running = new HashSet<>();
        for (MatchSession m : sm.listMatches()) {
            if (m.isEnded()) {
                continue;   // gone: counted below as it leaves
            }
            String id = m.getId();
            running.add(id);
            Game x = games.computeIfAbsent(id, k -> new Game(mode(m)));
            int people = m.getPages();
            linked += people;
            x.maxPlayers = Math.max(x.maxPlayers, people);
            String map = m.getMap();
            if (people > 0 && map != null && MAP.matcher(map).matches()) {
                x.mapMs.merge(mapKey(m.getSettings().game, map.toLowerCase(java.util.Locale.ROOT)),
                        x.lastSeen > 0 ? now - x.lastSeen : 0, Long::sum);
            }
            x.lastSeen = now;
            long st = m.getStalls();
            r.stalls += Math.max(0, st - x.stalls);
            x.stalls = st;
            servers += m.getCpuPercent();
            if (people > 0) {
                r.modes.merge(x.mode, 1, Integer::sum);
            }
        }
        // games gone since the last reading: ended (those nobody played in aren't games)
        for (Iterator<Map.Entry<String, Game>> it = games.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Game> e = it.next();
            if (!running.contains(e.getKey())) {
                Game x = e.getValue();
                if (x.maxPlayers > 0 && !x.mapMs.isEmpty()) {
                    Map<String, Long> minutes = new TreeMap<>();
                    x.mapMs.forEach((map, ms) -> minutes.put(map, Math.round(ms / 60000.0)));
                    h.gameEnded(x.mode, minutes);
                }
                it.remove();
            }
        }
        // sessions whose page has been gone for a minute: ended
        synchronized (this) {
            for (Iterator<Session> it = sessions.values().iterator(); it.hasNext(); ) {
                Session s = it.next();
                if (s.links <= 0 && now - s.closedAt > REJOIN_MS) {
                    h.sessionEnded((s.closedAt - s.start) / 60000.0);
                    it.remove();
                }
            }
        }
        r.players = linked;
        r.servers = servers / cores;
        return r;
    }
}
