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
 * BrowserCheck for Firefox: drives headless Firefox over WebDriver BiDi (Firefox doesn't speak
 * Chrome's DevTools protocol), JDK only. Opens a page, lets it run in real time, runs JavaScript at
 * set times, then prints the page's console and a JavaScript expression's value and saves a
 * screenshot.
 *
 *   java scripts/lib/FirefoxCheck.java <firefox.exe> <url> <seconds> <screenshot.png>
 *        [--eval EXPRESSION] [--run "AT|EXPRESSION;;..."] [--window W,H] [--pref NAME=VALUE]...
 *        [--log FILE] [--quiet]
 *
 * --run and --eval as BrowserCheck's (promises are awaited). --pref sets one of Firefox's
 * preferences (about:config) for the run; --log keeps Firefox's own output. The page's console is
 * printed as it comes, so a crash doesn't lose it. Pass --quiet for GLQuake: Firefox 161's remote
 * agent takes the whole browser down passing on the client's long GL_EXTENSIONS console line (a
 * player's Firefox, without the remote agent, runs it). The remote port is a free one in 9250-9269,
 * as BrowserCheck's, and each run has its own throwaway profile. The run works in a tab of its own
 * (the first one Firefox lists is its own and refuses commands). Unlike headless Chrome, Firefox
 * lets the start page open the game's tab, so --eval and the screenshot go to the newest tab.
 */
public class FirefoxCheck {

    static WebSocket ws;
    static final AtomicInteger ids = new AtomicInteger();
    static final Map<Integer, CompletableFuture<String>> pending = new ConcurrentHashMap<>();
    static boolean quiet;
    static String context;

    public static void main(String[] a) throws Exception {
        if (a.length < 4) {
            System.err.println("usage: java FirefoxCheck.java <firefox.exe> <url> <seconds> <screenshot.png> "
                    + "[--eval EXPR] [--run AT|EXPR;;...] [--window W,H] [--pref NAME=VALUE]... [--log FILE] [--quiet]");
            System.exit(2);
        }
        String url = a[1];
        int seconds = Integer.parseInt(a[2]);
        Path png = Path.of(a[3]);
        String eval = null, runs = null, window = "1024,768", log = null;
        StringBuilder prefs = new StringBuilder();   // user.js
        for (int i = 4; i < a.length; i++) {
            switch (a[i]) {
                case "--eval": eval = a[++i]; break;
                case "--run": runs = a[++i]; break;
                case "--window": window = a[++i]; break;
                case "--pref": {
                    String[] p = a[++i].split("=", 2);
                    String v = p[1].matches("true|false|-?\\d+") ? p[1] : quote(p[1]);
                    prefs.append("user_pref(").append(quote(p[0])).append(", ").append(v).append(");\n");
                    break;
                }
                case "--log": log = a[++i]; break;
                case "--quiet": quiet = true; break;
                default: throw new IllegalArgumentException("unknown option " + a[i]);
            }
        }

        int port = freePort();
        Path profile = Files.createTempDirectory("firefoxcheck");
        Files.writeString(profile.resolve("user.js"), prefs);
        Process ff = new ProcessBuilder(a[0], "--headless", "--no-remote", "--remote-debugging-port", Integer.toString(port),
                "--profile", profile.toString())
                .redirectErrorStream(true)
                .redirectOutput(log != null ? ProcessBuilder.Redirect.to(Path.of(log).toFile()) : ProcessBuilder.Redirect.DISCARD).start();
        try {
            for (int i = 0; i < 60 && ws == null; i++) {
                try {
                    ws = HttpClient.newHttpClient().newWebSocketBuilder()
                            .buildAsync(URI.create("ws://127.0.0.1:" + port + "/session"), new Listener())
                            .get(2, TimeUnit.SECONDS);
                } catch (Exception e) {
                    Thread.sleep(500);
                }
            }
            if (ws == null) {
                throw new IllegalStateException("Firefox's WebDriver BiDi endpoint didn't come up");
            }
            String session = call("session.new", "{\"capabilities\":{}}");
            System.out.println("browser: " + find(session, "\"browserName\":\"([^\"]+)\"") + " "
                    + find(session, "\"browserVersion\":\"([^\"]+)\""));
            if (!quiet) {
                call("session.subscribe", "{\"events\":[\"log.entryAdded\"]}");
            }
            context = find(call("browsingContext.create", "{\"type\":\"tab\"}"), "\"context\":\"([^\"]+)\"");
            String[] size = window.split(",");
            call("browsingContext.setViewport", "{\"context\":\"" + context + "\",\"viewport\":{\"width\":" + size[0].trim()
                    + ",\"height\":" + size[1].trim() + "}}");

            List<String[]> timed = new ArrayList<>();   // {at ms, expression}
            if (runs != null) {
                for (String r : runs.split(";;")) {
                    int bar = r.indexOf('|');
                    timed.add(new String[] {String.valueOf((long) (Double.parseDouble(r.substring(0, bar)) * 1000)), r.substring(bar + 1)});
                }
            }
            long t0 = System.currentTimeMillis();
            call("browsingContext.navigate", "{\"context\":\"" + context + "\",\"url\":" + quote(url) + ",\"wait\":\"complete\"}");
            long end = t0 + seconds * 1000L;
            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis() - t0;
                for (String[] t : timed) {
                    if (t[0] != null && now >= Long.parseLong(t[0])) {
                        t[0] = null;
                        String v = eval(t[1]);
                        if (!quiet) {
                            System.out.println("run at " + now / 1000.0 + " s: " + v);
                        }
                    }
                }
                Thread.sleep(100);
            }
            // The newest tab: the game's, if the page opened one (top-level tabs only, newest last)
            Matcher tabs = Pattern.compile("\"context\":\"([^\"]+)\"").matcher(call("browsingContext.getTree", "{\"maxDepth\":0}"));
            while (tabs.find()) {
                context = tabs.group(1);
            }
            if (eval != null) {
                System.out.println("eval: " + eval(eval));
            }
            String shot = call("browsingContext.captureScreenshot", "{\"context\":\"" + context + "\"}");
            Files.write(png, Base64.getDecoder().decode(find(shot, "\"data\":\"([^\"]+)\"")));
            System.out.println("screenshot: " + png.toAbsolutePath());
            call("session.end", "{}");
        } finally {
            ff.destroy();
            if (!ff.waitFor(10, TimeUnit.SECONDS)) {
                ff.destroyForcibly();
            }
            try (var files = Files.walk(profile)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            } catch (IOException e) {
                // a file Firefox still holds: Temp's own cleanup gets it
            }
        }
        System.exit(0);
    }

    /** A JavaScript expression's value as a string (promises awaited); an exception as its text. */
    static String eval(String expression) throws Exception {
        String r = call("script.evaluate", "{\"expression\":" + quote(expression) + ",\"target\":{\"context\":\"" + context
                + "\"},\"awaitPromise\":true,\"resultOwnership\":\"none\"}");
        if (r.contains("\"type\":\"exception\"")) {
            return "exception: " + unquote(find(r, "\"text\":\"((?:[^\"\\\\]|\\\\.)*)\""));
        }
        Matcher m = Pattern.compile("\"result\":\\{\"type\":\"(\\w+)\"(?:,\"value\":(\"(?:[^\"\\\\]|\\\\.)*\"|[^,}]*))?").matcher(r);
        if (!m.find()) {
            return r;
        }
        String v = m.group(2);
        if (v == null) {
            return m.group(1);
        }
        return v.startsWith("\"") ? unquote(v.substring(1, v.length() - 1)) : v;
    }

    static String call(String method, String params) throws Exception {
        int id = ids.incrementAndGet();
        CompletableFuture<String> f = new CompletableFuture<>();
        pending.put(id, f);
        ws.sendText("{\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}", true).join();
        String r = f.get(120, TimeUnit.SECONDS);
        if (r.startsWith("{\"type\":\"error\"")) {   // the reply's own type, not a page exception's
            throw new IllegalStateException(method + ": " + r);
        }
        return r;
    }

    static final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                String msg = text.toString();
                text.setLength(0);
                if (msg.contains("\"method\":\"log.entryAdded\"")) {
                    if (!quiet) {   // as it comes, so a crash doesn't lose it
                        System.out.println("console: " + unquote(find(msg, "\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"")));
                    }
                } else {
                    Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(msg);
                    if (m.find()) {
                        CompletableFuture<String> f = pending.remove(Integer.parseInt(m.group(1)));
                        if (f != null) {
                            f.complete(msg);
                        }
                    }
                }
            }
            w.request(1);
            return null;
        }
    }

    static int freePort() {
        for (int p = 9250; p < 9270; p++) {
            try (ServerSocket s = new ServerSocket(p)) {
                return p;
            } catch (IOException e) {
                // taken
            }
        }
        throw new IllegalStateException("no free remote port in 9250-9269");
    }

    static String find(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1) : "";
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    static String unquote(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'u': sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; break;
                    default: sb.append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
