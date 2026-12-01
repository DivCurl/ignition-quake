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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Smoke test of the Quake module on a running gateway, as players would use it: the start page,
 * health, controls and first-visit admin state, the browser client's files and game data over HTTP,
 * and a deathmatch hosted (server only) and listed. Then, in headless Chrome
 * (scripts/lib/BrowserCheck.java): a single-player game started from the start page with GLQuake
 * and with the software renderer, each loading its paks, connecting over the gateway's network and
 * reaching the start map; and the deathmatch joined from its match link. Used by
 * scripts/test-ignition-versions; needs a JDK (11 or later) and Google Chrome:
 *
 *   java scripts/lib/SmokeTest.java http://127.0.0.1:18190 [seconds] [BrowserCheck.java] [chrome]
 *
 * Prints one line per check and a last "RESULT" line with key=value pairs; exits 1 on a failure.
 */
public class SmokeTest {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .cookieHandler(new java.net.CookieManager()).build();
    private static int failures;

    public static void main(String[] a) throws Exception {
        if (a.length < 1) {
            System.err.println("usage: java SmokeTest.java <gateway url> [seconds] [BrowserCheck.java] [chrome]");
            System.exit(2);
        }
        String gateway = a[0].replaceAll("/+$", "");
        String base = gateway + "/system/quake";
        int seconds = a.length > 1 ? Integer.parseInt(a[1]) : 15;
        Path browserCheck = Path.of(a.length > 2 ? a[2] : "scripts/lib/BrowserCheck.java");
        String chrome = a.length > 3 ? a[3] : defaultChrome();

        // The start page, its build line and the games it offers
        String page = get(base);
        check("start page", page.contains("Ignition Quake") && page.contains("id=\"spStart\""), page.length() + " bytes");
        String ignition = find(page, "Ignition Build ([^<]+)<", "?").trim();
        String spGames = find(page, "id=\"spGame\">(.*?)</select>", "");
        String games = String.join(",", findAll(spGames, "<option value=\"([^\"]+)\""));
        check("games offered", games.startsWith("id1"), games);

        String health = get(base + "/health");
        check("health", health.contains("\"engine\":\"ready\"") && health.contains("\"gameData\":\"ok\""),
                find(health, "\"engine\":(\"[^\"]*\")", "?") + ", game data " + find(health, "\"gameData\":(\"[^\"]*\")", "?"));
        check("controls page", get(base + "/controls").contains("Mouselook"), "");
        String admin = get(base + "/admin/state");
        check("admin state", admin.contains("\"setupRequired\":"), admin);

        // The browser client and its game data
        String client = status(base + "/client/quake-gl.wasm") + " " + status(base + "/client/quake-soft.wasm") + " "
                + status(base + "/client/play.js") + " " + status(base + "/data/id1/pak0.pak");
        check("client and game data served", client.equals("200 200 200 200"), "GL, software, play.js, id1/pak0.pak: " + client);

        // A match: a deathmatch hosted (server only) and listed on the start page. Nobody but the
        // admin can end it: it stops after the idle timeout.
        String hosted = post(base + "/start", "mode=deathmatch&game=id1&map=dm1&maxPlayers=4&join=0&name=Smoke");
        String match = find(hosted, "\"match\":\"([0-9a-f-]+)\"", "");
        boolean listed = !match.isEmpty() && get(base).contains("data-match=\"" + match + "\"");
        check("deathmatch hosted and listed", listed, match.isEmpty() ? hosted : "dm1, " + match.substring(0, 8));

        // Games in the browser: Start Game with each renderer (no new tab without a real click, so
        // the start page becomes the game), and the match joined from its link
        String stats = "JSON.stringify(Object.assign({in:Module.qnet.bytesIn,out:Module.qnet.bytesOut},Module.quakeStats))";
        String gl = play(browserCheck, chrome, base, seconds, "document.getElementById('renderer').value='gl'", "spStart", stats);
        String soft = play(browserCheck, chrome, base, seconds, "document.getElementById('renderer').value='soft'", "spStart", stats);
        check("single player, GLQuake", inMap(gl, "maps/start.bsp") && gl.contains("\"renderer\":\"gl\""), describe(gl));
        check("single player, software", inMap(soft, "maps/start.bsp") && soft.contains("\"renderer\":\"soft\""), describe(soft));
        String joined = match.isEmpty() ? null
                : browser(browserCheck, chrome, base + "/join?match=" + match, seconds,
                        "2|document.getElementById('joinName').value='Smoke Two';document.getElementById('joinBtn').click()", stats);
        check("deathmatch joined by its link", inMap(joined, "maps/dm1.bsp"), describe(joined));

        System.out.println("RESULT ignition=" + ignition.replace(' ', '_') + " games=" + games + " gl=" + seconds(gl)
                + " soft=" + seconds(soft) + " join=" + seconds(joined)
                + String.format(Locale.ROOT, " mb=%.0f", Double.parseDouble(find(gl, "\"dataMB\":([0-9.]+)", "0"))));
        System.exit(failures == 0 ? 0 : 1);
    }

