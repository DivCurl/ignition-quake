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
 * Drives headless Chrome (or Edge) over the DevTools protocol, JDK only: opens a page, lets it run
 * in real time, optionally holds keys (to walk and fire in the game), then prints the page's
 * console and a JavaScript expression's value and saves a screenshot.
 *
 *   java scripts/lib/BrowserCheck.java <browser.exe> <url> <seconds> <screenshot.png>
 *        [--eval EXPRESSION] [--keys "AT:KEY:HOLD,..."] [--run "AT|EXPRESSION;;..."] [--init SCRIPT] [--gpu] [--window W,H] [--quiet]
 *
 * --keys holds keys at times counted from the page opening: "20:w:2000" holds W for 2 s at 20 s
 * ("Space", "Control", "ArrowUp"... by their DOM key names). --run evaluates JavaScript in the page at
 * set times ("24|Module.ccall(...)"); --init runs a script at the start of every page the
 * run opens, before the page's own. --gpu draws with the machine's GPU
 * instead of SwiftShader. The DevTools port is a free one in 9250-9269 (other projects' tools use
 * other ranges), and each run has its own throwaway profile.
 */
public class BrowserCheck {

    static final HttpClient http = HttpClient.newHttpClient();
    static final AtomicInteger ids = new AtomicInteger();
    static final Map<Integer, CompletableFuture<String>> pending = new ConcurrentHashMap<>();
    static final List<String> console = new ArrayList<>();
    static WebSocket ws;

