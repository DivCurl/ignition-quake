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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CD music files: <game>/music/trackNN.ogg (or .mp3) in the gateway's Quake folder, the layout
 * source ports such as QuakeSpasm use. Names are matched in any case. Served with HTTP range
 * support so the browser's audio element can loop and seek.
 */
final class MusicFiles {

    private static final Pattern GAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern FILE = Pattern.compile("track(\\d{2})\\.(ogg|mp3)");
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d{0,18})-(\\d{0,18})");   // 18 digits always fit a long

    private MusicFiles() {
    }

    /** The music file for a track, preferring .ogg, or null. */
    static File find(File quakeDir, String game, int track) {
        File music = child(child(quakeDir, game), "music");
        if (music == null) {
            return null;
        }
        String base = String.format(Locale.ROOT, "track%02d", track);
        for (String ext : new String[] {".ogg", ".mp3"}) {
            File f = child(music, base + ext);
            if (f != null && f.isFile()) {
                return f;
            }
        }
        return null;
    }

    /** Number of track files in <game>/music, for the health page. */
    static int count(File quakeDir, String game) {
        int n = 0;
        for (int t = 1; t < 100; t++) {
            if (find(quakeDir, game, t) != null) {
                n++;
            }
        }
        return n;
    }

    /**
     * {"2":"/system/quake/music/id1/track02.ogg",...}: each track a game can play, by number, for the
     * play page. The game's own music first, then Quake's (id1), as QuakeSpasm searches.
     */
    static String tracksJson(File quakeDir, String game) {
        StringBuilder sb = new StringBuilder("{");
        for (int t = 1; t < 100; t++) {
            String dir = game;
            File f = find(quakeDir, game, t);
            if (f == null && !"id1".equals(game)) {
                dir = "id1";
                f = find(quakeDir, dir, t);
            }
            if (f != null) {
                sb.append(sb.length() > 1 ? "," : "").append(Pages.jsonString(Integer.toString(t))).append(':')
                  .append(Pages.jsonString("/system/quake/music/" + dir + "/" + f.getName().toLowerCase(Locale.ROOT)));
            }
        }
        return sb.append('}').toString();
    }

    /** Serves "<game>/trackNN.ext" from the Quake folder; 404 for anything else. */
    static void serve(File quakeDir, String path, HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int slash = path.indexOf('/');
        String game = slash > 0 ? path.substring(0, slash) : "";
        String name = slash > 0 ? path.substring(slash + 1) : "";
        Matcher m = FILE.matcher(name);
        if (!GAME.matcher(game).matches() || !m.matches()) {
            resp.sendError(404);
            return;
        }
        File f = find(quakeDir, game, Integer.parseInt(m.group(1)));
        if (f == null || !f.getName().toLowerCase(Locale.ROOT).endsWith("." + m.group(2))) {
            resp.sendError(404);
            return;
        }

        long length = f.length();
        long start = 0, end = length - 1;
        String range = req.getHeader("Range");
        boolean partial = false;
        if (range != null) {
            Matcher r = RANGE.matcher(range.trim());
            if (r.matches() && !(r.group(1).isEmpty() && r.group(2).isEmpty())) {
                if (r.group(1).isEmpty()) {          // last N bytes
                    start = Math.max(0, length - Long.parseLong(r.group(2)));
                } else {
                    start = Long.parseLong(r.group(1));
                    if (!r.group(2).isEmpty()) {
                        end = Math.min(end, Long.parseLong(r.group(2)));
                    }
                }
                if (start > end || start >= length) {
                    resp.setHeader("Content-Range", "bytes */" + length);
                    resp.sendError(416);
                    return;
                }
                partial = true;
            }
        }

        resp.setContentType(name.endsWith(".ogg") ? "audio/ogg" : "audio/mpeg");
        resp.setHeader("Accept-Ranges", "bytes");
        resp.setHeader("Cache-Control", "public, max-age=86400");
        if (partial) {
            resp.setStatus(206);
            resp.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + length);
        }
        long remaining = end - start + 1;
        resp.setContentLengthLong(remaining);
        try (RandomAccessFile in = new RandomAccessFile(f, "r"); OutputStream out = resp.getOutputStream()) {
            in.seek(start);
            byte[] buf = new byte[64 * 1024];
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) {
                    break;
                }
                out.write(buf, 0, n);
                remaining -= n;
            }
        }
    }

    /** A child of dir whose name matches in any case, or null. */
    private static File child(File dir, String name) {
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        File exact = new File(dir, name);
        if (exact.exists()) {
            return exact;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().equalsIgnoreCase(name)) {
                    return f;
                }
            }
        }
        return null;
    }
}