    /** The start page in a fresh browser: set up, click a button, let it play, read the stats. */
    private static String play(Path browserCheck, String chrome, String base, int seconds, String setup, String button, String eval)
            throws Exception {
        return browser(browserCheck, chrome, base, seconds,
                "1|" + setup + ";document.getElementById('player').value='Smoke';document.getElementById('" + button + "').click()", eval);
    }

    /** Runs BrowserCheck on a page; the value of eval at the end, or the output's last lines. */
    private static String browser(Path browserCheck, String chrome, String url, int seconds, String run, String eval) throws Exception {
        Path shot = Files.createTempFile("quake-smoke-", ".png");
        ProcessBuilder pb = new ProcessBuilder(javaBin(), browserCheck.toString(), chrome, url, Integer.toString(seconds),
                shot.toString(), "--quiet", "--run", run, "--eval", eval);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String result = null;
        List<String> tail = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("eval: ")) {
                    result = line.substring(6).replace("\\\"", "\"");
                }
                tail.add(line);
                if (tail.size() > 8) {
                    tail.remove(0);
                }
            }
        }
        p.waitFor();
        Files.deleteIfExists(shot);
        return result != null && result.contains("levelSeconds") ? result : "no stats: " + String.join(" | ", tail);
    }

    /** Seconds from the page opening to being in the map, one decimal. */
    private static String seconds(String stats) {
        return String.format(Locale.ROOT, "%.1f", Double.parseDouble(find(stats, "\"levelSeconds\":([0-9.]+)", "0")));
    }

    private static boolean inMap(String stats, String map) {
        return stats != null && stats.contains("\"map\":\"" + map + "\"")
                && Double.parseDouble(find(stats, "\"levelSeconds\":([0-9.]+)", "0")) > 0
                && Long.parseLong(find(stats, "\"in\":([0-9]+)", "0")) > 0;
    }

    private static String describe(String stats) {
        if (stats == null) {
            return "no match to join";
        }
        if (!stats.contains("levelSeconds")) {
            return stats;
        }
        return String.format(Locale.ROOT, "%s after %.1f s, %s renderer, %.0f MB of paks, %s / %s bytes from / to the server",
                find(stats, "\"map\":\"([^\"]*)\"", "?"), Double.parseDouble(find(stats, "\"levelSeconds\":([0-9.]+)", "0")),
                find(stats, "\"renderer\":\"([^\"]*)\"", "?"), Double.parseDouble(find(stats, "\"dataMB\":([0-9.]+)", "0")),
                find(stats, "\"in\":([0-9]+)", "0"), find(stats, "\"out\":([0-9]+)", "0"));
    }

    private static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "  ok    " : "  FAIL  ") + what + (detail.isEmpty() ? "" : ": " + detail));
        if (!ok) {
            failures++;
        }
    }

    private static String get(String url) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? r.body() : "HTTP " + r.statusCode();
        } catch (Exception e) {
            return e.toString();
        }
    }

    /** The status of a HEAD request, or 0. */
    private static int status(String url) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(url)).method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String post(String url, String form) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
            return r.body();
        } catch (Exception e) {
            return e.toString();
        }
    }

    private static String find(String s, String regex, String dflt) {
        if (s == null) {
            return dflt;
        }
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(s);
        return m.find() ? m.group(1) : dflt;
    }

    private static List<String> findAll(String s, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(s);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static String javaBin() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String defaultChrome() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "C:/Program Files/Google/Chrome/Application/chrome.exe";
        }
        if (os.contains("mac")) {
            return "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
        }
        return "google-chrome";
    }
}
