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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The games' reports (engine/sv_report.c: the level, the players in it, the monsters near them,
 * the deaths since the last report), taken from each game a few times a second while anyone needs
 * them: the {@link GameTags} while the admin has them on, or the build's {@link Extension}. Off
 * otherwise, at no cost to the games. A report arrives on its game's thread and is only read here:
 * matches' events go to the tags' queue, the last report is kept for the extension. Once a second
 * the tags are flushed with the running matches.
 * <p>
 * Event texts name no one: "A player", unless the admin turned on names and the player signed in.
 */
final class GameReports implements MatchSession.Reports {

    private static final Logger logger = LoggerFactory.getLogger("Quake.GameReports");

    /** One report, parsed. */
    static final class Report {
        final long at = System.currentTimeMillis();
        /** The report as the engine wrote it */
        String text = "";
        double time;
        int monstersKilled, monstersTotal, secretsFound, secretsTotal, maxClients;
        /** The level is over: its intermission (the exit, or a deathmatch's frag or time limit) */
        boolean intermission;
        String map = "", levelName = "";
        final List<Player> players = new ArrayList<>();
        final List<Monster> monsters = new ArrayList<>();
        final List<String[]> events = new ArrayList<>();
    }

    /** A player in the game, by slot. */
    static final class Player {
        int slot, health, armor, ammo, score;
        /** firing: the attack button held at the report */
        boolean alive, firing;
        String address = "", armorName = "", weapon = "", ammoName = "";
        double x, y, z, yaw, pitch, speed;
        /** Shells, nails, rockets, cells */
        final int[] ammoByType = new int[4];
    }

    /** A live monster near a player. */
    static final class Monster {
        double x, y;
        String cls = "";
    }

    static final String[] AMMO_TYPES = {"Shells", "Nails", "Rockets", "Cells"};
    /** What a player can carry of each (Quake's own limits) */
    static final int[] AMMO_MAX = {100, 200, 100, 100};

    /** What a match's reports have shown so far (its game's thread only). */
    private static final class Seen {
        final Set<Integer> slots = new HashSet<>();
        String map = "";
        /** Seconds into the level at the last report: back to 0 when the level restarts */
        double time;
        boolean first = true, limitSaid, levelDone;
        volatile Report last;
    }

    private final SessionManager sessions;
    private volatile GameTags tags;
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();
    /** Signed-in players' names by game and address ("10.0.0.5"), for event texts with names on */
    private final Map<String, String> signedNames = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Quake-GameReports");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean on;

    GameReports(SessionManager sessions) {
        this.sessions = sessions;
    }

    void tags(GameTags t) {
        tags = t;
    }

    GameTags tags() {
        return tags;
    }

