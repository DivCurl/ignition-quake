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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import jakarta.servlet.http.HttpServletRequest;
import java.io.File;
import java.lang.reflect.Proxy;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Who the connection log believes: the same-origin check and the client's address behind a proxy. */
public class ConnectionLogTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String PROXY = "172.31.253.10", CLIENT = "198.51.100.4";

    /** A log with the proxy above listed under Trusted Proxies. */
    private ConnectionLog log() throws Exception {
        File dir = tmp.newFolder("connections");
        ConnectionLog log = new ConnectionLog(dir, new File(dir.getParentFile(), "connection-log.properties"),
                ZoneOffset.UTC, () -> 1_780_308_000_000L, false);
        assertNull(log.update(30, PROXY));
        return log;
    }

    /** A request with these headers ("Name: value" each) from this address. */
    private static HttpServletRequest request(String remote, String... headers) {
        return (HttpServletRequest) Proxy.newProxyInstance(ConnectionLogTest.class.getClassLoader(),
                new Class<?>[] {HttpServletRequest.class}, (proxy, method, args) -> {
                    List<String> values = new ArrayList<>();
                    if (args != null && args.length == 1 && args[0] instanceof String) {
                        for (String h : headers) {
                            int colon = h.indexOf(':');
                            if (h.substring(0, colon).equalsIgnoreCase((String) args[0])) {
                                values.add(h.substring(colon + 1).trim());
                            }
                        }
                    }
                    switch (method.getName()) {
                        case "getRemoteAddr":
                            return remote;
                        case "getHeader":
                            return values.isEmpty() ? null : values.get(0);
                        case "getHeaders":
                            return Collections.enumeration(values);
                        default:
                            return null;
                    }
                });
    }

    @Test
    public void theSameOriginCheckBelievesOnlyTrustedProxies() throws Exception {
        ConnectionLog log = log();
        // Straight to the gateway: the Host header, port and all
        assertTrue(log.sameHost(request(CLIENT, "Host: gw.example:8088"), "gw.example:8088"));
        assertTrue(log.sameHost(request(CLIENT, "Host: GW.example:8088"), "gw.example:8088"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gw.example"), "gw.example:8088"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gw.example:8088"), "evil.example"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gw.example:8088"), null));
        // nginx's default rewrites Host to its upstream: X-Forwarded-Host, from the trusted proxy only
        assertTrue(log.sameHost(request(PROXY, "Host: gateway:8088", "X-Forwarded-Host: gw.example:18114"), "gw.example:18114"));
        assertTrue(log.sameHost(request(PROXY, "Host: gateway:8088", "X-Forwarded-Host: gw.example"), "gw.example:18114"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gateway:8088", "X-Forwarded-Host: gw.example:18114"), "gw.example:18114"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gateway:8088", "X-Forwarded-Host: gw.example"), "gw.example:18114"));
        // The nearest proxy's X-Forwarded-Host counts, not one a client put in front of it
        assertFalse(log.sameHost(request(PROXY, "Host: gateway:8088", "X-Forwarded-Host: evil.example:18114",
                "X-Forwarded-Host: gw.example:18114"), "evil.example:18114"));
        // nginx's $host drops the port: believed from the trusted proxy, not from anyone else
        assertTrue(log.sameHost(request(PROXY, "Host: gw.example"), "gw.example:18114"));
        assertTrue(log.sameHost(request(PROXY, "Host: [2001:db8::5]"), "[2001:db8::5]:18114"));
        assertFalse(log.sameHost(request(CLIENT, "Host: gw.example"), "gw.example:18114"));
        assertFalse(log.sameHost(request(PROXY, "Host: gw.example"), "evil.example:18114"));
        assertFalse(log.sameHost(request(PROXY, "Host: gw.example:8088"), "gw.example:18114"));
        assertFalse(log.sameHost(request(PROXY, "Host: 2001:db8::5"), "[2001:db8::5]:18114"));
        log.close();
    }

    @Test
    public void theClientsAddressComesFromTrustedProxiesOnly() throws Exception {
        ConnectionLog log = log();
        assertEquals(CLIENT, log.address(request(PROXY, "X-Forwarded-For: " + CLIENT)));
        // A forged first entry: the address read from the right past the proxy is the client's
        assertEquals(CLIENT, log.address(request(PROXY, "X-Forwarded-For: 203.0.113.9, " + CLIENT)));
        // Straight to the gateway, a client's own header is ignored
        assertEquals(CLIENT, log.address(request(CLIENT, "X-Forwarded-For: 203.0.113.9")));
        log.close();
    }
}
