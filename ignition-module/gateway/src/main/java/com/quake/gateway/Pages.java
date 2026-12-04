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

import java.util.List;
import java.util.Locale;

/** HTML for the start, play and match link pages (dark theme, Quake's colors). */
final class Pages {

    private Pages() {
    }

    /** Quake's accent: titles, borders, buttons */
    static final String ACCENT = "#c87533";

    private static final String STYLE = ""
            + "* { box-sizing: border-box; margin: 0; padding: 0; }\n"
            + "body { background: #0d0d0d; color: #c8c8c8; font-family: 'Courier New', monospace; }\n"
            + ".page { padding: 24px; }\n"
            // Single Player and Multiplayer side by side (one column when narrow); Matches and Games full width below
            + ".cards { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; align-items: stretch; margin-bottom: 18px; }\n"
            + ".cards .card { margin-bottom: 0; }\n"
            + "@media (max-width: 1000px) { .cards { grid-template-columns: minmax(0, 1fr); } }\n"
            + ".player-bar { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 14px 18px; }\n"
            + ".player-bar .field { width: 200px; }\n"
            // The player: Anonymous or signed in, with Sign In or Sign Out, and a line on the saves
            + ".player-bar .field.wide { width: 260px; }\n"
            + ".acct { display: flex; align-items: center; justify-content: space-between; gap: 10px; background: #0d0d0d; border: 1px solid #383838; padding: 0 3px 0 10px; font-size: 13px; height: 31px; box-sizing: border-box; }\n"
            + ".acct .who { color: #c8c8c8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }\n"
            + ".acct .who.signed { color: #e8a33d; font-weight: bold; }\n"
            + ".acct .d-small-btn { padding: 3px 10px; }\n"
            + ".bar-note { flex-basis: 100%; margin-top: -4px; }\n"
            + ".bar-note b { color: #c8c8c8; font-weight: normal; }\n"
            + ".muted.anon-warn { color: #ff8844; margin-top: 8px; }\n"
            // The Saves card: a signed-in player's saves, newest first, to load or delete
            + ".saves { display: grid; grid-template-columns: repeat(auto-fill, minmax(330px, 1fr)); gap: 14px; }\n"
            + ".save { display: flex; justify-content: space-between; align-items: center; gap: 14px; background: #0d0d0d; border: 1px solid #3a2410; padding: 12px 14px; }\n"
            + ".save-name { color: #e0e0e0; font-weight: bold; font-size: 13px; }\n"
            + ".save-level { color: #e8a33d; font-size: 13px; margin-top: 4px; }\n"
            + ".save-game { color: #8a8a8a; font-size: 11px; margin-top: 2px; letter-spacing: 1px; text-transform: uppercase; }\n"
            + ".save-when { color: #8a8a8a; font-size: 11px; margin-top: 4px; }\n"
            + ".save-actions { display: flex; flex-direction: column; gap: 8px; flex: none; }\n"
            + ".save-actions .btn { width: auto; margin: 0; padding: 7px 16px; font-size: 11px; }\n"
            + ".save-actions .d-small-btn { text-align: center; }\n"
            + ".save-actions .d-small-btn.confirm { border-color: #ff6b6b; color: #ff6b6b; }\n"
            + ".saves-note { margin-top: 12px; }\n"
            + ".saves-note b { color: #c8c8c8; font-weight: normal; }\n"
            + ".ok { color: #88cc88; }\n"
            + ".bar-title { color: #c87533; font-size: 13px; font-weight: bold; text-transform: uppercase; letter-spacing: 3px; align-self: center; margin-right: 6px; }\n"
            + ".footer { border-top: 1px solid #1a1a1a; padding-top: 14px; margin-top: 8px; }\n"
            + ".footer-note { color: #808080; font-size: 11px; letter-spacing: 1px; }\n"
            + ".footer-note a { color: #9a9a9a; }\n"
            + ".footer-note a:hover { color: #ddd; }\n"
            + ".footer-notice { color: #6e6e6e; font-size: 11px; margin-top: 6px; }\n"
            + ".btn-row { display: flex; gap: 12px; }\n"
            + ".btn-row .btn { flex: 1; }\n"
            + ".btn-alt { background: #1a1a1a; color: #ddd; border-color: #555; }\n"
            + ".btn-alt:hover { background: #333; border-color: #c87533; }\n"
            + ".card .check { margin-top: 14px; }\n"
            + ".header { border-bottom: 1px solid #333; padding-bottom: 14px; margin-bottom: 8px; }\n"
            + ".header-row { display: flex; align-items: center; gap: 18px; }\n"
            + ".header-logo { height: 110px; width: auto; border-radius: 3px; }\n"
            + ".header-text { display: flex; flex-direction: column; gap: 6px; }\n"
            + ".header-title { color: #c87533; font-size: 28px; font-weight: bold; text-transform: uppercase; letter-spacing: 6px; }\n"
            + ".header-desc { color: #b4b4b4; font-size: 13px; letter-spacing: 3px; text-transform: uppercase; }\n"
            + ".header-credit { color: #8c8c8c; font-size: 12px; letter-spacing: 1px; }\n"
            + ".header-credit a { color: #e8a33d; font-weight: bold; }\n"
            // Optional logos under the header (user-lib/quake/branding/), faded so they stay in the background
            + ".branding-row { display: flex; align-items: center; gap: 32px; margin-top: 10px; padding-top: 10px; border-top: 1px solid #1e1e1e; }\n"
            + ".branding-logo { height: 26px; width: auto; opacity: 0.55; }\n"
            + ".stats-bar { display: flex; align-items: center; flex-wrap: wrap; color: #999; font-size: 12px; margin: 10px 0 22px 0; }\n"
            + ".stats-bar .sep { margin: 0 10px; color: #444; }\n"
            + ".stat-ver { color: #9a9a9a; }\n"
            + ".stat-links { margin-left: auto; display: flex; gap: 14px; }\n"
            + ".stat-link { color: #e8a33d; font-size: 12px; text-decoration: none; letter-spacing: 1px; text-transform: uppercase; }\n"
            + ".stat-link:hover { color: #ffc266; text-decoration: underline; }\n"
            + ".warn { background: #1a0a00; border: 1px solid #663300; color: #ff8844; padding: 9px 16px; font-size: 12px; margin-bottom: 18px; letter-spacing: 1px; }\n"
            + ".card { background: #111; border: 1px solid #2a2a2a; padding: 20px 22px; margin-bottom: 18px; }\n"
            + ".card-title { color: #c87533; font-size: 13px; font-weight: bold; text-transform: uppercase; letter-spacing: 3px; margin-bottom: 16px; padding-bottom: 10px; border-bottom: 1px solid #2a2a2a; }\n"
            + ".fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 14px; }\n"
            + ".field label { display: block; color: #aaa; font-size: 12px; text-transform: uppercase; letter-spacing: 2px; margin-bottom: 6px; }\n"
            + "select { background: #0d0d0d; border: 1px solid #383838; color: #c8c8c8; font-family: inherit; font-size: 13px; padding: 7px 10px; width: 100%; outline: none; }\n"
            + "select:focus { border-color: #c87533; }\n"
            + ".check { display: flex; align-items: center; gap: 8px; font-size: 13px; margin-top: 14px; }\n"
            + ".btn { display: block; width: 100%; background: #4a2a0e; color: #ffe0c0; border: 1px solid #c87533; font-family: inherit; font-size: 12px; font-weight: bold; text-transform: uppercase; letter-spacing: 3px; padding: 10px 0; cursor: pointer; margin-top: 18px; }\n"
            + ".btn:hover { background: #c87533; color: #fff; }\n"
            + ".btn:disabled { opacity: .5; cursor: default; }\n"
            + ".btn:disabled:hover { background: #4a2a0e; color: #ffe0c0; }\n"
            + ".btn-alt:disabled:hover { background: #1a1a1a; color: #ddd; }\n"
            + ".error { color: #ff6b6b; font-size: 12px; margin-top: 10px; min-height: 14px; }\n"
            + "table { width: 100%; border-collapse: collapse; font-size: 12px; }\n"
            + ".table-wrap { overflow-x: auto; }\n"   // a wide table scrolls inside its card
            + "td.nowrap { white-space: nowrap; }\n"
            + "th, td { text-align: left; padding: 6px 8px; border-bottom: 1px solid #222; }\n"
            + "th { color: #888; text-transform: uppercase; letter-spacing: 1px; font-weight: normal; }\n"
            + "a { color: #e8a33d; text-decoration: none; }\n"
            + "a:hover { text-decoration: underline; }\n"
            + ".muted { color: #8a8a8a; font-size: 12px; line-height: 1.5; }\n";

