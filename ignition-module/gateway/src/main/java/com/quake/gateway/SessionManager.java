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

import com.quake.headless.QuakeEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Owns the compiled engine and every game's server: players' single-player games and the matches
 * they host, each a dedicated Quake server on the gateway's network that browser clients join. The
 * engine module is compiled to JVM bytecode once, in the background, when the module starts; every
 * server shares it.
 */
public final class SessionManager {

    private static final Logger logger = LoggerFactory.getLogger("Quake.SessionManager");

    /** Most single-player games running at once. */
    static final int DEFAULT_MAX_GAMES = 8;
    /** An ended game is forgotten after this long. */
    static final long ENDED_KEEP_MS = 5 * 60_000L;

    private final File quakeDir;
    private final CompletableFuture<QuakeEngine.Program> program;
    private final ScheduledExecutorService reaper;
    private final AccessControl access;
    private volatile int maxGames = DEFAULT_MAX_GAMES;
    /** A match with no players for this long is stopped. */
    private volatile long idleMs = 2 * 60_000L;
    private volatile long compileMs = -1;
    private final long startTimeMs = System.currentTimeMillis();

    /** Seconds since the module started. */
    long getUptimeSec() {
        return (System.currentTimeMillis() - startTimeMs) / 1000;
    }

    SessionManager(File quakeDir) {
        this.quakeDir = quakeDir;
        if (!quakeDir.isDirectory() && !quakeDir.mkdirs()) {
            logger.warn("Quake: could not create {}", quakeDir);
        }
        // Next to the game folder, so it survives module upgrades and game data changes
        access = new AccessControl(new File(quakeDir.getParentFile(), "quake-settings.properties"));
        players = new Players(new File(quakeDir.getParentFile(), "quake-players").toPath(), access.playerKey());
        clearAnonymous();
        applySettings(access.getSettings());
        program = CompletableFuture.supplyAsync(() -> {
            long t0 = System.nanoTime();
            try {
                QuakeEngine.Program p = QuakeEngine.Program.fromClasspath(true);
                compileMs = (System.nanoTime() - t0) / 1_000_000L;
                logger.info("Quake: engine compiled to JVM bytecode in {} ms", compileMs);
                return p;
            } catch (Exception e) {
                throw new IllegalStateException("Engine failed to load: " + e.getMessage(), e);
            }
        }, r -> {
            Thread t = new Thread(r, "Quake-EngineCompile");
            t.setDaemon(true);
            t.start();
        });
        reaper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Quake-Reaper");
            t.setDaemon(true);
            return t;
        });
        reaper.scheduleWithFixedDelay(this::reap, 10, 10, TimeUnit.SECONDS);
        reaper.scheduleWithFixedDelay(this::sample, 2, 2, TimeUnit.SECONDS);
        reaper.scheduleWithFixedDelay(this::sweep, 1, 60, TimeUnit.MINUTES);
        watchGc();
        // The admin's Metrics page (usage over time, counts only) and connection log, in the Quake folder
        usage = new UsageSource(this);
        history = new History(new File(quakeDir, "metrics/history"), usage, this::historyMapTitle);
        connections = new ConnectionLog(new File(quakeDir, "connections"), new File(quakeDir, "connection-log.properties"));
        connections.maps(id -> {
            MatchSession m = getMatch(id);
            return m == null || m.isEnded() ? null : m.getMap();
        });
    }

    // ── Metrics and the connection log ───────────────────────────────────────

    private final UsageSource usage;
    private final History history;
    private final ConnectionLog connections;

    /** The Metrics page's readings: pages in games, their sessions. */
    UsageSource getUsage() {
        return usage;
    }

    /** Usage over time, for the Metrics page. */
    History getHistory() {
        return history;
    }

    /** The admin's connection log. */
    ConnectionLog getConnections() {
        return connections;
    }

    /** A map's level name for the Metrics page: "e1m1", or "hipnotic/start" for a mission pack's or mod's. */
    private String historyMapTitle(String key) {
        int slash = key.indexOf('/');
        try {
            return slash < 0 ? mapTitle("id1", key) : mapTitle(key.substring(0, slash), key.substring(slash + 1));
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ── Resource use ─────────────────────────────────────────────────────────

    private final List<Runnable> gcUnwatch = new ArrayList<>();
    // Garbage collection pauses since the module started (concurrent GC work is not a pause)
    private final java.util.concurrent.atomic.AtomicLong gcPauses = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong gcPauseMs = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong gcMaxPauseMs = new java.util.concurrent.atomic.AtomicLong();
    private volatile double processCpuPercent = -1;

    private void sample() {
        try {
            java.lang.management.OperatingSystemMXBean os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean) {
                double load = ((com.sun.management.OperatingSystemMXBean) os).getProcessCpuLoad();
                processCpuPercent = load < 0 ? -1 : load * 100;
            }
        } catch (Throwable t) {
            logger.debug("Quake: resource sample failed: {}", t.toString());
        }
    }

    /** Counts every stop-the-world GC pause, from the collectors' notifications. */
    private void watchGc() {
        try {
            for (java.lang.management.GarbageCollectorMXBean gc : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
                if (!(gc instanceof javax.management.NotificationEmitter)) {
                    continue;
                }
                javax.management.NotificationEmitter emitter = (javax.management.NotificationEmitter) gc;
                javax.management.NotificationListener listener = (n, handback) -> {
                    if (!com.sun.management.GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(n.getType())) {
                        return;
                    }
                    com.sun.management.GarbageCollectionNotificationInfo info = com.sun.management.GarbageCollectionNotificationInfo
                            .from((javax.management.openmbean.CompositeData) n.getUserData());
                    String name = info.getGcName() + " " + info.getGcAction();
                    if (name.contains("Concurrent") || name.contains("Cycles")) {
                        return;   // runs beside the application threads (G1, ZGC, Shenandoah cycles)
                    }
                    long ms = info.getGcInfo().getDuration();
                    gcPauses.incrementAndGet();
                    gcPauseMs.addAndGet(ms);
                    gcMaxPauseMs.accumulateAndGet(ms, Math::max);
                };
                emitter.addNotificationListener(listener, null, null);
                gcUnwatch.add(() -> {
                    try {
                        emitter.removeNotificationListener(listener);
                    } catch (Exception e) {
                        // already gone
                    }
                });
            }
        } catch (Throwable t) {
            logger.info("Quake: garbage collection pauses not available: {}", t.toString());
        }
    }

    /** Gateway JVM process CPU as a percentage of all cores, or -1 if unknown. */
    double getProcessCpuPercent() {
        return processCpuPercent;
    }

    long getGcPauses() {
        return gcPauses.get();
    }

    long getGcPauseMs() {
        return gcPauseMs.get();
    }

    long getGcMaxPauseMs() {
        return gcMaxPauseMs.get();
    }

    AccessControl getAccess() {
        return access;
    }

    /** Applies the admin's game cap and idle timeout (running games keep going). */
    void applySettings(AccessControl.Settings s) {
        maxGames = s.maxGames;
        idleMs = s.idleMinutes * 60_000L;
        for (MatchSession m : matches.values()) {
            m.setIdleMs(idleMs);
        }
    }

    /**
     * Signed-in players and their folders (saves), next to the game folder: user-lib/quake-players/.
     * The game folder itself is only read.
     */
    private final Players players;

    Players getPlayers() {
        return players;
    }

    /** Anonymous games' folders left by a gateway that stopped without ending them. */
    private void clearAnonymous() {
        try {
            Players.deleteTree(players.root().resolve(Players.ANONYMOUS));
        } catch (java.io.IOException e) {
            logger.warn("Quake: could not clear old anonymous game folders: {}", e.getMessage());
        }
    }

    /** Every hour: the saves of players who haven't played for the admin's days go. */
    private void sweep() {
        try {
            List<java.nio.file.Path> playing = new ArrayList<>();
            for (MatchSession m : matches.values()) {
                if (!m.isEnded() && m.getUserdir() != null) {
                    playing.add(m.getUserdir().toPath());
                }
            }
            players.sweep(access.getSettings().savesKeptDays, playing);
        } catch (Exception e) {
            logger.warn("Quake: players' sweep failed", e);
        }
    }

    // ── Multiplayer ──────────────────────────────────────────────────────────

    /** The network every game's server and every play page (QuakeNetServlet) is on. */
    private final com.quake.headless.NetHub hub = new com.quake.headless.NetHub();
    private final Map<String, MatchSession> matches = new ConcurrentHashMap<>();
    /** Most matches running at once (single-player games have their own cap, maxGames). */
    static final int MAX_MATCHES = 8;
    private static final java.util.regex.Pattern MAP_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,32}");

    /**
     * Starts a player's own single-player game, owned by the browser that asked: a single-player
     * server in the signed-in player's folder (their saves), or, for nobody signed in, in a folder of
     * the game's own that goes when it ends. That browser's other single-player games end first, and
     * so does any game in the same player's folder: one game per player at a time, as two would
     * share the saves.
     */
    MatchSession startSingle(MatchSession.Settings settings, Players.Info me) {
        File folder = me != null ? me.dir.toFile() : null;
        for (MatchSession m : matches.values()) {
            if (!m.isEnded() && m.getSettings().mode == MatchSession.Mode.SINGLE
                    && (java.util.Objects.equals(m.getSettings().owner, settings.owner)
                        || (folder != null && folder.equals(m.getUserdir())))) {
                m.stop(java.util.Objects.equals(m.getSettings().owner, settings.owner)
                        ? "A new game was started in this browser" : "The player started a game in another browser");
            }
        }
        String id = UUID.randomUUID().toString();
        settings.anonymous = me == null;
        if (me != null) {
            players.touch(me);
        } else {
            folder = players.root().resolve(Players.ANONYMOUS).resolve(id).toFile();
        }
        return createMatch(settings, folder, id);
    }

    /** Starts a match server and waits until players can join. Throws {@link IllegalStateException} with a message for the user. */
    MatchSession createMatch(MatchSession.Settings settings) {
        // A folder no player can have: it starts with a dot
        return createMatch(settings, players.root().resolve(".match-server").toFile(), UUID.randomUUID().toString());
    }

    private MatchSession createMatch(MatchSession.Settings settings, File userdir, String id) {
        String dataError = checkGameData();
        if (dataError != null) {
            throw new IllegalStateException(dataError);
        }
        if (!MAP_NAME.matcher(settings.map).matches() || !maps(settings.game).contains(settings.map.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalStateException("There is no map " + settings.map + " in " + settings.gameLabel + ".");
        }
        QuakeEngine.Program p = program();
        MatchSession m;
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("The Quake module is stopping.");
            }
            boolean single = settings.mode == MatchSession.Mode.SINGLE;
            if (!single && runningMatches() >= MAX_MATCHES) {
                throw new IllegalStateException("All " + MAX_MATCHES + " matches are in use. Join one, or try again later.");
            }
            if (single && runningSingle() >= maxGames) {
                throw new IllegalStateException("All " + maxGames + " game slots are in use. Try again later.");
            }
            if (!userdir.isDirectory() && !userdir.mkdirs()) {
                throw new IllegalStateException("Could not create the folder " + userdir);
            }
            m = new MatchSession(id, settings, idleMs);
            if (settings.anonymous) {
                MatchSession game = m;
                m.onEnd(() -> endAnonymous(game));
            }
            matches.put(m.getId(), m);
            m.start(p, quakeDir, userdir, hub);
        }
        try {
            if (!m.awaitReady(30_000)) {
                m.stop("The match did not start");
                throw new IllegalStateException("The match did not start: " + m.getEndReason());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            m.stop("Interrupted");
            throw new IllegalStateException("The match did not start");
        }
        return m;
    }

    /** An anonymous game has ended: its saves go to the player who kept them, then its folder goes. */
    private void endAnonymous(MatchSession m) {
        java.nio.file.Path dir = m.getUserdir().toPath();
        java.nio.file.Path keep = m.getKeepSavesIn();
        try {
            if (keep != null) {
                Players.copySaves(dir, keep);
            }
        } catch (java.io.IOException e) {
            logger.warn("Quake: could not keep the saves of game {}: {}", m.shortId(), e.getMessage());
        }
        try {
            Players.deleteTree(dir);
        } catch (java.io.IOException e) {
            logger.warn("Quake: could not delete the folder of game {}: {}", m.shortId(), e.getMessage());
        }
    }

    /** The gateway's network: every game's server and the browser clients playing on them. */
    com.quake.headless.NetHub getHub() {
        return hub;
    }

    MatchSession getMatch(String id) {
        return id == null ? null : matches.get(id);
    }

    List<MatchSession> listMatches() {
        List<MatchSession> l = new ArrayList<>(matches.values());
        l.sort(Comparator.comparingLong(MatchSession::getCreatedMs));
        return l;
    }

    /** Single-player games running on the gateway. */
    int runningSingle() {
        int n = 0;
        for (MatchSession m : matches.values()) {
            if (!m.isEnded() && !m.isStopping() && m.getSettings().mode == MatchSession.Mode.SINGLE) {
                n++;
            }
        }
        return n;
    }

    /** Matches running: servers that several players join (not single-player games). */
    int runningMatches() {
        int n = 0;
        for (MatchSession m : matches.values()) {
            if (!m.isEnded() && !m.isStopping() && m.getSettings().mode != MatchSession.Mode.SINGLE) {
                n++;
            }
        }
        return n;
    }

    /** A game's maps: each with its level name ("" for none), and those in the game's own folder. */
    private static final class MapIndex {
        final long stamp;
        final java.util.SortedMap<String, String> titles;
        final java.util.Set<String> own;

        MapIndex(long stamp, java.util.SortedMap<String, String> titles, java.util.Set<String> own) {
            this.stamp = stamp;
            this.titles = titles;
            this.own = own;
        }
    }

    private final Map<String, MapIndex> mapCache = new ConcurrentHashMap<>();

    /**
     * A game's maps, read again when its files change: maps/*.bsp in its paks and its own maps/
     * folder, and Quake's (id1) too for mission packs and mods, which Quake also searches.
     */
    private MapIndex mapIndex(String game) {
        File dir = anyCase(quakeDir, game);
        File base = anyCase(quakeDir, "id1");
        long stamp = stamp(dir) * 31 + stamp(base);
        MapIndex cached = mapCache.get(game);
        if (cached != null && cached.stamp == stamp) {
            return cached;
        }
        java.util.TreeMap<String, String> own = new java.util.TreeMap<>(), all = new java.util.TreeMap<>();
        addMaps(dir, own);
        if (!"id1".equals(game)) {
            addMaps(base, all);   // the game's own maps override Quake's, as in the game
        }
        all.putAll(own);
        MapIndex index = new MapIndex(stamp, java.util.Collections.unmodifiableSortedMap(all),
                java.util.Collections.unmodifiableSet(own.keySet()));
        mapCache.put(game, index);
        return index;
    }

    /** The maps a game can load, lower case and sorted. */
    List<String> maps(String game) {
        return new ArrayList<>(mapIndex(game).titles.keySet());
    }

    /** A map's level name as the game shows it ("the Slipgate Complex"), or "". */
    String mapTitle(String game, String map) {
        String t = map == null ? null : mapIndex(game).titles.get(map.toLowerCase(java.util.Locale.ROOT));
        return t == null ? "" : t;
    }

    /** The maps in a game's own folder (all of Quake's for id1), not those it takes from Quake's. */
    java.util.Set<String> ownMaps(String game) {
        return mapIndex(game).own;
    }

    /** A game folder's paks and maps/ files, by name, size and time: changes when any of them does. */
    private static long stamp(File gameDir) {
        long s = 0;
        File[] files = gameDir == null ? null : gameDir.listFiles();
        if (files != null) {
            for (File f : files) {
                File[] inner = f.isDirectory() && f.getName().equalsIgnoreCase("maps") ? f.listFiles() : new File[] {f};
                for (File g : inner == null ? new File[0] : inner) {
                    s = s * 31 + g.getName().hashCode() + g.length() * 7 + g.lastModified();
                }
            }
        }
        return s;
    }

    /**
     * A game folder's maps and their level names, put into titles in the order the game searches
     * backwards: the loose maps/ files, then pak0, pak1, ... (a later pak overrides).
     */
    private static void addMaps(File gameDir, Map<String, String> titles) {
        File[] files = gameDir == null ? null : gameDir.listFiles();
        if (files == null) {
            return;
        }
        File[] paks = new File[10];
        for (File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (n.matches("pak[0-9]\\.pak")) {
                paks[n.charAt(3) - '0'] = f;
            } else if (n.equals("maps") && f.isDirectory()) {
                File[] maps = f.listFiles();
                if (maps != null) {
                    for (File m : maps) {
                        String mn = m.getName().toLowerCase(java.util.Locale.ROOT);
                        if (mn.endsWith(".bsp") && PakIndex.isLevel(mn)) {
                            titles.put(mn.substring(0, mn.length() - 4), PakIndex.title(m));
                        }
                    }
                }
            }
        }
        for (File pak : paks) {
            if (pak != null) {
                PakIndex.maps(pak, titles);
            }
        }
    }

    private QuakeEngine.Program program() {
        try {
            return program.get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("The engine is not available: " + rootMessage(e));
        }
    }

    int getMaxGames() {
        return maxGames;
    }

    File getQuakeDir() {
        return quakeDir;
    }

    /** "ready", "compiling" or the failure message. */
    String engineStatus() {
        if (!program.isDone()) {
            return "compiling";
        }
        try {
            program.join();
            return "ready";
        } catch (Exception e) {
            return rootMessage(e);
        }
    }

    long getCompileMs() {
        return compileMs;
    }

    /** Null if the game data looks usable (id1/pak0.pak, names in any case), otherwise what's wrong. */
    String checkGameData() {
        if (anyCase(anyCase(quakeDir, "id1"), "pak0.pak") != null) {
            return null;
        }
        return "No Quake game data: copy your id1 folder (pak0.pak, and pak1.pak for the full game) to "
                + new File(quakeDir, "id1");
    }

    /**
     * {"id1":["pak0.pak","pak1.pak"],...}: the paks the play page loads, for Quake (id1) and the
     * game when it's another. Numbered from pak0 up to the first missing one, as the engine loads
     * them; names as data/GAME/pakN.pak serves them. The page asks for no other pak, so a browser
     * logs no 404 for one that isn't there.
     */
    static String paksJson(File quakeDir, String game) {
        StringBuilder sb = new StringBuilder("{");
        for (String dir : "id1".equals(game) ? new String[] {"id1"} : new String[] {"id1", game}) {
            File d = anyCase(quakeDir, dir);
            sb.append(sb.length() > 1 ? "," : "").append(Pages.jsonString(dir)).append(":[");
            for (int i = 0; i < 10; i++) {
                File f = anyCase(d, "pak" + i + ".pak");
                if (f == null || !f.isFile()) {
                    break;
                }
                sb.append(i > 0 ? "," : "").append(Pages.jsonString("pak" + i + ".pak"));
            }
            sb.append(']');
        }
        return sb.append('}').toString();
    }

    /** Most branding images shown on the start page. */
    static final int MAX_BRANDING = 3;

    /**
     * Optional logos for the start page: up to three .png, .jpg, .jpeg or .svg files in
     * user-lib/quake/branding/, by name. Empty when the folder is missing.
     */
    List<String> brandingFiles() {
        List<String> names = new ArrayList<>();
        File dir = anyCase(quakeDir, "branding");
        File[] files = dir == null ? null : dir.listFiles(File::isFile);
        if (files != null) {
            for (File f : files) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".svg")) {
                    names.add(f.getName());
                }
            }
        }
        java.util.Collections.sort(names);
        return names.size() > MAX_BRANDING ? new ArrayList<>(names.subList(0, MAX_BRANDING)) : names;
    }

    /** A game to choose on the start page: its folder and how it is shown. */
    static final class Game {
        final String dir, label;

        Game(String dir, String label) {
            this.dir = dir;
            this.label = label;
        }
    }

    private static final java.util.regex.Pattern MOD_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,32}");

    /**
     * The games in the Quake folder: Quake itself, the two mission packs when their paks are there,
     * and any other folder with paks or a progs.dat as a mod (started with -game, as in WinQuake).
     */
    List<Game> availableGames() {
        List<Game> games = new ArrayList<>();
        games.add(new Game("id1", "Quake"));
        if (anyCase(anyCase(quakeDir, "hipnotic"), "pak0.pak") != null) {
            games.add(new Game("hipnotic", "Mission Pack 1: Scourge of Armagon"));
        }
        if (anyCase(anyCase(quakeDir, "rogue"), "pak0.pak") != null) {
            games.add(new Game("rogue", "Mission Pack 2: Dissolution of Eternity"));
        }
        File[] dirs = quakeDir.listFiles(File::isDirectory);
        if (dirs != null) {
            java.util.Arrays.sort(dirs);
            for (File d : dirs) {
                String n = d.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.equals("id1") || n.equals("hipnotic") || n.equals("rogue") || !MOD_NAME.matcher(d.getName()).matches()) {
                    continue;
                }
                File[] files = d.listFiles();
                boolean playable = false;
                if (files != null) {
                    for (File f : files) {
                        String fn = f.getName().toLowerCase(java.util.Locale.ROOT);
                        playable |= fn.equals("progs.dat") || fn.matches("pak[0-9]\\.pak");
                    }
                }
                if (playable) {
                    games.add(new Game(n, "Mod: " + d.getName()));
                }
            }
        }
        return games;
    }

    /** A child of dir whose name matches in any case, or null. */
    static File anyCase(File dir, String name) {
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        File exact = new File(dir, name);
        if (exact.exists()) {
            return exact;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().equalsIgnoreCase(name)) {
                    return f;
                }
            }
        }
        return null;
    }

    private void reap() {
        try {
            long now = System.currentTimeMillis();
            for (MatchSession m : matches.values()) {
                if (m.isEnded() && now - m.getEndedMs() > ENDED_KEEP_MS) {
                    matches.remove(m.getId());
                }
            }
        } catch (Exception e) {
            logger.warn("Quake: reaper error", e);
        }
    }

    /** Set as the module stops, under the same lock as starting a game: nothing starts after. */
    private boolean closed;

    void shutdown() {
        synchronized (this) {
            closed = true;
        }
        reaper.shutdownNow();
        gcUnwatch.forEach(Runnable::run);
        for (MatchSession m : matches.values()) {
            m.stop("The gateway module was stopped");
        }
        matches.clear();
        history.close();       // a last reading: the games just stopped count as ended
        connections.close();   // what's open ends now
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }
}
