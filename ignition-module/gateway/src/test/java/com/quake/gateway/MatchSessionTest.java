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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** The names a match remembers for the admin's connection log. */
public class MatchSessionTest {

    @Test
    public void joinsThatNeverConnectCantPushOutPlayersNames() {
        MatchSession m = new MatchSession("m1", new MatchSession.Settings(), 60_000);
        m.rememberName("host", "Ann");
        m.rememberName("player", "Bob");
        assertEquals("Ann", m.joinedName("host"));     // their pages connected
        assertEquals("Bob", m.joinedName("player"));
        m.rememberName("late", "Cy");                  // joined, not connected yet
        for (int i = 0; i < 1000; i++) {               // a script joining with a new cookie each time
            m.rememberName("script-" + i, "Bot");
        }
        assertEquals("Ann", m.joinedName("host"));     // a reconnect still has its name
        assertEquals("Bob", m.joinedName("player"));
        assertNull(m.joinedName("late"));              // pushed out among the joins, as the script's own
        // Joining again under another name: the new name, once the page connects
        m.rememberName("player", "Bobby");
        assertEquals("Bobby", m.joinedName("player"));
        assertEquals("Bobby", m.joinedName("player"));
    }
}