    /** The play password prompt and the Admin Settings dialog (drawn by static/admin.js). */
    private static final String DIALOG_STYLE = ""
            + "input[type=text], input[type=password], input[type=number] { background: #0d0d0d; border: 1px solid #383838; color: #c8c8c8; font-family: inherit; font-size: 13px; padding: 7px 10px; width: 100%; outline: none; }\n"
            + "input[type=text]:focus, input[type=password]:focus, input[type=number]:focus { border-color: #c87533; }\n"
            + ".dialog { display: none; position: fixed; inset: 0; background: rgba(0,0,0,.92); z-index: 100; align-items: center; justify-content: center; overflow-y: auto; padding: 24px 0; }\n"
            + ".dialog.visible { display: flex; }\n"
            + ".dialog-box { background: #111; border: 1px solid #5a3414; padding: 30px 34px; width: 100%; max-width: 480px; margin: auto; }\n"
            + ".dialog-box.small { max-width: 360px; text-align: center; }\n"
            + ".d-title { color: #c87533; font-size: 14px; font-weight: bold; text-transform: uppercase; letter-spacing: 4px; text-align: center; margin-bottom: 14px; }\n"
            + ".d-text { color: #b4b4b4; font-size: 12px; line-height: 1.5; margin-bottom: 16px; }\n"
            + ".d-section { color: #c87533; font-size: 12px; font-weight: bold; text-transform: uppercase; letter-spacing: 3px; margin: 22px 0 10px; padding-bottom: 6px; border-bottom: 1px solid #2a2a2a; }\n"
            + ".d-field { margin-bottom: 12px; }\n"
            + ".d-field label { display: block; color: #aaa; font-size: 12px; text-transform: uppercase; letter-spacing: 2px; margin-bottom: 6px; }\n"
            + ".d-hint { color: #8c8c8c; font-size: 11px; line-height: 1.5; margin-top: 5px; }\n"
            + ".d-msg { color: #ff6b6b; font-size: 12px; min-height: 16px; margin: 10px 0 4px; line-height: 1.4; }\n"
            + ".d-msg.ok { color: #88cc88; }\n"
            + ".d-row { display: flex; gap: 8px; }\n"
            + ".d-row input { flex: 1; letter-spacing: 1px; }\n"
            + ".d-actions { display: flex; align-items: center; gap: 18px; }\n"
            + ".d-actions .btn { width: auto; padding: 10px 22px; margin-top: 6px; }\n"
            + ".d-link { background: none; border: none; color: #9a9a9a; font-family: inherit; font-size: 12px; letter-spacing: 1px; text-transform: uppercase; cursor: pointer; padding: 6px 0; }\n"
            + ".d-link:hover { color: #ddd; text-decoration: underline; }\n"
            + ".d-link.block { display: block; margin: 14px auto 0; }\n"
            + ".d-small-btn { background: #1a1a1a; color: #ddd; border: 1px solid #444; font-family: inherit; font-size: 11px; letter-spacing: 1px; text-transform: uppercase; padding: 6px 12px; cursor: pointer; white-space: nowrap; }\n"
            + ".d-small-btn:hover { border-color: #c87533; color: #fff; }\n"
            + ".d-footer { display: flex; justify-content: space-between; margin-top: 24px; padding-top: 10px; border-top: 1px solid #2a2a2a; }\n"
            + ".end-btn { background: #2a1405; color: #ffd0a8; border: 1px solid #7a4318; font-family: inherit; font-size: 10px; letter-spacing: 1px; text-transform: uppercase; padding: 3px 9px; margin-left: 8px; cursor: pointer; }\n"
            + ".end-btn:hover { background: #c87533; color: #fff; }\n"
            + ".join-btn, .link-btn { background: #4a2a0e; color: #ffe0c0; border: 1px solid #c87533; font-family: inherit; font-size: 10px; letter-spacing: 1px; text-transform: uppercase; padding: 3px 9px; margin-left: 8px; cursor: pointer; }\n"
            + ".link-btn { background: #1a1a1a; color: #ccc; border-color: #444; }\n"
            + ".join-btn:hover { background: #c87533; color: #fff; }\n"
            + ".link-btn:hover { border-color: #c87533; color: #fff; }\n"
            + ".join-btn:disabled { opacity: .5; cursor: default; }\n"
            + "tr.picked td { background: #2a1a0a; }\n";

