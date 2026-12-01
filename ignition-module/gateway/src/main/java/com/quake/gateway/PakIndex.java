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

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the file list of a Quake .pak, as COM_LoadPackFile does: a 12-byte header ("PACK",
 * directory offset, directory length) and 64-byte entries (56-byte name, offset, length); and a
 * level's name from its .bsp (the worldspawn "message" the game shows as the level starts).
 */
final class PakIndex {

    private static final int ENTRY = 64, NAME = 56;
    private static final int MAX_FILES = 4096;   // MAX_FILES_IN_PACK in common.c
    /** The worldspawn entity comes first in a level's entities: its first few KB hold it. */
    private static final int WORLDSPAWN_BYTES = 8192;

    private PakIndex() {
    }

    /**
     * Puts the maps/*.bsp in a pak into titles (lower case, without folder or extension), each with
     * its level name ("" when it has none). A map already there is replaced: a later pak overrides
     * an earlier one, as in the game.
     */
    static void maps(File pak, Map<String, String> titles) {
        try (RandomAccessFile f = new RandomAccessFile(pak, "r")) {
            byte[] header = new byte[12];
            f.readFully(header);
            ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            if (h.getInt(0) != 0x4b434150) {   // "PACK"
                return;
            }
            int dirOfs = h.getInt(4), dirLen = h.getInt(8);
            int count = dirLen / ENTRY;
            if (dirOfs < 12 || count <= 0 || count > MAX_FILES || dirOfs + (long) dirLen > f.length()) {
                return;
            }
            byte[] dir = new byte[count * ENTRY];
            f.seek(dirOfs);
            f.readFully(dir);
            ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < count; i++) {
                int end = i * ENTRY;
                while (end < i * ENTRY + NAME && dir[end] != 0) {
                    end++;
                }
                String n = new String(dir, i * ENTRY, end - i * ENTRY, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
                if (n.startsWith("maps/") && n.endsWith(".bsp") && n.indexOf('/', 5) < 0 && isLevel(n.substring(5))) {
                    int ofs = d.getInt(i * ENTRY + NAME), len = d.getInt(i * ENTRY + NAME + 4);
                    titles.put(n.substring(5, n.length() - 4), ofs >= 0 && len > 0 ? title(f, ofs, len) : "");
                }
            }
        } catch (IOException e) {
            // not a readable pak: no maps from it
        }
    }

    /** A loose maps/NAME.bsp's level name, or "". */
    static String title(File bsp) {
        try (RandomAccessFile f = new RandomAccessFile(bsp, "r")) {
            return title(f, 0, f.length());
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * The level name in the .bsp at ofs (len bytes long) in f: a version, then the lumps' offsets
     * and lengths, the entities' text first; its first entity is worldspawn. "" when there is none.
     */
    private static String title(RandomAccessFile f, long ofs, long len) throws IOException {
        if (len < 12 || ofs + len > f.length()) {
            return "";
        }
        byte[] lump = new byte[8];
        f.seek(ofs + 4);
        f.readFully(lump);
        ByteBuffer l = ByteBuffer.wrap(lump).order(ByteOrder.LITTLE_ENDIAN);
        int entOfs = l.getInt(0), entLen = l.getInt(4);
        if (entOfs < 0 || entLen <= 0 || entOfs + (long) entLen > len) {
            return "";
        }
        byte[] text = new byte[Math.min(entLen, WORLDSPAWN_BYTES)];
        f.seek(ofs + entOfs);
        f.readFully(text);
        return worldspawnMessage(text);
    }

    /** The "message" of the first entity in a level's entity text, made plain; "" without one. */
    static String worldspawnMessage(byte[] text) {
        StringBuilder sb = new StringBuilder(text.length);
        for (byte b : text) {
            sb.append((char) (b & 0x7f));   // Quake's gold letters are the same letters with the top bit set
        }
        String s = sb.toString();
        int open = s.indexOf('{'), close = s.indexOf('}', open + 1);
        if (open < 0 || close < 0) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"message\"\\s*\"([^\"]*)\"")
                .matcher(s.substring(open, close));
        if (!m.find()) {
            return "";
        }
        String msg = m.group(1).replace("\\n", " ").replaceAll("[\\x00-\\x1f]", " ").replaceAll("\\s+", " ").trim();
        return msg.length() > 60 ? msg.substring(0, 60).trim() : msg;
    }

    /** Quake keeps its ammo and health box models as maps/b_*.bsp; those aren't levels. */
    static boolean isLevel(String fileName) {
        return !fileName.startsWith("b_");
    }
}