    public static void main(String[] a) throws Exception {
        if (a.length < 4) {
            System.err.println("usage: java BrowserCheck.java <browser.exe> <url> <seconds> <screenshot.png> "
                    + "[--eval EXPR] [--keys AT:KEY:HOLD,...] [--run AT|EXPR;;...] [--init SCRIPT] [--gpu] [--window W,H] [--quiet]");
            System.exit(2);
        }
        String browser = a[0], url = a[1];
        int seconds = Integer.parseInt(a[2]);
        Path png = Path.of(a[3]);
        String eval = null, keys = null, runs = null, init = null, window = "1024,768";
        boolean gpu = false, quiet = false;
        for (int i = 4; i < a.length; i++) {
            switch (a[i]) {
                case "--eval": eval = a[++i]; break;
                case "--keys": keys = a[++i]; break;
                case "--run": runs = a[++i]; break;
                case "--init": init = a[++i]; break;
                case "--window": window = a[++i]; break;
                case "--gpu": gpu = true; break;
                case "--quiet": quiet = true; break;
                default: throw new IllegalArgumentException("unknown option " + a[i]);
            }
        }

        int port = freePort();
        Path profile = Files.createTempDirectory("browsercheck");
        List<String> cmd = new ArrayList<>(List.of(browser, "--headless=new", "--remote-debugging-port=" + port,
                "--user-data-dir=" + profile, "--window-size=" + window, "--autoplay-policy=no-user-gesture-required",
                "--no-first-run", "--no-default-browser-check", "about:blank"));
        if (gpu) {
            cmd.add(1, "--use-angle=default");
            cmd.add(1, "--enable-gpu");
        }
        Process chrome = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            String wsUrl = pageTarget(port);
            ws = http.newWebSocketBuilder().buildAsync(URI.create(wsUrl), new Listener()).get(10, TimeUnit.SECONDS);
            call("Runtime.enable", "{}");
            call("Page.enable", "{}");
            call("Emulation.setFocusEmulationEnabled", "{\"enabled\":true}");   // a headless page has no focus otherwise
            if (init != null) {
                call("Page.addScriptToEvaluateOnNewDocument", "{\"source\":" + json(init) + "}");
            }
            long t0 = System.currentTimeMillis();
            call("Page.navigate", "{\"url\":" + json(url) + "}");

            List<long[]> holds = new ArrayList<>();   // {at ms, hold ms, key index}
            List<String> keyNames = new ArrayList<>();
            if (keys != null) {
                for (String k : keys.split(",")) {
                    String[] p = k.split(":");
                    keyNames.add(p[1]);
                    holds.add(new long[] {(long) (Double.parseDouble(p[0]) * 1000), Long.parseLong(p[2]), keyNames.size() - 1});
                }
            }
            List<String[]> timed = new ArrayList<>();   // {at ms, expression}
            if (runs != null) {
                for (String r : runs.split(";;")) {
                    int bar = r.indexOf('|');
                    timed.add(new String[] {String.valueOf((long) (Double.parseDouble(r.substring(0, bar)) * 1000)), r.substring(bar + 1)});
                }
            }
            long end = t0 + seconds * 1000L;
            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis() - t0;
                for (long[] h : holds) {
                    if (h[0] >= 0 && now >= h[0]) {
                        String k = keyNames.get((int) h[2]);
                        key("keyDown", k);
                        long hold = h[1];
                        CompletableFuture.runAsync(() -> {
                            sleep(hold);
                            try {
                                key("keyUp", k);
                            } catch (Exception e) {
                                // the page may have gone
                            }
                        });
                        h[0] = -1;
                    }
                }
                for (String[] r : timed) {
                    if (r[0] != null && now >= Long.parseLong(r[0])) {
                        r[0] = null;
                        call("Runtime.evaluate", "{\"expression\":" + json(r[1]) + "}");
                    }
                }
                sleep(100);
            }
            if (!quiet) {
                synchronized (console) {
                    for (String c : console) {
                        System.out.println("console: " + c);
                    }
                }
            }
            if (eval != null) {
                String r = call("Runtime.evaluate", "{\"expression\":" + json(eval) + ",\"returnByValue\":true}");
                Matcher m = Pattern.compile("\"value\":(.*?)\\}\\s*,?\\s*\"?").matcher(r);
                System.out.println("eval: " + (m.find() ? m.group(1) : r));
            }
            String shot = call("Page.captureScreenshot", "{\"format\":\"png\"}");
            Matcher m = Pattern.compile("\"data\":\"([^\"]++)\"").matcher(shot);
            if (m.find()) {
                Files.write(png, Base64.getDecoder().decode(m.group(1)));
                System.out.println("screenshot: " + png);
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

    static void key(String type, String key) throws Exception {
        String code = key.length() == 1 ? "Key" + key.toUpperCase()
                : Map.of("Control", "ControlLeft", "Shift", "ShiftLeft").getOrDefault(key, key);
        int vk = key.length() == 1 ? Character.toUpperCase(key.charAt(0))
                : Map.of("Space", 32, "Control", 17, "Shift", 16, "Enter", 13, "Escape", 27,
                        "ArrowUp", 38, "ArrowDown", 40, "ArrowLeft", 37, "ArrowRight", 39).getOrDefault(key, 0);
        String domKey = key.equals("Space") ? " " : key;
        call("Input.dispatchKeyEvent", "{\"type\":\"" + type + "\",\"key\":" + json(domKey) + ",\"code\":" + json(code)
                + ",\"windowsVirtualKeyCode\":" + vk + "}");
    }

    static String call(String method, String params) throws Exception {
        int id = ids.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        pending.put(id, f);
        ws.sendText("{\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}", true).join();
        return f.get(30, TimeUnit.SECONDS);
    }

    static class Listener implements WebSocket.Listener {
        final StringBuilder buf = new StringBuilder();
        static final Pattern ID = Pattern.compile("^\\{\"id\":(\\d++)");
        static final Pattern ARG = Pattern.compile("\"value\":\"((?:[^\"\\\\]++|\\\\.)*+)\"");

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
                } else if (msg.contains("\"Runtime.consoleAPICalled\"")) {
                    Matcher a = ARG.matcher(msg);
                    if (a.find()) {
                        synchronized (console) {
                            console.add(a.group(1).replace("\\n", " ").replace("\\\"", "\""));
                        }
                    }
                } else if (msg.contains("\"Runtime.exceptionThrown\"")) {
                    Matcher d = Pattern.compile("\"description\":\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(msg);
                    synchronized (console) {
                        console.add("EXCEPTION " + (d.find() ? d.group(1).replace("\\n", " | ")
                                : msg.substring(0, Math.min(400, msg.length()))));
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
        for (int p = 9250; p < 9270; p++) {
            try (ServerSocket s = new ServerSocket(p)) {
                return p;
            } catch (IOException e) {
                // taken
            }
        }
        throw new IllegalStateException("no free DevTools port in 9250-9269");
    }

    static String json(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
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