    /**
     * The start page. selectedMatch is the match a shared link points at (?match=ID), shown
     * highlighted, or null. viewer is this browser's id: the Games table opens only its own
     * single-player games (all of them for the admin). me is the signed-in player, or null.
     */
    static String landing(SessionManager sm, boolean admin, String selectedMatch, String viewer, Players.Info me) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
          .append("<title>Ignition Quake</title><style>").append(STYLE).append(DIALOG_STYLE).append("</style></head><body>")
          // Play password prompt, shown when a game is started and the password is needed
          .append("<div class=\"dialog\" id=\"playDialog\"><div class=\"dialog-box small\">")
          .append("<div class=\"d-title\">Password Required</div>")
          .append("<div class=\"d-text\">Enter the play password to start a game.</div>")
          .append("<input type=\"password\" id=\"playPw\" autocomplete=\"off\" placeholder=\"Play password\">")
          .append("<div class=\"d-actions\" style=\"justify-content:center\"><button class=\"btn\" id=\"playOk\">Enter</button></div>")
          .append("<div class=\"d-msg\" id=\"playMsg\"></div>")
          .append("<button class=\"d-link block\" id=\"playCancel\">Cancel</button>")
          .append("<button class=\"d-link block\" id=\"playAdmin\">Gateway admin? Open Admin Settings</button>")
          .append("</div></div>")
          // Sign In (static/start.js): a name and password find the player, or make a new one
          .append("<div class=\"dialog\" id=\"signDialog\"><div class=\"dialog-box small\">")
          .append("<div class=\"d-title\">Sign In</div>")
          .append("<div class=\"d-text\" id=\"signText\">Your saves are kept on the gateway under your name and password, ")
          .append("for any browser you sign in from. A name and password not used before make a new player.</div>")
          .append("<div class=\"d-field\"><label for=\"signName\">Name</label><input type=\"text\" id=\"signName\" maxlength=\"15\" ")
          .append("autocomplete=\"username\" spellcheck=\"false\"></div>")
          .append("<div class=\"d-field\"><label for=\"signPw\">Password</label><input type=\"password\" id=\"signPw\" ")
          .append("autocomplete=\"current-password\"></div>")
          .append("<label class=\"check\" id=\"signKeepRow\" style=\"display:none\"><input type=\"checkbox\" id=\"signKeep\" checked> ")
          .append("<span id=\"signKeepText\">Keep the saves of the game you're playing</span></label>")
          .append("<div class=\"d-actions\" style=\"justify-content:center\"><button class=\"btn\" id=\"signOk\">Sign In</button></div>")
          .append("<div class=\"d-msg\" id=\"signMsg\"></div>")
          .append("<button class=\"d-link block\" id=\"signCancel\">Cancel</button>")
          .append("</div></div>")
          // A name for a match (static/start.js): asked of an anonymous player joining from a
          // shared link, or joining or hosting with Name in Matches empty
          .append("<div class=\"dialog\" id=\"nameDialog\"><div class=\"dialog-box small\">")
          .append("<div class=\"d-title\" id=\"nameTitle\">Join Match</div>")
          .append("<div class=\"d-text\">Choose the name the other players will see.</div>")
          .append("<input type=\"text\" id=\"nameAsk\" maxlength=\"15\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"Your name\">")
          .append("<div class=\"d-msg\" id=\"nameMsg\"></div>")
          .append("<div class=\"d-actions\" style=\"justify-content:center\"><button class=\"btn\" id=\"nameOk\">Join</button></div>")
          .append("<button class=\"d-link block\" id=\"nameSignIn\">Sign in instead</button>")
          .append("<button class=\"d-link block\" id=\"nameCancel\">Cancel</button>")
          .append("</div></div>")
          .append("<div class=\"dialog\" id=\"adminDialog\"><div class=\"dialog-box\" id=\"adminBox\"></div></div>")
          .append("<div class=\"page\">")
          .append(header(sm));

        if (sm == null) {
            sb.append("<div class=\"warn\" style=\"margin-top:20px\">The Quake module is not running. Check the gateway log.</div>");
            return sb.append("</div></body></html>").toString();
        }

        String engine = sm.engineStatus();
        String data = sm.checkGameData();
        long up = sm.getUptimeSec();
        sb.append("<div class=\"stats-bar\"><span>Games: ").append(sm.runningSingle()).append(" / ").append(sm.getMaxGames()).append("</span>")
          .append("<span class=\"sep\">|</span><span>Matches: ").append(sm.runningMatches()).append(" / ").append(SessionManager.MAX_MATCHES).append("</span>")
          .append("<span class=\"sep\">|</span><span id=\"uptime\" data-start=\"").append(up).append("\">Uptime: ")
          .append(fmtUptime(up)).append("</span>")
          .append("<span class=\"sep\">|</span><span class=\"stat-ver\">Ignition Build ").append(esc(GatewayHook.getIgnitionVersion())).append("</span>")
          .append("<span class=\"sep\">|</span><span class=\"stat-ver\">Quake Module Build ").append(esc(GatewayHook.getModuleVersion())).append("</span>")
          .append("<span class=\"sep\">|</span><span>Game Data: ").append(data == null ? "<span class=\"ok\">Ready</span>" : "Missing").append("</span>")
          .append("<span class=\"stat-links\">")
          .append("<a class=\"stat-link\" href=\"/system/quake/controls\" target=\"_blank\" rel=\"noopener\">[Controls Help]</a>")
          .append(admin ? "<a class=\"stat-link\" href=\"/system/quake/metrics\">[Metrics]</a>" : "")
          .append("<a class=\"stat-link\" href=\"#\" id=\"adminLink\">[Admin Settings]</a>")
          .append("<a class=\"stat-link\" href=\"/system/quake\">[Refresh]</a>")
          .append("</span></div>");
        if (!"ready".equals(engine) && !"compiling".equals(engine)) {
            sb.append("<div class=\"warn\">Engine failed to load: ").append(esc(engine)).append("</div>");
        }
        if (data != null) {
            sb.append("<div class=\"warn\">").append(esc(data)).append("</div>");
        }

        List<SessionManager.Game> available = sm.availableGames();
        String[][] gameOptions = new String[available.size()][];
        java.util.Map<String, String> labels = new java.util.HashMap<>();
        for (int i = 0; i < gameOptions.length; i++) {
            gameOptions[i] = new String[] {available.get(i).dir, available.get(i).label};
            labels.put(available.get(i).dir, available.get(i).label);
        }
        String disabled = data != null ? " disabled" : "";

        // Player bar: who plays (anonymous, or signed in: Players), and what every game you start or
        // join uses (static/start.js keeps the renderer and frame rate in the browser for the play
        // page). Frame Rate: the game's frames on every Nth display refresh (client/web/play.js)
        int kept = sm.getAccess().getSettings().savesKeptDays;
        String note = me == null
                ? "Playing anonymously: you can save and load while you play, but <b>your saves are deleted when your game "
                    + "ends</b> (End Game, quitting, a new game, or a minute after you close it). <b>Sign In</b> with a name "
                    + "and password to keep them, and to play them from any browser."
                : "Signed in as <b>" + esc(me.name) + "</b> (" + plural(Players.saveCount(me.dir), "save") + "): shown in the "
                    + "game as " + esc(me.name) + ", and your saves are kept on the gateway"
                    + (kept > 0 ? " until <b>" + plural(kept, "day") + "</b> after you last play" : "")
                    + ". Sign in with the same name and password in any browser to play them there.";
        sb.append("<div class=\"card player-bar\"><div class=\"bar-title\">Player</div>")
          .append("<div class=\"field wide\"><div class=\"acct\" id=\"acct\"")
          .append(me != null ? " data-player=\"" + esc(me.name) + "\"" : "").append(">")
          .append(me != null ? "<span class=\"who signed\">" + esc(me.name) + "</span><button class=\"d-small-btn\" id=\"signOut\">Sign Out</button>"
                  : "<span class=\"who\">Anonymous</span><button class=\"d-small-btn\" id=\"signIn\">Sign In</button>")
          .append("</div></div>")
          .append(select("renderer", "Renderer", new String[][] {{"gl", "GLQuake (OpenGL)"}, {"soft", "Software (WinQuake)"}}, "gl"))
          .append(select("fps", "Frame Rate", new String[][] {{"120", "Up to 120"}, {"60", "Up to 60"}, {"display", "Display Rate"}}, "120"))
          .append("<div class=\"muted bar-note\">").append(note).append("</div>")
          .append("</div>");