    void start() {
        timer.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    void stop() {
        timer.shutdownNow();
        MatchSession.reports(null);
    }

    /** A play page's link to a game: the sign-in name its player has (null: anonymous). */
    void linked(String game, String address, String signedName) {
        String key = game + "/" + host(address);
        if (signedName == null || signedName.isEmpty()) {
            signedNames.remove(key);
        } else {
            if (signedNames.size() > 2000) {
                signedNames.clear();
            }
            signedNames.put(key, signedName);
        }
    }

    /** The last report from a game (null: none yet, or reports are off). */
    Report last(String game) {
        Seen s = seen.get(game);
        return s == null ? null : s.last;
    }

    /** "10.0.0.5:26001" to "10.0.0.5" */
    static String host(String address) {
        int i = address == null ? -1 : address.indexOf(':');
        return i < 0 ? String.valueOf(address) : address.substring(0, i);
    }

    // ---------------------------------------------------------------- a report in (a game's thread)

    @Override
    public void report(MatchSession g, String text) {
        Report r = parse(text);
        if (r == null) {
            return;
        }
        Seen s = seen.computeIfAbsent(g.getId(), k -> new Seen());
        s.last = r;
        if (g.getSettings().mode != MatchSession.Mode.SINGLE) {
            matchEvents(g, s, r);
        }
        s.first = false;
        Extension x = GatewayHook.extension();
        if (x != null) {
            x.report(g, r);
        }
    }

    static Report parse(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Report r = new Report();
        r.text = text;
        try {
            for (String line : text.split("\n")) {
                String[] f = line.split("\t", -1);
                switch (f[0]) {
                    case "L":
                        if (f.length >= 10) {
                            r.time = Double.parseDouble(f[1]);
                            r.monstersKilled = Integer.parseInt(f[2]);
                            r.monstersTotal = Integer.parseInt(f[3]);
                            r.secretsFound = Integer.parseInt(f[4]);
                            r.secretsTotal = Integer.parseInt(f[5]);
                            r.maxClients = Integer.parseInt(f[6]);
                            r.intermission = f[7].equals("1");
                            r.map = f[8];
                            r.levelName = f[9].trim();
                        }
                        break;
                    case "P":
                        if (f.length >= 22) {
                            Player p = new Player();
                            p.slot = Integer.parseInt(f[1]);
                            p.address = f[2];
                            p.alive = f[3].equals("1");
                            p.health = Integer.parseInt(f[4]);
                            p.armor = Integer.parseInt(f[5]);
                            p.armorName = f[6];
                            p.weapon = f[7];
                            p.ammo = Integer.parseInt(f[8]);
                            p.ammoName = f[9];
                            p.score = Integer.parseInt(f[10]);
                            p.x = Double.parseDouble(f[11]);
                            p.y = Double.parseDouble(f[12]);
                            p.z = Double.parseDouble(f[13]);
                            p.yaw = Double.parseDouble(f[14]);
                            p.pitch = Double.parseDouble(f[15]);
                            p.speed = Double.parseDouble(f[16]);
                            for (int i = 0; i < 4; i++) {
                                p.ammoByType[i] = Integer.parseInt(f[17 + i]);
                            }
                            p.firing = f[21].equals("1");
                            r.players.add(p);
                        }
                        break;
                    case "M":
                        if (f.length >= 4) {
                            Monster m = new Monster();
                            m.x = Double.parseDouble(f[1]);
                            m.y = Double.parseDouble(f[2]);
                            m.cls = f[3];
                            r.monsters.add(m);
                        }
                        break;
                    case "K":
                    case "O":
                    case "D":
                        r.events.add(f);
                        break;
                    default:
                        break;
                }
            }
        } catch (RuntimeException e) {
            return null;   // a report cut short: the next one comes in 200 ms
        }
        return r;
    }

    /** A match's report into its events: kills, deaths, players joining and leaving, levels, the frag limit. */
    private void matchEvents(MatchSession g, Seen s, Report r) {
        GameTags t = tags;
        boolean publish = t != null && t.enabled();
        boolean coop = g.getSettings().mode == MatchSession.Mode.COOP;
        Set<Integer> now = new HashSet<>();
        for (Player p : r.players) {
            now.add(p.slot);
        }
        boolean restarted = r.time + 1 < s.time;   // the same level again (its clock went back)
        s.time = r.time;
        if (s.first) {   // what came before isn't news: the events may be old
            s.slots.addAll(now);
            s.map = r.map;
            s.levelDone = r.intermission;
            return;
        }
        if (!r.map.equals(s.map) || restarted) {
            s.map = r.map;
            s.limitSaid = false;
            s.levelDone = false;
            String title = r.levelName.isEmpty() ? "" : " (" + r.levelName + ")";
            if (publish) {
                post(t, g, coop ? "level_started" : "map_started",
                        coop ? "Level " + r.map + title + " started" : "New round on " + r.map + title + " (the frags start over)");
            }
        }
        if (!publish) {
            s.slots.clear();
            s.slots.addAll(now);
            s.levelDone = r.intermission;
            return;
        }
        for (Player p : r.players) {
            if (!s.slots.contains(p.slot)) {
                post(t, g, "joined", cap(who(g, r, p.slot)) + " joined on " + r.map);
            }
        }
        for (Integer slot : s.slots) {
            if (!now.contains(slot)) {
                post(t, g, "left", cap(who(g, null, slot)) + " left");
            }
        }
        s.slots.clear();
        s.slots.addAll(now);
        for (String[] e : r.events) {
            try {
                event(t, g, r, e);
            } catch (RuntimeException ex) {
                // a malformed line: skipped
            }
        }
        int limit = g.getSettings().mode == MatchSession.Mode.DEATHMATCH ? g.getSettings().fragLimit : 0;
        if (limit > 0 && !s.limitSaid) {
            for (Player p : r.players) {
                if (p.score >= limit) {
                    s.limitSaid = true;
                    post(t, g, "frag_limit", "Frag limit (" + limit + ") reached on " + r.map);
                    break;
                }
            }
        }
        if (coop && r.intermission && !s.levelDone) {
            post(t, g, "level_completed", "Level " + r.map + " completed");
        }
        s.levelDone = r.intermission;
    }

    private void event(GameTags t, MatchSession g, Report r, String[] e) {
        switch (e[0]) {
            case "K": {   // a player killed a monster
                int slot = Integer.parseInt(e[1]);
                if (slot >= 0) {
                    post(t, g, "kill", cap(who(g, r, slot)) + " killed " + article(monster(e[2])));
                }
                break;
            }
            case "O": {   // a player died
                int victim = Integer.parseInt(e[1]), attacker = Integer.parseInt(e[2]), weapon = Integer.parseInt(e[3]);
                String cls = e[4];
                int water = e.length > 5 ? Integer.parseInt(e[5]) : 0;
                if (attacker >= 0 && attacker != victim) {
                    if (g.getSettings().mode == MatchSession.Mode.COOP) {
                        post(t, g, "teamkill", cap(who(g, r, attacker)) + " killed " + who(g, r, victim) + " (friendly fire)");
                    } else {
                        String w = weapon(g.getSettings().game, weapon);
                        post(t, g, "kill", cap(who(g, r, attacker)) + " fragged " + who(g, r, victim) + (w.isEmpty() ? "" : " with the " + w));
                    }
                } else if (cls.startsWith("monster_")) {
                    post(t, g, "death", cap(who(g, r, victim)) + " was killed by " + article(monster(cls)));
                } else {
                    String w = attacker == victim && !cls.equals("suicide") ? weapon(g.getSettings().game, weapon) : "";
                    post(t, g, "suicide", cap(who(g, r, victim)) + " died (" + (w.isEmpty() ? cause(cls, water, attacker == victim) : "own " + w) + ")");
                }
                break;
            }
            default:
                break;
        }
    }

    private static void post(GameTags t, MatchSession g, String type, String text) {
        t.post(new GameTags.Event(g.getId(), type, text));
    }

    /** "A player", or a signed-in player's name with names on. */
    private String who(MatchSession g, Report r, int slot) {
        GameTags t = tags;
        if (t != null && t.names() && r != null) {
            for (Player p : r.players) {
                if (p.slot == slot) {
                    String n = signedNames.get(g.getId() + "/" + p.address);
                    if (n != null) {
                        return n;
                    }
                }
            }
        }
        return "a player";
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String article(String name) {
        return ("AEIOU".indexOf(Character.toUpperCase(name.charAt(0))) >= 0 ? "an " : "a ") + name;
    }

    // ---------------------------------------------------------------- names

    private static final Map<String, String> MONSTERS = new HashMap<>();

    static {
        String[][] m = {
                {"monster_army", "Grunt"}, {"monster_dog", "Rottweiler"}, {"monster_ogre", "Ogre"},
                {"monster_ogre_marksman", "Ogre"}, {"monster_knight", "Knight"}, {"monster_hell_knight", "Death Knight"},
                {"monster_wizard", "Scrag"}, {"monster_zombie", "Zombie"}, {"monster_demon1", "Fiend"},
                {"monster_shambler", "Shambler"}, {"monster_shalrath", "Vore"}, {"monster_enforcer", "Enforcer"},
                {"monster_fish", "Rotfish"}, {"monster_tarbaby", "Spawn"}, {"monster_boss", "Chthon"},
                {"monster_oldone", "Shub-Niggurath"},
                // Scourge of Armagon
                {"monster_scourge", "Centroid"}, {"monster_armagon", "Armagon"}, {"monster_gremlin", "Gremlin"},
                // Dissolution of Eternity
                {"monster_eel", "Electric Eel"}, {"monster_lava_man", "Hephaestus"}, {"monster_wrath", "Wrath"},
                {"monster_super_wrath", "Overlord"}, {"monster_mummy", "Mummy"}, {"monster_sword", "Phantom Swordsman"},
                {"monster_dragon", "Dragon"}, {"monster_morph", "Guardian"},
        };
        for (String[] e : m) {
            MONSTERS.put(e[0], e[1]);
        }
    }

    /** A monster's name as the game's players know it ("monster_army" is a Grunt). */
    static String monster(String cls) {
        String n = MONSTERS.get(cls);
        if (n != null) {
            return n;
        }
        String s = cls.startsWith("monster_") ? cls.substring(8) : cls;
        StringBuilder sb = new StringBuilder();
        for (String w : s.split("_")) {
            if (!w.isEmpty()) {
                sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return sb.length() == 0 ? "Monster" : sb.toString();
    }

    /** The weapon a player held (Quake's item bits; the mission packs add their own), "" when unknown. */
    static String weapon(String game, int bits) {
        if (game.equals("hipnotic")) {
            switch (bits) {
                case 1 << 16: return "proximity gun";
                case 1 << 7: return "Mjolnir";
                case 1 << 23: return "laser cannon";
                default: break;
            }
        }
        if (game.equals("rogue")) {
            switch (bits) {
                case 4096: return "lava nailgun";
                case 8192: return "lava super nailgun";
                case 16384: return "multi-grenade launcher";
                case 32768: return "multi-rocket launcher";
                case 65536: return "plasma gun";
                default: break;
            }
        }
        switch (bits) {
            case 4096: return "axe";
            case 1: return "shotgun";
            case 2: return "super shotgun";
            case 4: return "nailgun";
            case 8: return "super nailgun";
            case 16: return "grenade launcher";
            case 32: return "rocket launcher";
            case 64: return "thunderbolt";
            default: return "";
        }
    }

    /** How a player died by their own hand or the level's: the killer's class, the liquid the player was in. */
    static String cause(String cls, int watertype, boolean self) {
        if (cls.equals("suicide")) {
            return "suicide";
        }
        if (cls.equals("teledeath")) {
            return "telefragged";
        }
        if (self) {
            return "own weapon";
        }
        switch (watertype) {
            case -3: return "drowned";
            case -4: return "slime";
            case -5: return "lava";
            default: break;
        }
        if (cls.equals("door") || cls.startsWith("func_") || cls.equals("plat") || cls.equals("train")) {
            return "crushed";
        }
        if (cls.equals("worldspawn")) {
            return "fell";
        }
        return "the level";
    }

    // ---------------------------------------------------------------- once a second

    private void tick() {
        try {
            GameTags t = tags;
            Extension x = GatewayHook.extension();
            boolean want = (t != null && t.enabled()) || (x != null && x.wantsReports());
            if (want != on) {
                on = want;
                MatchSession.reports(want ? this : null);
                if (!want) {
                    seen.clear();
                }
                logger.info("Quake: the games' reports {}", want ? "on" : "off");
            }
            List<MatchSession> list = sessions.listMatches();
            Set<String> live = new HashSet<>();
            for (MatchSession g : list) {
                if (!g.isEnded()) {
                    live.add(g.getId());
                }
            }
            seen.keySet().retainAll(live);
            signedNames.keySet().removeIf(k -> !live.contains(k.substring(0, k.indexOf('/'))));
            if (t == null) {
                return;
            }
            List<GameTags.Running> running = new ArrayList<>();
            for (MatchSession g : list) {
                MatchSession.Settings st = g.getSettings();
                if (g.isEnded() || g.isStopping() || st.mode == MatchSession.Mode.SINGLE) {
                    continue;
                }
                Seen s = seen.get(g.getId());
                Report r = s == null ? null : s.last;
                int leader = 0;
                if (r != null) {
                    for (Player p : r.players) {
                        leader = Math.max(leader, p.score);
                    }
                }
                String map = r != null && !r.map.isEmpty() ? r.map : g.getMap();
                String mode = st.mode == MatchSession.Mode.COOP ? "co-op" : "deathmatch";
                int fragLimit = st.mode == MatchSession.Mode.DEATHMATCH ? st.fragLimit : 0;
                GameTags.Running run = new GameTags.Running(g.getId(), map, mode, r != null ? r.players.size() : g.getPlayers().size(),
                        st.maxPlayers, leader, fragLimit, fragLimit > 0 && leader >= fragLimit);
                if (r != null) {
                    run.levelName = r.levelName;
                    run.levelTime = (int) r.time;
                    run.monstersKilled = r.monstersKilled;
                    run.monstersTotal = r.monstersTotal;
                }
                running.add(run);
            }
            t.flush(running);
        } catch (Throwable e) {   // a scheduled task that throws stops for good
            logger.warn("Quake: game reports tick failed: {}", e.toString(), e);
        }
    }
}
