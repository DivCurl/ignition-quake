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
import java.net.ServerSocket;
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
 * Same-scene screenshots of the browser client for the GL color comparison (spike/gl-colors): opens
 * the spike page (spike/gl-colors/serve.py) in headless Chrome on the GPU, then for each scene runs
 * console text in the game and saves a screenshot once the game has run it. With a fixed
 * host_framerate and "wait" between commands, a scene is the same frame in every run and renderer.
 *
 *   java spike/gl-colors/Shots.java <browser.exe> <url> <W,H> <scenes.txt> <out-dir> [prefix] [init.js]
 *
 * scenes.txt: "name|console text" per line; W(n) in the text is n "wait;"s (n game frames); a name
 * of "-" runs the text without a screenshot, "?" evaluates it as JavaScript and prints the value.
 * [init.js] runs before the page's own scripts. DevTools ports 9260-9269.
 */
public class Shots {

    static final HttpClient http = HttpClient.newHttpClient();
    static final AtomicInteger ids = new AtomicInteger();
    static final Map<Integer, CompletableFuture<String>> pending = new ConcurrentHashMap<>();
    static WebSocket ws;

    public static void main(String[] a) throws Exception {
        String browser = a[0], url = a[1], window = a[2];
        List<String> scenes = Files.readAllLines(Path.of(a[3]));
        Path out = Path.of(a[4]);
        String prefix = a.length > 5 ? a[5] : "";
        Files.createDirectories(out);

        int port = freePort();
        Path profile = Files.createTempDirectory("glshots");
        List<String> cmd = new ArrayList<>(List.of(browser, "--headless=new", "--enable-gpu", "--use-angle=default",
                "--remote-debugging-port=" + port, "--user-data-dir=" + profile, "--window-size=" + window,
                "--hide-scrollbars", "--force-device-scale-factor=1", "--no-first-run", "--no-default-browser-check",
                "about:blank"));
        Process chrome = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            ws = http.newWebSocketBuilder().buildAsync(URI.create(pageTarget(port)), new Listener()).get(10, TimeUnit.SECONDS);
            call("Runtime.enable", "{}");
            call("Page.enable", "{}");
            call("Emulation.setFocusEmulationEnabled", "{\"enabled\":true}");
            if (a.length > 6) {   // a script run before the page's own
                call("Page.addScriptToEvaluateOnNewDocument", "{\"source\":" + json(Files.readString(Path.of(a[6]))) + "}");
            }
            call("Page.navigate", "{\"url\":" + json(url) + "}");
            waitFor("window.QUAKE_STARTED > 0 && Module._qk_frames && Module._qk_frames() > 20", 60);
            eval("document.getElementById('log').style.display = 'none'; 1");   // the spike page's load log
            int n = 0;
            for (String line : scenes) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                int bar = line.indexOf('|');
                String name = line.substring(0, bar).trim();
                String text = expand(line.substring(bar + 1).trim());
                if (name.equals("?")) {   // "?|JavaScript": prints its value
                    String r = eval(text);
                    Matcher v = Pattern.compile("\"value\":(.*)\\}\\}").matcher(r);
                    System.out.println("eval: " + (v.find() ? v.group(1) : r));
                    continue;
                }
                String tag = "shot_ready_" + (++n);
                eval("window.QUAKE_EVENTS.length = 0; Module.ccall('qk_cmd', null, ['string'], [" + json(text + "\necho " + tag + "\n") + "]); 1");
                waitFor("window.QUAKE_EVENTS.some(e => String(e[1]).includes('" + tag + "'))", 120);
                if (name.equals("-")) {
                    continue;
                }
                sleep(400);   // a few more frames of the frozen scene
                String shot = call("Page.captureScreenshot", "{\"format\":\"png\"}");
                Matcher m = Pattern.compile("\"data\":\"([^\"]++)\"").matcher(shot);
                if (m.find()) {
                    Path png = out.resolve(prefix + name + ".png");
                    Files.write(png, Base64.getDecoder().decode(m.group(1)));
                    System.out.println("screenshot: " + png);
                }
            }
            try {
                call("Browser.close", "{}");
            } catch (Exception e) {
                // closing anyway
            }
        } finally {
            chrome.destroy();
            chrome.waitFor(10, TimeUnit.SECONDS);
            deleteTree(profile);
        }
    }

    static String expand(String text) {
        Matcher m = Pattern.compile("W\\((\\d+)\\)").matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, "wait;".repeat(Integer.parseInt(m.group(1))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String eval(String expr) throws Exception {
        return call("Runtime.evaluate", "{\"expression\":" + json(expr) + ",\"returnByValue\":true}");
    }

    static void waitFor(String cond, int seconds) throws Exception {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            if (eval("!!(" + cond + ")").contains("\"value\":true")) {
                return;
            }
            sleep(100);
        }
        throw new IllegalStateException("timed out waiting for " + cond);
    }

    static String call(String method, String params) throws Exception {
        int id = ids.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        pending.put(id, f);
        ws.sendText("{\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}", true).join();
        return f.get(60, TimeUnit.SECONDS);
    }

    static class Listener implements WebSocket.Listener {
        final StringBuilder buf = new StringBuilder();
        static final Pattern ID = Pattern.compile("^\\{\"id\":(\\d++)");

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String msg = buf.toString();
                buf.setLength(0);
                Matcher m = ID.matcher(msg);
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

    static String pageTarget(int port) throws Exception {
        for (int i = 0; i < 100; i++) {
            try {
                String list = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/list")).build(),
                        HttpResponse.BodyHandlers.ofString()).body();
                Matcher m = Pattern.compile("\"type\": \"page\"[^}]*?\"webSocketDebuggerUrl\": \"([^\"]++)\"").matcher(list);
                if (m.find()) {
                    return m.group(1);
                }
            } catch (IOException e) {
                // not up yet
            }
            sleep(100);
        }
        throw new IllegalStateException("the browser's DevTools did not come up on port " + port);
    }

    static int freePort() {
        for (int p = 9260; p < 9270; p++) {
            try (ServerSocket s = new ServerSocket(p)) {
                return p;
            } catch (IOException e) {
                // taken
            }
        }
        throw new IllegalStateException("no free DevTools port in 9260-9269");
    }

    static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void deleteTree(Path p) {
        try (var s = Files.walk(p)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (IOException e) {
            // a leftover temp folder
        }
    }
}