        // The games: players' single-player games, and matches
        List<MatchSession> matches = new java.util.ArrayList<>();
        List<MatchSession> games = new java.util.ArrayList<>();
        for (MatchSession m : sm.listMatches()) {
            if (m.getSettings().mode == MatchSession.Mode.SINGLE) {
                games.add(m);
            } else if (!m.isEnded() && !m.isStopping()) {   // an ended match leaves the list
                matches.add(m);
            }
        }
        // Continue My Game: this browser's running game (for a signed-in player, not an anonymous
        // one whose saves aren't theirs: they go with it); without one, the player's newest save
        MatchSession mine = null;
        for (MatchSession m : games) {
            MatchSession.Settings ms = m.getSettings();
            boolean notTheirs = me != null && ms.anonymous && !me.dir.equals(m.getKeepSavesIn());
            if (!m.isEnded() && !m.isStopping() && viewer.equals(ms.owner) && !notTheirs) {
                mine = m;
            }
        }
        List<Players.Save> saves = me != null ? Players.saves(me.dir) : List.of();
        Players.Save newest = null;
        for (Players.Save s : saves) {
            if (labels.containsKey(s.game) && data == null) {
                newest = s;
                break;
            }
        }

        sb.append("<div class=\"cards\">");
        // Single Player: the game, its skill, and the level to start on (static/start.js lists the
        // chosen game's levels, in the order they are played)
        sb.append("<div class=\"card\"><div class=\"card-title\">Single Player</div><div class=\"fields\">")
          .append(select("spGame", "Game", gameOptions, "id1"))
          .append(select("spSkill", "Skill", SKILL_OPTIONS, "1"))
          .append(select("spMap", "Level", new String[][] {{"start", "start"}}, "start"))
          .append("</div>")
          .append("<label class=\"check\" style=\"margin:12px 0 0 0\" ")
          .append("title=\"Every weapon with full ammo, 200 red armor and 100 health as the level begins, and again if you die there. ")
          .append("No keys, runes or powerups. Not when loading a save. Off: the shotgun alone, as Quake itself starts a level.\">")
          .append("<input type=\"checkbox\" id=\"loadout\"> Start with Full Health, Armor and Weapons</label>")
          .append("<div class=\"btn-row\"><button class=\"btn\" id=\"spStart\"").append(disabled).append(">Start Game</button>")
          .append("<button class=\"btn btn-alt\" id=\"spContinue\"")
          .append(mine != null ? " data-game=\"" + mine.getId() + "\" title=\"Back to your running game\""
                  : newest != null ? " data-load=\"" + esc(newest.slot) + "\" data-loadgame=\"" + esc(newest.game)
                    + "\" title=\"No game running: loads your newest save, " + esc(saveLabel(sm, newest)) + "\""
                  : " disabled title=\"" + (me != null ? "No game running, and no saves yet" : "No game of yours is running") + "\"")
          .append(">Continue My Game</button></div>")
          .append("<div class=\"error\" id=\"spErr\"></div>")
          .append("<div class=\"muted\">The game runs on the gateway; your browser draws it. A first visit downloads the ")
          .append("game's data (about 50 MB for the full game) before play; later visits use the copy kept in this browser.</div>")
          .append(me == null ? "<div class=\"muted anon-warn\">Anonymous: this game's saves are deleted when it ends.</div>" : "")
          .append("</div>");

        // Multiplayer: host a match (static/start.js fills the chosen game's maps for the mode).
        // Name in Matches: the name other players see (the signed-in player's own name, fixed)
        sb.append("<div class=\"card\"><div class=\"card-title\">Multiplayer</div><div class=\"fields\">")
          .append("<div class=\"field\"><label for=\"player\">Name in Matches</label><input type=\"text\" id=\"player\" maxlength=\"15\" ")
          .append(me != null ? "value=\"" + esc(me.name) + "\" disabled style=\"opacity:.75\" title=\"Your sign-in name\" "
                  : "placeholder=\"Shown to other players\" ")
          .append("autocomplete=\"off\" spellcheck=\"false\"></div>")
          .append(select("mpMode", "Mode", new String[][] {{"deathmatch", "Deathmatch"}, {"coop", "Co-op"}}, "deathmatch"))
          .append(select("mpGame", "Game", gameOptions, "id1"))
          .append("<div class=\"field\"><label for=\"mpMap\">Map</label><select id=\"mpMap\"></select></div>")
          .append(select("mpMax", "Max Players", new String[][] {{"2", "2"}, {"4", "4"}, {"8", "8"}, {"16", "16"}}, "8"))
          .append("<div class=\"field dm-only\"><label for=\"mpFrag\">Frag Limit</label><input type=\"number\" id=\"mpFrag\" min=\"0\" max=\"999\" value=\"20\"></div>")
          .append("<div class=\"field dm-only\"><label for=\"mpTime\">Time Limit (Minutes)</label><input type=\"number\" id=\"mpTime\" min=\"0\" max=\"999\" value=\"15\"></div>")
          .append("<div class=\"field coop-only\">").append(selectInner("mpSkill", "Skill", SKILL_OPTIONS, "1")).append("</div>")
          .append("</div>");
        if (admin) {
            sb.append("<label class=\"check\" title=\"Admin only: the match keeps running with no players until you end it\">")
              .append("<input type=\"checkbox\" id=\"mpPersist\"> Keep Running When Empty (Admin)</label>");
        }
        sb.append("<div class=\"btn-row\"><button class=\"btn\" id=\"mpHost\"").append(disabled).append(">Host and Play</button>")
          .append("<button class=\"btn btn-alt\" id=\"mpServer\"").append(disabled).append(">Start Server Only</button></div>")
          .append("<div class=\"error\" id=\"mpErr\"></div>")
          .append("<div class=\"muted\">Host and Play starts the match and joins it. Start Server Only starts it for others: ")
          .append("share it with Link below. Limits of 0 mean none.</div></div>");
        sb.append("</div>");

        // Saves: a signed-in player's, newest first, to load (a new game from the save) or delete
        sb.append("<div class=\"card\"><div class=\"card-title\">Saves</div>");
        if (me == null) {
            sb.append("<div class=\"muted\">You're playing anonymously, so your saves aren't kept: each game's go with it. ")
              .append("<a href=\"#\" class=\"stat-link\" id=\"savesSignIn\">[Sign In]</a> with a name and password to keep them, ")
              .append("and they're listed here to load or delete, from any browser.</div>");
        } else if (saves.isEmpty()) {
            sb.append("<div class=\"muted\">No saves yet. Save in the game (Esc, then Single Player, Save; or F6 for a quick save, ")
              .append("or the play page's Quick Save). They're listed here to load or delete, from any browser you sign in from.</div>");
        } else {
            sb.append("<div class=\"saves\" id=\"saves\">");
            for (Players.Save s : saves) {
                sb.append("<div class=\"save\" data-save=\"").append(esc(s.slot)).append("\" data-game=\"").append(esc(s.game)).append("\">")
                  .append("<div class=\"save-text\"><div class=\"save-name\">").append(esc(saveName(s.slot))).append("</div>")
                  .append("<div class=\"save-level\">").append(esc(levelLabel(sm, s))).append("</div>")
                  .append(s.game.equals("id1") ? "" : "<div class=\"save-game\">" + esc(labels.getOrDefault(s.game, s.game)) + "</div>")
                  .append("<div class=\"save-when\" data-time=\"").append(s.time).append("\"></div></div>")
                  .append("<div class=\"save-actions\"><button class=\"btn save-load\"")
                  .append(labels.containsKey(s.game) && data == null ? "" : " disabled title=\"This game's data isn't on the gateway\"")
                  .append(">Load</button><button class=\"d-small-btn save-delete\">Delete</button></div></div>");
            }
            sb.append("</div><div class=\"muted saves-note\">").append(plural(saves.size(), "save"))
              .append(", newest first. <b>Load</b> starts a game from the save (it ends the game you have running). ")
              .append("Your saves are kept on the gateway").append(kept > 0 ? " until " + plural(kept, "day") + " after you last play" : "")
              .append(", for any browser you sign in from.</div>");
        }
        sb.append("<div class=\"error\" id=\"savesErr\"></div></div>");

