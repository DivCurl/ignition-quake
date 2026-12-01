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

/**
 * GET /system/quake/controls: the controls reference. The keys are Quake's default.cfg (from
 * pak0.pak) with the play page's binds on top (QuakeSpasm's WASD set, DEFAULT_BINDS in
 * client/web/play.js). Keep this page in step with those.
 */
final class ControlsPage {

    private ControlsPage() {
    }

    /** {title, note or null, then key/action pairs}. Keys: " / " and " + " separate key caps. */
    private static final String[][][] SECTIONS = {
        {{"Movement", null},
            {"W / Up", "Move forward"},
            {"S / Down", "Move back"},
            {"A / ,", "Strafe left"},
            {"D / .", "Strafe right"},
            {"Left / Right", "Turn"},
            {"Alt (hold) + Left / Right", "Strafe instead of turning"},
            {"Shift (hold)", "Run"},
            {"Space / Enter / Right mouse", "Jump; swim up in water"},
            {"E / C", "Swim up / down"}},
        {{"Looking", "Mouselook is always on (type -mlook in the console for Quake's original mouse)."},
            {"Mouse", "Look around"},
            {"PgDn", "Look up"},
            {"Z / Del", "Look down"},
            {"End", "Center the view"},
            {"\\ (hold)", "Mouselook while held (after -mlook)"},
            {"Ins (hold)", "Keyboard look: Up and Down look instead of moving"}},
        {{"Weapons", null},
            {"Left mouse / Ctrl", "Fire"},
            {"1 - 8", "Choose a weapon: axe, shotgun, super shotgun, nailgun, super nailgun, grenade launcher, rocket launcher, thunderbolt"},
            {"Mouse wheel", "Next / previous weapon"},
            {"/", "Next weapon"}},
        {{"Game and menus", null},
            {"Esc", "Menu"},
            {"` / ~", "Console"},
            {"Tab (hold)", "Scores"},
            {"F2 / F3", "Save / load menu"},
            {"F6 / F9", "Quick save / quick load"},
            {"F4", "Options"},
            {"F1", "Help"},
            {"F10", "Quit"},
            {"F11", "Zoom in / out"},
            {"+ / -", "Bigger / smaller view"},
            {"Pause", "Pause"}},
    };

