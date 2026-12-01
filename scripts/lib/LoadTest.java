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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load test: N players at once, each Quake's client in its own headless Chrome
 * (scripts/lib/BrowserCheck.java) walking, turning and firing, in single-player games of their own
 * or all in one deathmatch. Measures what the gateway spends on them from /system/quake/health:
 * each game server's CPU, the gateway's, and the network traffic per player. Needs a JDK (11 or
 * later), Google Chrome, and a core or so per player on the machine running the browsers:
 *
 *   java scripts/lib/LoadTest.java http://127.0.0.1:18190 [--players N] [--mode single|deathmatch]
 *        [--renderer gl|soft] [--warmup S] [--seconds S] [--browser-check PATH] [--chrome PATH]
 *
 * Prints a summary and one markdown table row. A gateway with a play password needs it off.
 */
public class LoadTest {

    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public static void main(String[] a) throws Exception {
        if (a.length < 1) {
            System.err.println("usage: java LoadTest.java <gateway url> [--players N] [--mode single|deathmatch] "
                    + "[--renderer gl|soft] [--warmup S] [--seconds S] [--browser-check PATH] [--chrome PATH]");
            System.exit(2);
        }
        String base = a[0].replaceAll("/+$", "") + "/system/quake";
        int players = 2, warmup = 15, seconds = 45;
        String mode = "single", renderer = "gl", browserCheck = "scripts/lib/BrowserCheck.java", chrome = defaultChrome();
        for (int i = 1; i < a.length; i++) {
            switch (a[i]) {
                case "--players": players = Integer.parseInt(a[++i]); break;
                case "--mode": mode = a[++i]; break;
                case "--renderer": renderer = a[++i]; break;
                case "--warmup": warmup = Integer.parseInt(a[++i]); break;
                case "--seconds": seconds = Integer.parseInt(a[++i]); break;
                case "--browser-check": browserCheck = a[++i]; break;
                case "--chrome": chrome = a[++i]; break;
                default: throw new IllegalArgumentException("unknown option " + a[i]);
            }
        }
        if (players < 1 || players > 20) {
            throw new IllegalArgumentException("--players is 1 to 20 (BrowserCheck has 20 DevTools ports)");
        }
        boolean dm = mode.equals("deathmatch");
        String match = null;
        if (dm) {   // one server, every player joins it by its link
            String r = post(base + "/start", "mode=deathmatch&game=id1&map=dm1&maxPlayers=16&fragLimit=0&timeLimit=0&join=0&name=Load");
            match = find(r, "\"match\":\"([0-9a-f-]+)\"", null);
            if (match == null) {
                throw new IllegalStateException("could not host the deathmatch: " + r);
            }
        }

        // The players: each its own browser, holding keys in a loop (walk, strafe, turn, fire)
        int total = warmup + seconds + 5;
        StringBuilder keys = new StringBuilder();
        String[] moves = {"w:1500", "Control:300", "ArrowLeft:400", "d:800", "Control:300", "s:700", "ArrowRight:400", "a:800"};
        for (int t = 4, k = 0; t < total - 2; t++, k++) {
            keys.append(keys.length() > 0 ? "," : "").append(t).append(':').append(moves[k % moves.length]);
        }
        List<Process> browsers = new ArrayList<>();
        for (int i = 0; i < players; i++) {
            String setup = "localStorage.setItem('quakePlayer','Load " + (i + 1) + "');localStorage.setItem('quake.renderer','" + renderer + "');";
            String url = dm ? base + "/join?match=" + match : base;
            String run = dm
                    ? "1|" + setup + "location.reload();;3|document.getElementById('joinBtn').click()"
                    : "1|document.getElementById('renderer').value='" + renderer + "';document.getElementById('player').value='Load "
                        + (i + 1) + "';document.getElementById('spStart').click()";
            Path shot = Files.createTempFile("quake-load-", ".png");
            browsers.add(new ProcessBuilder(javaBin(), browserCheck, chrome, url, Integer.toString(total), shot.toString(),
                    "--quiet", "--run", run, "--keys", keys.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start());
            Thread.sleep(1500);   // DevTools ports and browser starts, one at a time
        }

        System.out.printf(Locale.ROOT, "%d player(s), %s, %s renderer: warming up %d s, measuring %d s%n", players, mode, renderer, warmup, seconds);
        Thread.sleep(warmup * 1000L);
        String h0 = get(base + "/health");
        long t0 = System.nanoTime();
        List<Double> serverCpu = new ArrayList<>(), gatewayCpu = new ArrayList<>();
        int inGame = 0;
        long end = t0 + seconds * 1_000_000_000L;
        while (System.nanoTime() < end) {
            String h = get(base + "/health");
            double sum = 0;
            int playing = 0;
            Matcher m = Pattern.compile("\"players\":(\\d+),[^}]*?\"pages\":(\\d+)[^}]*?\"cpuPercent\":([0-9.]+)").matcher(h);
            while (m.find()) {
                if (Integer.parseInt(m.group(2)) > 0) {   // servers with a page on them: this test's
                    sum += Double.parseDouble(m.group(3));
                    playing += Integer.parseInt(m.group(1));
                }
            }
            serverCpu.add(sum);
            gatewayCpu.add(Double.parseDouble(find(h, "\"gateway\":\\{[^}]*\"cpuPercent\":(-?[0-9.]+)", "0")));
            inGame = Math.max(inGame, playing);
            Thread.sleep(2000);
        }
        String h1 = get(base + "/health");
        double secs = (System.nanoTime() - t0) / 1e9;
        double down = (num(h1, "bytesToPages") - num(h0, "bytesToPages")) / secs / 1024 / Math.max(1, players);
        double up = (num(h1, "bytesFromPages") - num(h0, "bytesFromPages")) / secs / 1024 / Math.max(1, players);
        int cores = (int) num(h1, "cores");
        for (Process p : browsers) {
            p.waitFor();
        }

        double servers = avg(serverCpu), gateway = avg(gatewayCpu);
        System.out.printf(Locale.ROOT, "players in game (most seen): %d of %d%n", inGame, players);
        System.out.printf(Locale.ROOT, "game servers: %.1f%% of one core in all, %.2f%% per player%n", servers, servers / Math.max(1, players));
        System.out.printf(Locale.ROOT, "gateway process: %.1f%% of all %d cores (%.0f%% of one core)%n", gateway, cores, gateway * cores);
        System.out.printf(Locale.ROOT, "network per player: %.1f KB/s to the browser, %.1f KB/s from it%n", down, up);
        System.out.printf(Locale.ROOT, "| %d | %s | %.2f%% | %.1f%% | %.1f / %.1f KB/s |%n", players, dm ? "Deathmatch" : "Single Player",
                servers / Math.max(1, players), gateway * cores, down, up);
        System.exit(inGame == players ? 0 : 1);
    }

    static double avg(List<Double> l) {
        return l.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    static double num(String json, String key) {
        return Double.parseDouble(find(json, "\"" + key + "\":(-?[0-9.]+)", "0"));
    }

    static String get(String url) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return e.toString();
        }
    }

    static String post(String url, String form) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            return e.toString();
        }
    }

    static String find(String s, String regex, String dflt) {
        Matcher m = Pattern.compile(regex).matcher(s == null ? "" : s);
        return m.find() ? m.group(1) : dflt;
    }

    static String javaBin() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    static String defaultChrome() {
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