        // Matches: join under the sign-in name or Name in Matches
        sb.append("<div class=\"card\"><div class=\"card-title\">Matches</div>");
        if (matches.isEmpty()) {
            sb.append("<div class=\"muted\">No matches running. Host one under Multiplayer.</div>");
        } else {
            sb.append("<div class=\"table-wrap\"><table><tr><th>Match</th><th>Mode</th><th>Map</th><th>Players</th>")
              .append("<th title=\"The match's server, percent of one core\">CPU</th><th>Memory</th><th></th></tr>");
            for (MatchSession m : matches) {
                MatchSession.Settings ms = m.getSettings();
                List<com.quake.headless.QuakeEngine.Player> players = m.getPlayers();
                boolean picked = m.getId().equals(selectedMatch);
                boolean host = viewer.equals(ms.owner);
                String limits = ms.mode == MatchSession.Mode.DEATHMATCH
                        ? (ms.fragLimit > 0 ? ms.fragLimit + " frags" : "") + (ms.fragLimit > 0 && ms.timeLimit > 0 ? ", " : "")
                          + (ms.timeLimit > 0 ? ms.timeLimit + " min" : "")
                        : SKILLS[Math.max(0, Math.min(3, ms.skill))];
                String title = sm.mapTitle(ms.game, m.getMap());
                sb.append("<tr data-match=\"").append(m.getId()).append("\"").append(picked ? " class=\"picked\"" : "").append("><td>")
                  .append(m.shortId())
                  .append(ms.hostName != null ? "<br><span class=\"muted\">by " + esc(ms.hostName) + "</span>" : "")
                  .append("</td><td>").append(ms.modeLabel()).append("<br><span class=\"muted\">").append(esc(ms.gameLabel))
                  .append(limits.isEmpty() ? "" : ", " + esc(limits)).append(ms.persistent ? ", Always On" : "")
                  .append("</span></td><td>").append(esc(m.getMap()))
                  .append(title.isEmpty() ? "" : "<br><span class=\"muted\">" + esc(title) + "</span>").append("</td><td>")
                  .append(players.size()).append(" / ").append(ms.maxPlayers);
                if (!players.isEmpty()) {
                    sb.append("<br><span class=\"muted\">");
                    for (int i = 0; i < players.size(); i++) {
                        sb.append(i > 0 ? ", " : "").append(esc(players.get(i).name));
                        if (ms.mode == MatchSession.Mode.DEATHMATCH) {
                            sb.append(" (").append(players.get(i).frags).append(')');
                        }
                    }
                    sb.append("</span>");
                }
                sb.append("</td><td>").append(String.format(Locale.ROOT, "%.0f%%", m.getCpuPercent())).append("</td><td>")
                  .append(megabytes(m.getMemoryBytes())).append("</td><td class=\"nowrap\">")
                  .append("<button class=\"join-btn\" data-match=\"").append(m.getId()).append("\"")
                  .append(players.size() >= ms.maxPlayers ? " disabled title=\"Full\"" : "").append(">Join</button>")
                  .append("<button class=\"link-btn\" data-match=\"").append(m.getId()).append("\" title=\"Copy a link to this match\">Link</button>");
                if (host || admin) {   // its host's browser, or the admin
                    sb.append("<button class=\"end-btn\" data-match=\"").append(m.getId()).append("\"")
                      .append(host ? "" : " data-other=\"1\"").append(">End</button>");
                }
                sb.append("</td></tr>");
            }
            sb.append("</table></div>");
        }
        sb.append("<div class=\"error\" id=\"joinErr\"></div></div>");

        // Games: players' single-player games, each a server of its own on the gateway
        sb.append("<div class=\"card\"><div class=\"card-title\">Games</div>");
        if (games.isEmpty()) {
            sb.append("<div class=\"muted\">No games running.</div>");
        } else {
            sb.append("<div class=\"table-wrap\"><table><tr><th>Game</th><th>Player</th><th>Map</th><th>Skill</th><th>Status</th>")
              .append("<th title=\"The game's server, percent of one core\">CPU</th><th>Memory</th>")
              .append("<th title=\"To / from the player's browser\">Traffic</th><th></th></tr>");
            for (MatchSession m : games) {
                MatchSession.Settings ms = m.getSettings();
                boolean own = viewer.equals(ms.owner), live = !m.isEnded() && !m.isStopping();   // one being ended shows as ended
                String title = live ? sm.mapTitle(ms.game, m.getMap()) : "";
                sb.append("<tr><td>").append(m.shortId()).append("</td><td>")
                  .append(ms.hostName != null ? esc(ms.hostName) : "<span class=\"muted\">Anonymous</span>").append("</td><td>")
                  .append(live ? esc(m.getMap()) : "")
                  .append(ms.game.equals("id1") ? "" : " <span class=\"muted\">(" + esc(ms.gameLabel) + ")</span>")
                  .append(title.isEmpty() ? "" : "<br><span class=\"muted\">" + esc(title) + "</span>").append("</td><td>")
                  .append(SKILLS[Math.max(0, Math.min(3, ms.skill))]).append("</td><td>")
                  .append(!live ? "Ended: " + esc(m.getEndReason()) : m.getPages() > 0 ? "Playing" : "Waiting").append("</td><td>")
                  .append(live ? String.format(Locale.ROOT, "%.0f%%", m.getCpuPercent()) : "").append("</td><td>")
                  .append(live ? megabytes(m.getMemoryBytes()) : "").append("</td><td class=\"nowrap\">")
                  .append(live ? String.format(Locale.ROOT, "%.1f / %.1f KB/s", m.getDownKBs(), m.getUpKBs()) : "")
                  .append("</td><td class=\"nowrap\">");
                if (live && (own || admin)) {   // its own browser, or the admin
                    sb.append("<a href=\"/system/quake/play?game=").append(m.getId()).append("\" class=\"open-game\">Open</a>")
                      .append("<button class=\"end-btn\" data-game=\"").append(m.getId()).append("\"")
                      .append(own ? "" : " data-other=\"1\"").append(ms.anonymous ? " data-anon=\"1\"" : "")
                      .append(">End</button>");
                }
                sb.append("</td></tr>");
            }
            sb.append("</table></div>");
        }
        Runtime rt = Runtime.getRuntime();
        double cpu = sm.getProcessCpuPercent();
        sb.append("<div class=\"muted\" style=\"margin-top:12px\">Gateway: ").append(rt.availableProcessors()).append(" Cores")
          .append(cpu < 0 ? "" : String.format(Locale.ROOT, " &middot; CPU %.0f%%", cpu))
          .append(String.format(Locale.ROOT, " &middot; Memory %.1f / %.1f GB", (rt.totalMemory() - rt.freeMemory()) / 1073741824.0,
                  rt.maxMemory() / 1073741824.0))
          .append(String.format(Locale.ROOT, " &middot; Game data served %.1f MB", QuakeServlet.DATA_SERVED.get() / 1048576.0))
          .append("</div><div class=\"error\" id=\"endErr\"></div></div>");
        sb.append(footer(sm));

