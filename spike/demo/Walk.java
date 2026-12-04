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

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo walk's driver: one headless Chrome (on the machine's GPU) over the DevTools protocol (JDK
 * only), through a script of steps against a gateway, saving screenshots.
 *
 * java Walk.java <chrome.exe> <script> <out dir> [profile dir]     DevTools port: QUAKE_CDP_PORT (9250)
 *
 * The script: one step a line ("#" comments). The game data stays in the profile between runs.
 *   size W H            the window (before "page")
 *   page URL            open a page
 *   js EXPRESSION       run JavaScript on the page, print its value (promises awaited)
 *   join MATCH [NAME]   join a match on the gateway, as Join on the start page, and open its play page
 *   waitload            wait until the player is in a level, then 3 s more
 *   cmd TEXT            a console command in the game (client/page.c's qk_cmd)
 *   sleep MS
 *   shot FILE [view]    a screenshot of the canvas (or the viewport as it is: Perspective) to out dir
 */
public class Walk {
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static WebSocket ws;
    static final AtomicInteger ids = new AtomicInteger();
    static final Map<Integer, CompletableFuture<String>> pending = new ConcurrentHashMap<>();
    static Path out;

    public static void main(String[] a) throws Exception {
        String chrome = a[0];
        List<String> steps = Files.readAllLines(Path.of(a[1]));
        out = Path.of(a[2]).toAbsolutePath();
        Files.createDirectories(out);
        Path profile = a.length > 3 ? Path.of(a[3]).toAbsolutePath() : Files.createTempDirectory("quakewalk-");
        String size = "1920,1080";
        for (String s : steps) {
            if (s.startsWith("size ")) {
                size = s.substring(5).trim().replace(' ', ',');
            }
        }
        String port = System.getenv().getOrDefault("QUAKE_CDP_PORT", "9250");
        List<String> cmd = new ArrayList<>(List.of(chrome, "--headless=new", "--remote-debugging-port=" + port,
                "--user-data-dir=" + profile, "--window-size=" + size, "--force-device-scale-factor=1",
                "--mute-audio", "--autoplay-policy=no-user-gesture-required",
                "--use-angle=d3d11", "--enable-gpu", "--ignore-gpu-blocklist", "about:blank"));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(out.resolve("chrome.log").toFile()).start();
        try {
            String target = null;
            for (int i = 0; i < 50 && target == null; i++) {
                Thread.sleep(200);
                try {
                    String json = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json")).build(),
                            HttpResponse.BodyHandlers.ofString()).body();
                    Matcher m = Pattern.compile("\"type\": \"page\"[\\s\\S]*?\"webSocketDebuggerUrl\": \"([^\"]+)\"").matcher(json);
                    if (m.find()) {
                        target = m.group(1);
                    }
                } catch (IOException e) {
                    // not up yet
                }
            }
            if (target == null) {
                throw new IllegalStateException("Chrome's DevTools endpoint didn't come up");
            }
            ws = HTTP.newWebSocketBuilder().buildAsync(URI.create(target), new Listener()).get(10, TimeUnit.SECONDS);
            call("Runtime.enable", "{}");
            call("Page.enable", "{}");
            String[] wh = size.split(",");
            call("Emulation.setDeviceMetricsOverride", "{\"width\":" + wh[0] + ",\"height\":" + wh[1]
                    + ",\"deviceScaleFactor\":1,\"mobile\":false}");
            // The page stays "visible" to the game: a hidden headless page would pause it
            call("Emulation.setFocusEmulationEnabled", "{\"enabled\":true}");
            for (String raw : steps) {
                String s = raw.trim();
                if (s.isEmpty() || s.startsWith("#") || s.startsWith("size ")) {
                    continue;
                }
                System.out.println("> " + s);
                step(s);
            }
        } finally {
            try {
                call("Browser.close", "{}");
            } catch (Exception e) {
                // gone already
            }
            p.waitFor(5, TimeUnit.SECONDS);
            p.destroyForcibly();
        }
    }

    static void step(String s) throws Exception {
        String[] w = s.split("\\s+");
        String rest = s.indexOf(' ') > 0 ? s.substring(s.indexOf(' ') + 1) : "";
        switch (w[0]) {
            case "page":
                call("Page.navigate", "{\"url\":" + quote(rest) + "}");
                Thread.sleep(3000);
                break;
            case "js":
                System.out.println("  " + eval(rest, true));
                break;
            case "join": {   // join MATCH_ID [NAME]: as Join on the start page
                String r = eval("fetch('/system/quake/join',{method:'POST',body:new URLSearchParams({match:" + jsq(w[1])
                        + ",name:" + jsq(w.length > 2 ? w[2] : "Player") + "})}).then(r=>r.json())"
                        + ".then(j=>j.game?'/system/quake/play?game='+encodeURIComponent(j.game):'error '+JSON.stringify(j))", true);
                System.out.println("  " + r);
                if (!r.startsWith("/")) {
                    throw new IllegalStateException("join failed: " + r);
                }
                call("Page.navigate", "{\"url\":" + quote(eval("location.origin") + r) + "}");
                Thread.sleep(2000);
                break;
            }
            case "waitload": {
                long until = System.currentTimeMillis() + 300_000;
                while (true) {
                    String map = eval("(()=>{try{return Module.ccall('qk_map','string',[],[])}catch(e){return ''}})()");
                    if (!map.isEmpty() && !map.startsWith("{")) {
                        break;
                    }
                    if (System.currentTimeMillis() > until) {
                        throw new IllegalStateException("the level didn't load: " + eval("document.getElementById('status').textContent"));
                    }
                    Thread.sleep(1000);
                }
                Thread.sleep(3000);
                System.out.println("  in " + eval("Module.ccall('qk_map','string',[],[])") + ", status "
                        + eval("document.getElementById('status').textContent"));
                break;
            }
            case "cmd":
                eval("Module.ccall('qk_cmd', null, ['string'], [" + quote(rest + "\n") + "])");
                Thread.sleep(300);
                break;
            case "sleep":
                Thread.sleep(Long.parseLong(w[1]));
                break;
            case "shot":
                shot(out.resolve(w[1]), w.length > 2 ? w[2] : "");
                break;
            default:
                throw new IllegalArgumentException("unknown step: " + s);
        }
    }

    static void shot(Path file, String what) throws Exception {
        String clip = "";
        if (!what.equals("view")) {
            String r = eval("(()=>{const r=document.getElementById('canvas').getBoundingClientRect();return [r.left,r.top,r.width,r.height].join(',')})()");
            String[] c = r.split(",");
            clip = ",\"clip\":{\"x\":" + c[0] + ",\"y\":" + c[1] + ",\"width\":" + c[2] + ",\"height\":" + c[3] + ",\"scale\":1}";
        }
        String r = call("Page.captureScreenshot", "{\"format\":\"png\"" + clip + "}");
        Matcher m = Pattern.compile("\"data\":\"([^\"]+)\"").matcher(r);
        if (m.find()) {
            Files.write(file, Base64.getDecoder().decode(m.group(1)));
            System.out.println("  screenshot " + file.getFileName());
        } else {
            System.out.println("  screenshot failed: " + r);
        }
    }

    static String eval(String expr) throws Exception {
        return eval(expr, false);
    }

    static String eval(String expr, boolean await) throws Exception {
        String r = call("Runtime.evaluate", "{\"expression\":" + quote(expr) + ",\"returnByValue\":true"
                + (await ? ",\"awaitPromise\":true" : "") + "}");
        Matcher m = Pattern.compile("\"value\":(\"(?:[^\"\\\\]++|\\\\.)*+\"|[^,}]+)").matcher(r);
        if (!m.find()) {
            return r;
        }
        String v = m.group(1);
        return v.startsWith("\"") ? v.substring(1, v.length() - 1).replace("\\\"", "\"").replace("\\n", "\n") : v;
    }

    static String jsq(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    static String call(String method, String params) throws Exception {
        int id = ids.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        pending.put(id, f);
        ws.sendText("{\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}", true).get();
        return f.get(180, TimeUnit.SECONDS);
    }

    static final class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String msg = buf.toString();
                buf.setLength(0);
                Matcher m = Pattern.compile("^\\{\"id\":(\\d+),").matcher(msg);
                if (m.find()) {
                    CompletableFuture<String> f = pending.remove(Integer.parseInt(m.group(1)));
                    if (f != null) {
                        f.complete(msg);
                    }
                }
            }
            w.request(1);
            return null;
        }
    }
}
