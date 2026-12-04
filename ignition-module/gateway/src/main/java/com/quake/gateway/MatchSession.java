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

import com.dylibso.chicory.wasi.WasiExitException;
import com.quake.headless.NetHub;
import com.quake.headless.QuakeEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A game's server: a dedicated Quake server (WinQuake's -dedicated) on the gateway's network
 * ({@link NetHub}), with no video, sound or viewer of its own. Players are Quake's own client in
 * their browsers (QuakeNetServlet), so they join and leave at any time, as in Quake. A match stops
 * when nobody has played for the idle timeout; a single-player game (mode SINGLE, one player, in that
 * player's folder) when its page has gone.
 */
public final class MatchSession {

    private static final Logger logger = LoggerFactory.getLogger("Quake.Match");
    private static final Logger engineLog = LoggerFactory.getLogger("Quake.Engine");

    /** The server runs at Quake's own frame cap. */
    private static final int SERVER_FPS = 72;
    /** A wait longer than this between two passes of the server's loop is a stall (the Metrics page) */
    private static final long STALL_NANOS = 100_000_000L;

    /**
     * A single-player game is its one page's: it ends this long after the page closes (time enough to
     * reload), or if no page has come at all this long after it started (time enough for a slow first
     * download of the game data). Quake's own server would hold a gone player for five minutes.
     */
    private static final long PAGE_GONE_MS = 60_000;
    private static final long PAGE_NEVER_MS = 10 * 60_000;

    /** SINGLE: one player under the game's single-player rules (a browser client's own game). */
    public enum Mode { DEATHMATCH, COOP, SINGLE }

    /**
     * Takes the games' reports (engine/sv_report.c: the level, the players, the deaths since the
     * last), each game's a few times a second on its own thread while a level runs. Must not wait.
     */
    interface Reports {
        void report(MatchSession game, String text);
    }

    /** Who takes the reports; null (the default): none are made */
    private static volatile Reports reports;
    /** A game's report this often */
    private static final long REPORT_NANOS = 200_000_000L;

    /** Sets who takes the games' reports (null: none are made). */
    static void reports(Reports r) {
        reports = r;
    }

    public static final class Settings {
        public Mode mode = Mode.DEATHMATCH;
        public String game = "id1";
        public String gameLabel = "Quake";
        public String map = "dm1";
        public int maxPlayers = 8;
        public int fragLimit = 20;
        public int timeLimit = 15;    // minutes, 0 = none
        public int skill = 1;         // co-op: 0 easy, 1 normal, 2 hard, 3 nightmare
        public String hostName;       // the player who hosted it, for the start page
        /** Keep running with no players (set by the admin); otherwise it stops after the idle timeout. */
        public boolean persistent;
        /** A single-player game: the browser that started it, the only one (with the admin) that may play it. */
        public String owner;
        /** SINGLE: a save to start from (its slot, in the game's folder) instead of a new game on map */
        public String load;
        /** SINGLE: nobody signed in: the game's folder is its own, deleted when it ends */
        public boolean anonymous;
        /**
         * SINGLE: a new game with the full loadout: every weapon, full ammo, red armor and health (the play page
         * gives it, with Quake's give command, each time this level begins, but not from a save)
         */
        public boolean loadout;

        String modeLabel() {
            return mode == Mode.COOP ? "Co-op" : mode == Mode.SINGLE ? "Single Player" : "Deathmatch";
        }
    }

    private final String id;
    private final Settings settings;
    private final long createdMs = System.currentTimeMillis();
    private final CountDownLatch ready = new CountDownLatch(1);

    private volatile boolean running = true;
    private volatile boolean ended;
    private volatile String endReason = "";
    private volatile long endedMs;
    private volatile long idleMs;

    // State for the start page, refreshed by the server thread twice a second
    private volatile String address;
    private volatile String map = "";
    private volatile List<QuakeEngine.Player> players = Collections.emptyList();
    private volatile long emptySinceMs = System.currentTimeMillis();

    // Play pages connected to this game (QuakeNetServlet), and since when there have been none
    private final java.util.concurrent.atomic.AtomicInteger pages = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean hadPage;
    private volatile long pagelessSinceMs = createdMs;

    MatchSession(String id, Settings settings, long idleMs) {
        this.id = id;
        this.settings = settings;
        this.idleMs = idleMs;
    }

    private volatile File userdir;
    /** An anonymous game whose player signed in and kept its saves: copied there when it ends */
    private volatile java.nio.file.Path keepSavesIn;
    /** Run when the game has ended (SessionManager: an anonymous game's folder goes) */
    private volatile Runnable onEnd;

    /** The game's writable folder: its saves and the server's own files. */
    File getUserdir() { return userdir; }

    java.nio.file.Path getKeepSavesIn() { return keepSavesIn; }

    void keepSavesIn(java.nio.file.Path dir) { keepSavesIn = dir; }

    void onEnd(Runnable r) { onEnd = r; }

    void start(QuakeEngine.Program program, File basedir, File userdir, NetHub hub) {
        this.userdir = userdir;
        Thread t = new Thread(() -> run(program, basedir, userdir, hub), "Quake-Match-" + shortId());
        t.setDaemon(true);
        t.start();
    }

    /** Waits until the map is loaded and players can connect; false if the server ended instead. */
    boolean awaitReady(long timeoutMs) throws InterruptedException {
        return ready.await(timeoutMs, TimeUnit.MILLISECONDS) && !ended;
    }

    private void run(QuakeEngine.Program program, File basedir, File userdir, NetHub hub) {
        QuakeEngine.Config cfg = new QuakeEngine.Config();
        cfg.basedir = basedir.toPath();
        cfg.userdir = userdir.toPath();   // never write into the shared game folder
        cfg.net = hub;
        cfg.width = 320;                  // no one watches a dedicated server: smallest video mode
        cfg.height = 200;
        cfg.args.add("-dedicated");
        cfg.args.add(Integer.toString(settings.maxPlayers));
        switch (settings.game) {
            case "id1": break;
            case "hipnotic": cfg.args.add("-hipnotic"); break;
            case "rogue": cfg.args.add("-rogue"); break;
            default: cfg.args.add("-game"); cfg.args.add(settings.game);
        }
        // The match settings and map go on the command line. quake.rc runs them (stuffcmds) before
        // "startdemos", which on a dedicated server with no map yet would queue "map start".
        if (settings.mode == Mode.COOP) {
            addCommand(cfg, "coop", "1");
            addCommand(cfg, "skill", Integer.toString(settings.skill));
        } else if (settings.mode == Mode.SINGLE) {
            addCommand(cfg, "skill", Integer.toString(settings.skill));   // single player: neither coop nor deathmatch
        } else {
            addCommand(cfg, "deathmatch", "1");
        }
        if (settings.mode != Mode.SINGLE) {
            // A player whose page went without a disconnect frees the slot after a minute, not
            // Quake's five (a hidden tab still sends about once a second). A single-player game
            // ends with its page instead (PAGE_GONE_MS).
            addCommand(cfg, "net_messagetimeout", "60");
            addCommand(cfg, "pausable", "0");   // one player can't stop everyone's match (single player pauses)
        }
        addCommand(cfg, "fraglimit", Integer.toString(settings.fragLimit));
        addCommand(cfg, "timelimit", Integer.toString(settings.timeLimit));
        addCommand(cfg, "hostname", "Ignition");
        if (settings.load != null) {
            addCommand(cfg, "load", settings.load);   // the save's map, then the saved game (engine patch 07)
        } else {
            addCommand(cfg, "map", settings.map);
        }
        cfg.stdout = new LogStream(false);
        cfg.stderr = new LogStream(true);

        String reason = "Match ended";
        try (QuakeEngine engine = new QuakeEngine(program, cfg)) {
            address = engine.netAddress();
            logger.info("Quake: match {} starting: {} on {} ({}), up to {} players, at {}", shortId(),
                    settings.modeLabel(), settings.map, settings.game, settings.maxPlayers, address);

            long periodNs = 1_000_000_000L / SERVER_FPS;
            long next = System.nanoTime();
            long nextPoll = 0;
            long lastPass = 0;
            long nextReport = next;
            while (running) {
                // A stall: over 100 ms between two passes, once the game is ready (its first map's load isn't one)
                long pass = System.nanoTime();
                if (lastPass != 0 && pass - lastPass > STALL_NANOS && ready.getCount() == 0) {
                    stalls.incrementAndGet();
                }
                lastPass = pass;
                for (String c; (c = commands.poll()) != null; ) {
                    engine.command(c);   // run by the frame below
                }
                engine.frame();
                Reports r = reports;
                if (r != null && !map.isEmpty() && pass - nextReport >= 0) {
                    nextReport = pass + REPORT_NANOS;
                    r.report(this, engine.serverReport());
                }
                long now = System.currentTimeMillis();
                if (now >= nextPoll) {
                    nextPoll = now + 500;
                    sampleCpu(now);
                    memoryBytes = engine.memoryBytes();
                    map = engine.serverMap();
                    players = engine.serverPlayers();
                    if (map.equalsIgnoreCase(settings.map)) {
                        ready.countDown();   // the requested map is loaded: players can join
                    }
                    if (settings.mode == Mode.SINGLE && hadPage && pages.get() == 0 && now - pagelessSinceMs > PAGE_GONE_MS) {
                        reason = "Ended after its page was closed";
                        logger.info("Quake: stopping single-player game {} with no page", shortId());
                        break;
                    }
                    if (!hadPage) {
                        // Waiting for the first page (its game data may take a while to download):
                        // the idle clock starts when it comes
                        if (!settings.persistent && now - createdMs > PAGE_NEVER_MS) {
                            reason = settings.mode == Mode.SINGLE ? "Ended: its page never opened" : "Stopped: nobody joined";
                            logger.info("Quake: stopping game {}: no page came", shortId());
                            break;
                        }
                    } else if (!players.isEmpty()) {
                        emptySinceMs = 0;
                    } else if (emptySinceMs == 0) {
                        emptySinceMs = now;
                    } else if (!settings.persistent && now - emptySinceMs > idleMs) {
                        long min = idleMs / 60_000;
                        reason = "Stopped after " + min + (min == 1 ? " minute" : " minutes") + " with no players";
                        logger.info("Quake: stopping empty match {}", shortId());
                        break;
                    }
                }
                next += periodNs;
                long sleepNs = next - System.nanoTime();
                if (sleepNs > 0) {
                    Thread.sleep(sleepNs / 1_000_000L, (int) (sleepNs % 1_000_000L));
                } else if (sleepNs < -periodNs) {
                    next = System.nanoTime();
                }
            }
            if (!running) {
                reason = endReason.isEmpty() ? "Match ended" : endReason;
            }
            // Quit as a dedicated server does: every player is sent a disconnect right away
            try {
                engine.command("quit\n");
                engine.frame();
            } catch (WasiExitException e) {
                // expected: quit ends the engine
            }
        } catch (WasiExitException e) {
            reason = "The match server stopped" + (e.exitCode() == 0 ? "" : " with an error (code " + e.exitCode() + "; see the gateway log)");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            reason = "The match server stopped with an error: " + t.getMessage();
            logger.error("Quake: match {} failed", shortId(), t);
        } finally {
            if (endReason.isEmpty()) {
                endReason = reason;
            }
            ended = true;
            endedMs = System.currentTimeMillis();
            running = false;
            players = Collections.emptyList();
            ready.countDown();
            logger.info("Quake: match {} ended: {}", shortId(), endReason);
            Runnable r = onEnd;
            if (r != null) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    logger.warn("Quake: clean-up after game {} failed: {}", shortId(), e.getMessage());
                }
            }
        }
    }

    /** "+name value" on the engine's command line, run by quake.rc's stuffcmds. */
    private static void addCommand(QuakeEngine.Config cfg, String name, String value) {
        cfg.args.add("+" + name);
        cfg.args.add(value);
    }

    /** Console text for the server, run on its next frame (a line ends with a newline: one is added). */
    private final java.util.concurrent.ConcurrentLinkedQueue<String> commands = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** A console command for the game's server (any thread), run on its next frame. */
    void command(String text) {
        if (running && commands.size() < 32) {
            commands.add(text.endsWith("\n") ? text : text + "\n");
        }
    }

    /** Ends the match; every player in it is disconnected. */
    public void stop(String reason) {
        if (running && endReason.isEmpty()) {
            endReason = reason;
        }
        running = false;
    }

    /** Play pages connected to this game now. */
    public int getPages() { return pages.get(); }

    /** A play page joined this game's network. */
    void pageOpened() {
        pages.incrementAndGet();
        if (players.isEmpty()) {
            emptySinceMs = System.currentTimeMillis();   // the idle clock starts again: the player is on the way
        }
        hadPage = true;
    }

    /** Asked to stop, and not yet ended: it no longer counts against the caps. */
    public boolean isStopping() { return !running && !ended; }

    /** A play page left it (closed, reloaded, or lost its connection). */
    void pageClosed() {
        if (pages.decrementAndGet() <= 0) {
            pagelessSinceMs = System.currentTimeMillis();
        }
    }

    /** Most browsers a game remembers an address for (the oldest is forgotten past this). */
    private static final int MAX_ADDRESSES = 64;
    /** Each browser's address on this game's network, so a reload or reconnect gets it back. */
    private final Map<String, Integer> addresses = new java.util.LinkedHashMap<String, Integer>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
            return size() > MAX_ADDRESSES;
        }
    };

    /** The address this browser had in this game, or null (a new browser, or none). */
    synchronized Integer addressOf(String browser) {
        return browser == null ? null : addresses.get(browser);
    }

    synchronized void rememberAddress(String browser, int address) {
        if (browser != null) {
            addresses.put(browser, address);
        }
    }

    /**
     * The name each browser hosted or joined this match with (for the admin's connection log): a
     * join waits in joins until its page connects, then moves to names. Joining costs nothing (a
     * script can join with a new cookie each time), so joins that never connect only push out each
     * other, never the names of players who connected.
     */
    private final Map<String, String> joins = recent(MAX_ADDRESSES), names = recent(MAX_ADDRESSES);

    private static Map<String, String> recent(int max) {
        return new java.util.LinkedHashMap<String, String>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > max;
            }
        };
    }

    synchronized void rememberName(String browser, String name) {
        if (browser != null && name != null && !name.isEmpty()) {
            joins.put(browser, name);
        }
    }

    /** The name a browser hosted or joined this match with, or null: asked when its page connects. */
    synchronized String joinedName(String browser) {
        if (browser == null) {
            return null;
        }
        String joined = joins.remove(browser);
        if (joined != null) {
            names.put(browser, joined);
            return joined;
        }
        return names.get(browser);
    }

    private final java.util.concurrent.atomic.AtomicLong stalls = new java.util.concurrent.atomic.AtomicLong();

    /** Waits over 100 ms between two passes of the server's loop since it was ready (a level change is one). */
    public long getStalls() {
        return stalls.get();
    }

    void setIdleMs(long ms) {
        idleMs = ms;
    }

    public String getId() { return id; }
    public String shortId() { return id.substring(0, 8); }
    public Settings getSettings() { return settings; }
    public boolean isEnded() { return ended; }
    public String getEndReason() { return endReason; }
    public long getEndedMs() { return endedMs; }
    public long getCreatedMs() { return createdMs; }
    /** The server's network address, e.g. "10.0.0.3", once it has started. */
    public String getAddress() { return address; }

    /** The address as a number (as on the network), or 0 before the server has one. */
    int getAddressInt() {
        String a = address;
        if (a == null) {
            return 0;
        }
        int v = 0;
        for (String part : a.split("[.]")) {
            v = (v << 8) | Integer.parseInt(part);
        }
        return v;
    }
    /** The map now playing (it changes when a level ends). */
    public String getMap() { return map.isEmpty() ? settings.map : map; }
    public List<QuakeEngine.Player> getPlayers() { return players; }
    /** The server thread's CPU over the last few seconds, as a percentage of one core. */
    public double getCpuPercent() { return cpuPercent; }

    /** The server engine's memory (its WebAssembly memory), in bytes; 0 before it has started. */
    public long getMemoryBytes() { return memoryBytes; }
    /** Traffic to and from the play pages over the last few seconds, KB a second. */
    public double getDownKBs() { return downKBs; }
    public double getUpKBs() { return upKBs; }

    /** A packet went to (down) or came from a play page on this game's network: its bytes. */
    void countTraffic(boolean down, int bytes) {
        (down ? bytesDown : bytesUp).addAndGet(bytes);
    }

    private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();
    private volatile double cpuPercent, downKBs, upKBs;
    private volatile long memoryBytes;
    private final java.util.concurrent.atomic.AtomicLong bytesDown = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong bytesUp = new java.util.concurrent.atomic.AtomicLong();
    private long cpuMark = -1, cpuMarkMs = -1, downMark, upMark;

    /** Called on the server's own thread: its CPU time and traffic since the last mark, every 2 s or so. */
    private void sampleCpu(long nowMs) {
        boolean cpu = THREADS.isCurrentThreadCpuTimeSupported();
        long ns = cpu ? THREADS.getCurrentThreadCpuTime() : 0;
        long down = bytesDown.get(), up = bytesUp.get();
        if (cpuMarkMs < 0) {
            cpuMarkMs = nowMs;
        } else if (nowMs - cpuMarkMs >= 2000) {
            long ms = nowMs - cpuMarkMs;
            if (cpu) {
                cpuPercent = (ns - cpuMark) / 1e4 / ms;
            }
            downKBs = (down - downMark) / 1.024 / ms;
            upKBs = (up - upMark) / 1.024 / ms;
            cpuMarkMs = nowMs;
        } else {
            return;
        }
        cpuMark = ns;
        downMark = down;
        upMark = up;
    }

    /** The server's console output: debug in the gateway log, errors as warnings. */
    private final class LogStream extends OutputStream {
        private final boolean error;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        LogStream(boolean error) {
            this.error = error;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                String s = new String(line.toByteArray(), StandardCharsets.ISO_8859_1).replaceAll("[\\x00-\\x08\\x0b-\\x1f]", ".");
                line.reset();
                if (!s.isBlank()) {
                    if (error) {
                        engineLog.warn("[match {}] {}", shortId(), s);
                    } else {
                        engineLog.debug("[match {}] {}", shortId(), s);
                    }
                }
            } else if (line.size() < 4096) {
                line.write(b & 0x7f);
            }
        }
    }
}