        sb.append("<script>window.QUAKE_MAPS = ").append(mapsJson(sm, available)).append(";</script>")
          .append("<script src=\"/system/quake/static/start.js\"></script>")
          .append("<script src=\"/system/quake/static/admin.js\"></script>");
        return sb.append("</div></body></html>").toString();
    }

    /** A page's head in the start page's style (with more CSS of its own), and the body's start. */
    static String head(String title, String css) {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>" + esc(title) + "</title><style>" + STYLE + DIALOG_STYLE + css + "</style></head><body>";
    }

    /** The header: emblem, title, the module, its author, and the gateway's own logos under it. */
    static String header(SessionManager sm) {
        StringBuilder sb = new StringBuilder("<div class=\"header\"><div class=\"header-row\">")
          .append("<img class=\"header-logo\" src=\"/system/quake/static/quake-emblem.jpg\" alt=\"Quake\">")
          .append("<div class=\"header-text\"><div class=\"header-title\">Ignition Quake</div>")
          .append("<div class=\"header-desc\">Perspective Gateway Module</div>")
          .append("<div class=\"header-credit\">by <a href=\"https://github.com/DivCurl\" target=\"_blank\" rel=\"noopener\">DivCurl</a></div>")
          .append("</div></div>");
        List<String> logos = sm != null ? sm.brandingFiles() : List.of();
        if (!logos.isEmpty()) {
            sb.append("<div class=\"branding-row\">");
            for (String f : logos) {
                sb.append("<img class=\"branding-logo\" src=\"/system/quake/branding/").append(esc(urlPart(f)))
                  .append("\" alt=\"\" onerror=\"this.style.display='none'\">");
            }
            sb.append("</div>");
        }
        return sb.append("</div>").toString();
    }

    /** The footer, with the connection log's notice while it records (Admin Settings). */
    static String footer(SessionManager sm) {
        return "<div class=\"footer\"><div class=\"footer-note\">IGNITION QUAKE &nbsp;&middot;&nbsp; GNU GPL v3 &nbsp;&middot;&nbsp; "
                + "<a href=\"https://github.com/DivCurl/ignition-quake\" target=\"_blank\" rel=\"noopener\">github.com/DivCurl/ignition-quake</a>"
                + " &nbsp;&middot;&nbsp; <a href=\"/system/quake/licenses\" target=\"_blank\" rel=\"noopener\">Licenses</a></div>"
                + (sm != null && sm.getConnections().recording()
                        ? "<div class=\"footer-notice\">This gateway records connections (address, time, name) for its admin.</div>" : "")
                + "</div>";
    }

    /**
     * The play page: Quake's own client in the browser (client/web/play.js), playing on its game's
     * server on the gateway. One bar over the game, an overlay when it ends. music is the game's CD
     * tracks (MusicFiles.tracksJson); paks the paks it loads (SessionManager.paksJson); name the
     * signed-in player's, or null (the page's own, from the start page). loadout: the level a new
     * game started on with the full loadout (the page gives it each time that level begins), or
     * null.
     */
    static String play(MatchSession m, String music, String paks, String name) {
        MatchSession.Settings ms = m.getSettings();
        boolean single = ms.mode == MatchSession.Mode.SINGLE;
        String mode = single ? "single" : ms.mode == MatchSession.Mode.COOP ? "coop" : "deathmatch";
        String label = single ? ms.gameLabel : ms.modeLabel() + ", " + ms.gameLabel;
        String game = "{" + jsonString("id") + ":" + jsonString(m.getId())
                + "," + jsonString("mode") + ":" + jsonString(mode)
                + "," + jsonString("game") + ":" + jsonString(ms.game)
                + "," + jsonString("label") + ":" + jsonString(label)
                + "," + jsonString("address") + ":" + jsonString(m.getAddress())
                + "," + jsonString("music") + ":" + music
                + "," + jsonString("paks") + ":" + paks
                + "," + jsonString("loadout") + ":" + jsonString(single && ms.loadout ? ms.map : null)
                + "," + jsonString("name") + ":" + jsonString(name) + "}";
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>Ignition Quake</title><style>" + STYLE
                + "html, body { height: 100%; overflow: hidden; }\n"
                + "body { display: flex; flex-direction: column; }\n"
                // One row: game on the left, links in the middle, status on the right
                + ".bar { flex-shrink: 0; display: grid; grid-template-columns: 1fr auto 1fr; align-items: center; gap: 16px; padding: 6px 15px; background: #111; border-bottom: 1px solid #2a2a2a; color: #999; font-size: 12px; }\n"
                + ".bar-left { display: flex; align-items: center; gap: 10px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }\n"
                + ".bar-left .game { color: #ddd; overflow: hidden; text-overflow: ellipsis; }\n"
                + ".bar-left .map { overflow: hidden; text-overflow: ellipsis; }\n"
                + ".bar-mid { display: flex; gap: 14px; white-space: nowrap; }\n"
                + ".bar-right { text-align: right; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }\n"
                + ".bar-link { background: none; border: none; padding: 0; cursor: pointer; color: #e8a33d; font-family: inherit; font-size: 12px; letter-spacing: 1px; text-transform: uppercase; text-decoration: none; }\n"
                + ".bar-link:hover { color: #ffc266; text-decoration: underline; }\n"
                + ".stage { flex: 1; min-height: 0; position: relative; background: #000; overflow: hidden; }\n"
                // The engine sets the canvas's own size; it fills the stage, pixels kept crisp
                + "canvas { display: block; width: 100%; height: 100%; outline: none; image-rendering: pixelated; image-rendering: crisp-edges; }\n"
                + ".overlay { position: absolute; inset: 0; display: none; align-items: center; justify-content: center; flex-direction: column; gap: 14px; background: rgba(0,0,0,.8); color: #ddd; font-size: 14px; letter-spacing: 1px; text-align: center; padding: 0 20%; }\n"
                + ".overlay.visible { display: flex; }\n"
                + ".overlay b { color: #c87533; font-size: 22px; letter-spacing: 6px; text-transform: uppercase; }\n"
                + ".overlay button { background: #4a2a0e; color: #ffe0c0; border: 1px solid #c87533; font-family: inherit; font-size: 12px; letter-spacing: 2px; text-transform: uppercase; padding: 8px 18px; cursor: pointer; }\n"
                + "</style></head><body>"
                + "<div class=\"bar\">"
                + "<div class=\"bar-left\"><img src=\"/system/quake/static/quake-logo.svg\" alt=\"\" style=\"height: 22px; width: auto;\">"
                + "<span class=\"game\">" + esc(label) + "</span><span class=\"map\" id=\"map\"></span></div>"
                + "<div class=\"bar-mid\">"
                + "<a class=\"bar-link\" href=\"/system/quake/controls\" target=\"_blank\" rel=\"noopener\">[Controls Help]</a>"
                + "<button class=\"bar-link\" id=\"sound\">[Sound: On]</button>"
                + "<button class=\"bar-link\" id=\"fullscreen\">[Fullscreen]</button>"
                + (single ? "<button class=\"bar-link\" id=\"quicksave\">[Quick Save]</button>" : "")
                + "<button class=\"bar-link\" id=\"end\">" + (single ? "[End Game]" : "[Leave Match]") + "</button>"
                + "<button class=\"bar-link\" id=\"back\">[Back]</button></div>"
                + "<div class=\"bar-right\" id=\"status\">Starting...</div>"
                + "</div>"
                + "<div class=\"stage\" id=\"stage\"><canvas id=\"canvas\" tabindex=\"0\" oncontextmenu=\"event.preventDefault()\"></canvas>"
                + "<div class=\"overlay\" id=\"overlay\"><b id=\"ovTitle\"></b><span id=\"ovText\"></span>"
                + "<span><button id=\"ovReload\">Reload</button> &nbsp; <a href=\"/system/quake\">Back to the Start Page</a></span></div></div>"
                + "<script>window.QUAKE_GAME = " + game + "; window.Module = window.Module || {};</script>"
                + "<script src=\"/system/quake/client/qnet.js\"></script>"
                + "<script src=\"/system/quake/client/play.js\"></script>"
                + (GatewayHook.extension() != null ? GatewayHook.extension().playPageExtra() : "")   // the demo build's script
                + "</body></html>";
    }

    /**
     * The page a match link opens (/system/quake/join?match=ID): asks for the player's name (this
     * browser's last one filled in; a signed-in player plays under theirs), then becomes the game
     * (static/join.js). A null match, or one that has ended, shows why and a link to the start page.
     */
    static String join(MatchSession m, Players.Info me) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
          .append("<title>Ignition Quake - Join Match</title><style>").append(STYLE).append(DIALOG_STYLE)
          .append(".join { max-width: 520px; margin: 60px auto; text-align: center; }\n")
          .append(".join img { height: 110px; border-radius: 3px; margin-bottom: 18px; }\n")
          .append(".join .card-title { border: none; margin-bottom: 8px; }\n")
          .append("</style></head><body>")
          .append("<div class=\"dialog\" id=\"playDialog\"><div class=\"dialog-box small\">")
          .append("<div class=\"d-title\">Password Required</div>")
          .append("<div class=\"d-text\">Enter the play password to join the match.</div>")
          .append("<input type=\"password\" id=\"playPw\" autocomplete=\"off\" placeholder=\"Play password\">")
          .append("<div class=\"d-actions\" style=\"justify-content:center\"><button class=\"btn\" id=\"playOk\">Enter</button></div>")
          .append("<div class=\"d-msg\" id=\"playMsg\"></div>")
          .append("</div></div>")
          .append("<div class=\"join\"><img src=\"/system/quake/static/quake-emblem.jpg\" alt=\"Quake\">");
        if (m == null || m.isEnded()) {
            sb.append("<div class=\"card-title\">Match Ended</div>")
              .append("<p class=\"muted\">This match is no longer running.</p>")
              .append("<p style=\"margin-top:18px\"><a href=\"/system/quake\">Go to the start page</a> to host or join another.</p>");
        } else {
            MatchSession.Settings ms = m.getSettings();
            sb.append("<div class=\"card-title\">Joining ").append(ms.modeLabel()).append(" on ").append(esc(m.getMap())).append("</div>")
              .append("<p class=\"muted\">").append(esc(ms.gameLabel)).append(" &middot; ").append(m.getPlayers().size())
              .append(" / ").append(ms.maxPlayers).append(" players")
              .append(ms.hostName != null ? " &middot; hosted by " + esc(ms.hostName) : "").append("</p>")
              .append("<form id=\"joinForm\" style=\"margin-top:22px; text-align:left\">")
              .append(me != null ? "<p class=\"muted\" style=\"text-align:center\">Joining as <b>" + esc(me.name) + "</b></p>"
                      : "<div class=\"field\"><label>Your Name</label><input type=\"text\" id=\"joinName\" maxlength=\"15\" "
                      + "autocomplete=\"off\" spellcheck=\"false\" placeholder=\"Shown to the other players\"></div>")
              .append("<button class=\"btn\" type=\"submit\" id=\"joinBtn\">Join Match</button></form>")
              .append("<p id=\"joinStatus\" style=\"margin-top:14px\"></p>")
              .append("<div class=\"error\" id=\"joinErr\"></div>")
              .append("<p class=\"muted\" style=\"margin-top:22px\">")
              .append("<a href=\"/system/quake?match=").append(m.getId()).append("\">Choose the Renderer or Sign In on the Start Page</a></p>")
              .append("<script>window.QUAKE_JOIN = {match: ").append(jsonString(m.getId())).append("};</script>")
              .append("<script src=\"/system/quake/static/join.js\"></script>");
        }
        return sb.append("</div></body></html>").toString();
    }

    /** {file in the jar's licenses/, what, license and where it is used} */
    private static final String[][] LICENSES = {
        {"LICENSE", "Ignition Quake", "GNU General Public License v3 or later: this module's gateway code and the play page's "
            + "scripts, and the module as a whole. The game engines it runs are GPL v2 or later works (CREDITS)"},
        {"CREDITS.md", "Credits", "Every component, its authors and its license; the terms of the Quake emblem "
            + "(id Software's artwork, not covered by the GPL)"},
        {"quake.txt", "Quake (id Software's 1999 source release)", "GNU GPL v2 or later: WinQuake, the game's servers on the "
            + "gateway (with this project's patches)"},
        {"qwasm.txt", "Qwasm (Quake-WASM f56b5e7)", "GNU GPL v2 or later: WinQuake and GLQuake for the browser, the browser "
            + "client (with this project's patches)"},
        {"gl4es.txt", "GL4ES 8b1a3da", "MIT License: GLQuake's OpenGL on the browser's WebGL, in the browser client"},
        {"emscripten.txt", "Emscripten 7.0.1 and musl", "MIT or University of Illinois/NCSA; musl, MIT: the browser client's "
            + "runtime and C library"},
        {"sdl2.txt", "SDL 2.32.10", "zlib License: in the browser client"},
        {"wasi-libc.txt", "wasi-libc (wasi-sdk 34) and musl", "Apache License 2.0 with LLVM Exceptions, Apache 2.0 or MIT: "
            + "the gateway engine's C library"},
        {"chicory.txt", "Chicory 1.7.5", "Apache License 2.0: runs the engine in the gateway's Java"},
        {"asm.txt", "ASM 9.9.1", "BSD 3-Clause License: used by Chicory's compiler"},
    };

    /** The licenses page: this module's and those of what it includes, each text served from the jar. */
    static String licenses() {
        StringBuilder rows = new StringBuilder();
        for (String[] l : LICENSES) {
            rows.append("<tr><td class=\"what\"><a href=\"/system/quake/licenses/").append(esc(l[0])).append("\">")
                .append(esc(l[1])).append("</a></td><td>").append(esc(l[2])).append("</td></tr>");
        }
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>Ignition Quake - Licenses</title><style>"
                + "* { margin: 0; padding: 0; box-sizing: border-box; }\n"
                + "body { background: #0d0d0d; color: #c8c8c8; font-family: 'Courier New', monospace; padding: 24px; line-height: 1.45; }\n"
                + ".wrap { max-width: 1040px; margin: 0 auto; }\n"
                + "header { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; border-bottom: 2px solid #c87533; padding-bottom: 12px; margin-bottom: 18px; }\n"
                + "header img { height: 44px; width: auto; }\n"
                + "h1 { color: #c87533; font-size: 26px; letter-spacing: 6px; text-transform: uppercase; }\n"
                + "header a { margin-left: auto; }\n"
                + "a { color: #e8a33d; text-decoration: none; font-size: 13px; letter-spacing: 1px; }\n"
                + "a:hover { text-decoration: underline; }\n"
                + ".intro { color: #b4b4b4; font-size: 13px; margin-bottom: 18px; max-width: 90ch; }\n"
                + ".sec { background: #111; border: 1px solid #2a2a2a; padding: 16px 18px; }\n"
                + "table { width: 100%; border-collapse: collapse; }\n"
                + "td { padding: 7px 0; font-size: 13px; vertical-align: top; border-bottom: 1px solid #1c1c1c; }\n"
                + "tr:last-child td { border-bottom: none; }\n"
                + "td.what { width: 34%; padding-right: 14px; }\n"
                + "</style></head><body><div class=\"wrap\">"
                + "<header><img src=\"/system/quake/static/quake-logo.svg\" alt=\"\"><h1>Licenses</h1>"
                + "<a href=\"/system/quake\">&larr; Back to Quake</a></header>"
                + "<p class=\"intro\">This module is free software under the GNU General Public License v3 or later. "
                + "It includes the components below, each under its own license; the full texts are here. Its source code, "
                + "with the patches it applies to Quake and Qwasm, is at "
                + "<a href=\"https://github.com/DivCurl/ignition-quake\" target=\"_blank\" rel=\"noopener\">github.com/DivCurl/ignition-quake</a>; "
                + "the components' sources at the versions named. Quake's game data is not included: it is id Software's, "
                + "supplied by whoever installs the module.</p>"
                + "<div class=\"sec\"><table>" + rows + "</table></div>"
                + "</div></body></html>";
    }

    private static final String[] SKILLS = {"Easy", "Normal", "Hard", "Nightmare"};
    private static final String[][] SKILL_OPTIONS = {{"0", "Easy"}, {"1", "Normal"}, {"2", "Hard"}, {"3", "Nightmare"}};

    /** A deathmatch map's name, by the games' own naming (dm1, hipdm1, ctf1); the rest are levels. */
    private static final java.util.regex.Pattern DM_MAP = java.util.regex.Pattern.compile("([a-z]*dm|ctf)[0-9]*");

    /**
     * Levels in the order they are played: the start map first, the endings (end, hipend) last,
     * the rest by name, which is episode and level order (e1m1 ... e4m8, hip1m1 ..., r1m1 ...).
     */
    static List<String> campaign(java.util.Collection<String> maps) {
        List<String> l = new java.util.ArrayList<>();
        for (String m : maps) {
            if (!DM_MAP.matcher(m).matches()) {
                l.add(m);
            }
        }
        l.sort(java.util.Comparator.comparingInt((String m) -> m.equals("start") ? 0 : m.endsWith("end") ? 2 : 1)
                .thenComparing(java.util.Comparator.naturalOrder()));
        return l;
    }

    /**
     * The maps the start page offers, as JSON: for each game, "sp" (Single Player's Level: the
     * game's own levels in the order they are played; Quake's for a mod with none of its own),
     * "coop" (those, then the rest of the levels it can load) and "dm" (the deathmatch maps, the
     * game's own first, then the levels), each [name, level name].
     */
    private static String mapsJson(SessionManager sm, List<SessionManager.Game> games) {
        StringBuilder sb = new StringBuilder("{");
        for (SessionManager.Game g : games) {
            List<String> all = sm.maps(g.dir);
            java.util.Set<String> own = sm.ownMaps(g.dir);
            List<String> sp = campaign(own);
            if (sp.isEmpty()) {
                sp = campaign(all);
            }
            List<String> coop = new java.util.ArrayList<>(sp);
            for (String m : campaign(all)) {
                if (!coop.contains(m)) {
                    coop.add(m);
                }
            }
            List<String> dm = new java.util.ArrayList<>();
            for (int pass = 0; pass < 2; pass++) {
                for (String m : all) {
                    if (DM_MAP.matcher(m).matches() && own.contains(m) == (pass == 0)) {
                        dm.add(m);
                    }
                }
            }
            dm.addAll(coop);
            sb.append(sb.length() > 1 ? "," : "").append(jsonString(g.dir))
              .append(":{\"sp\":").append(mapList(sm, g.dir, sp)).append(",\"coop\":").append(mapList(sm, g.dir, coop))
              .append(",\"dm\":").append(mapList(sm, g.dir, dm)).append('}');
        }
        return sb.append('}').toString();
    }

    private static String mapList(SessionManager sm, String game, List<String> maps) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < maps.size(); i++) {
            sb.append(i > 0 ? "," : "").append('[').append(jsonString(maps.get(i))).append(',')
              .append(jsonString(sm.mapTitle(game, maps.get(i)))).append(']');
        }
        return sb.append(']').toString();
    }

    /** A save's level: "the Slipgate Complex (e1m1)"; the save's own title, or its map, without a level name. */
    private static String levelLabel(SessionManager sm, Players.Save s) {
        String title = s.map.isEmpty() ? "" : sm.mapTitle(s.game, s.map);
        if (!title.isEmpty()) {
            return title + " (" + s.map + ")";
        }
        return s.title.isEmpty() ? s.map : s.title + (s.map.isEmpty() ? "" : " (" + s.map + ")");
    }

    /** "Quick Save · the Slipgate Complex (e1m1)". */
    private static String saveLabel(SessionManager sm, Players.Save s) {
        return saveName(s.slot) + " · " + levelLabel(sm, s);
    }

    /** "35 MB", or "" for none yet. */
    private static String megabytes(long bytes) {
        return bytes <= 0 ? "" : (bytes >> 20) + " MB";
    }

    /** "1 save", "6 saves". */
    static String plural(int n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }

    /** A save's slot as the menus show it: s0 to s11 are the Save menu's lines, quick is F6's. */
    static String saveName(String slot) {
        if (slot.matches("s([0-9]|1[01])")) {
            return "Slot " + (Integer.parseInt(slot.substring(1)) + 1);
        }
        return slot.equals("quick") ? "Quick Save" : slot;
    }

    /** A file name as one URL path segment. */
    private static String urlPart(String name) {
        try {
            return java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            return name;
        }
    }

    /** "1d 2h 3m 4s", leaving out zero days and hours, as the page's script does. */
    private static String fmtUptime(long s) {
        long d = s / 86400, h = (s / 3600) % 24, m = (s / 60) % 60;
        return (d > 0 ? d + "d " : "") + (d > 0 || h > 0 ? h + "h " : "") + m + "m " + (s % 60) + "s";
    }

    private static String select(String name, String label, String[][] options, String selected) {
        return "<div class=\"field\">" + selectInner(name, label, options, selected) + "</div>";
    }

    /** A label and select, without the field wrapper. */
    private static String selectInner(String name, String label, String[][] options, String selected) {
        StringBuilder sb = new StringBuilder("<label>").append(esc(label)).append("</label><select name=\"")
                .append(name).append("\" id=\"").append(name).append("\">");
        for (String[] o : options) {
            sb.append("<option value=\"").append(o[0]).append('"').append(o[0].equals(selected) ? " selected" : "")
              .append('>').append(esc(o[1])).append("</option>");
        }
        return sb.append("</select>").toString();
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String jsonString(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '<': sb.append("\\u003c"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }
}