    static String html() {
        StringBuilder sections = new StringBuilder();
        for (String[][] sec : SECTIONS) {
            sections.append("<section class=\"sec\"><h2>").append(Pages.esc(sec[0][0])).append("</h2>");
            if (sec[0][1] != null) {
                sections.append("<p class=\"note\">").append(Pages.esc(sec[0][1])).append("</p>");
            }
            sections.append("<table>");
            for (int i = 1; i < sec.length; i++) {
                sections.append("<tr><td class=\"keys\">").append(keyCaps(sec[i][0])).append("</td><td>")
                        .append(Pages.esc(sec[i][1])).append("</td></tr>");
            }
            sections.append("</table></section>");
        }
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>Ignition Quake - Controls</title><style>"
                + "* { margin: 0; padding: 0; box-sizing: border-box; }\n"
                + "body { background: #0d0d0d; color: #c8c8c8; font-family: 'Courier New', monospace; padding: 24px; line-height: 1.45; }\n"
                + ".wrap { max-width: 1040px; margin: 0 auto; }\n"
                + "header { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; border-bottom: 2px solid #c87533; padding-bottom: 12px; margin-bottom: 18px; }\n"
                + "header img { height: 44px; width: auto; }\n"
                + "h1 { color: #c87533; font-size: 26px; letter-spacing: 6px; text-transform: uppercase; }\n"
                + "header a { color: #e8a33d; text-decoration: none; font-size: 13px; letter-spacing: 1px; margin-left: auto; }\n"
                + "header a:hover { text-decoration: underline; }\n"
                + ".intro { color: #b4b4b4; font-size: 13px; margin-bottom: 22px; max-width: 80ch; }\n"
                + ".grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 16px; }\n"
                + ".sec { background: #111; border: 1px solid #2a2a2a; padding: 16px 18px; }\n"
                + "h2 { color: #c87533; font-size: 13px; letter-spacing: 3px; text-transform: uppercase; padding-bottom: 8px; margin-bottom: 10px; border-bottom: 1px solid #2a2a2a; }\n"
                + ".note { color: #9a9a9a; font-size: 12px; margin: -2px 0 10px 0; }\n"
                + "table { width: 100%; border-collapse: collapse; }\n"
                + "td { padding: 5px 0; font-size: 13px; vertical-align: top; border-bottom: 1px solid #1c1c1c; }\n"
                + "tr:last-child td { border-bottom: none; }\n"
                + "td.keys { width: 44%; padding-right: 12px; color: #eee; }\n"
                + "kbd { display: inline-block; background: #1d1d1d; border: 1px solid #444; border-bottom-width: 2px; padding: 0 6px; font: 12px 'Courier New', monospace; color: #eee; margin: 1px 0; }\n"
                + ".qual { color: #9a9a9a; }\n"
                + ".tips { margin-top: 16px; background: #1a0a00; border: 1px solid #663300; color: #e0b080; padding: 12px 18px; font-size: 13px; }\n"
                + ".tips h2 { color: #ff8844; border-bottom-color: #663300; }\n"
                + ".tips li { margin: 4px 0 4px 18px; }\n"
                + "</style></head><body><div class=\"wrap\">"
                + "<header><img src=\"/system/quake/static/quake-logo.svg\" alt=\"\"><h1>Controls</h1>"
                + "<a href=\"/system/quake\">&larr; Back to Quake</a></header>"
                + "<p class=\"intro\">Keyboard and mouse controls. These are Quake's own defaults with modern "
                + "WASD movement and mouse buttons on top. Binds you change in the game's options menu or "
                + "console apply to that game.</p>"
                + "<div class=\"grid\">" + sections + "</div>"
                + "<div class=\"tips\"><h2>Tips</h2><ul>"
                + "<li>Click the game to capture the mouse. <kbd>Esc</kbd> then releases the mouse instead of "
                + "opening the menu; click the game again to carry on.</li>"
                + "<li>Most browsers close the tab on <kbd>Ctrl</kbd>+<kbd>W</kbd> and won't let a page stop it, "
                + "so firing with <kbd>Ctrl</kbd> while moving with <kbd>W</kbd> can close the game. Fire with the "
                + "mouse instead. In Chrome or Edge, <b>Fullscreen</b> at the top of the game keeps these keys, "
                + "and <kbd>Esc</kbd>, in the game when the gateway is on HTTPS or localhost (hold <kbd>Esc</kbd> "
                + "to leave full screen).</li>"
                + "<li>Browsers may keep <kbd>F5</kbd>, <kbd>F11</kbd> and <kbd>F12</kbd> for themselves.</li>"
                + "<li>Your settings and binds are kept in this browser. Your saves are kept on the gateway: "
                + "signed in, for any browser you sign in from; anonymous, only until your game ends.</li>"
                + "</ul></div></div></body></html>";
    }

    /** Wraps each key name in &lt;kbd&gt;; " / " and " + " stay as text, "(hold)" as a gray qualifier. */
    private static String keyCaps(String keys) {
        if (keys.startsWith("Mouse") && !keys.contains(" / ")) {
            return Pages.esc(keys);
        }
        StringBuilder out = new StringBuilder();
        for (String part : keys.split("((?<= / )|(?= / )|(?<= \\+ )|(?= \\+ ))")) {
            if (part.equals(" / ") || part.equals(" + ")) {
                out.append(Pages.esc(part));
            } else if (part.endsWith(" (hold)")) {
                out.append("<kbd>").append(Pages.esc(part.substring(0, part.length() - 7))).append("</kbd> ")
                   .append("<span class=\"qual\">(hold)</span>");
            } else if (part.endsWith(" mouse") || part.equals("Mouse wheel")) {
                out.append(Pages.esc(part));
            } else {
                out.append("<kbd>").append(Pages.esc(part)).append("</kbd>");
            }
        }
        return out.toString();
    }
}
