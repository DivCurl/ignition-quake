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

package com.quake.headless;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A private network for engines in one JVM: the packet switch behind engine/net_headless.c.
 *
 * <p>Each engine that joins gets an address, 10.x.y.z, and opens sockets on ports there, as with
 * UDP. A packet sent to an address and port lands in that socket's queue; the engine reads it on
 * its next frame. Quake's Datagram driver (net_dgrm.c) does the rest: connections, reliable
 * messages, retries. Like UDP, nothing is guaranteed: a packet to a port nobody has open, or to
 * a full queue, is dropped.
 *
 * <p>Engines given the same hub can play together; an engine with its own hub can only host a
 * local game. Thread-safe: every engine runs on its own thread.
 *
 * <p>For debugging, {@code -Dquake.net.trace=true} prints every packet's addresses, Datagram
 * header and first byte, and the text of console commands sent to a server.
 */
public final class NetHub {

    /** Addresses are 10.0.0.1 upwards. */
    private static final int NETWORK = 10 << 24;
    /** Packets waiting per socket before new ones are dropped (about 1 s at 72 fps, 8 players). */
    private static final int QUEUE_MAX = 1024;
    /** First port handed out for "any free port", as an operating system would. */
    private static final int EPHEMERAL = 40000;

    private static final boolean TRACE = Boolean.getBoolean("quake.net.trace");
    private final AtomicInteger nextHost = new AtomicInteger(1);
    private final Map<Integer, Host> hosts = new ConcurrentHashMap<>();

    /** Joins the network with a new address. Close the host when its engine ends. */
    public Host join() {
        int n = nextHost.getAndIncrement();
        if (n >= 1 << 24) {
            throw new IllegalStateException("network full");
        }
        Host h = new Host(NETWORK | n);
        hosts.put(h.address, h);
        return h;
    }

    /**
     * Joins the network again with an address this network handed out before, so a game's server
     * takes a returning player back (id's rule: a connect from a connected address replaces the old
     * connection). Null if the address is in use now, or was never handed out.
     */
    public Host rejoin(int address) {
        int n = address - NETWORK;
        if (n < 1 || n >= nextHost.get()) {
            return null;
        }
        Host h = new Host(address);
        return hosts.putIfAbsent(address, h) == null ? h : null;
    }

    /** Engines on this network now. */
    public int size() {
        return hosts.size();
    }

    public static String format(int addr) {
        return ((addr >>> 24) & 255) + "." + ((addr >>> 16) & 255) + "." + ((addr >>> 8) & 255) + "." + (addr & 255);
    }

    static final class Packet {
        final int fromAddr, fromPort;
        final byte[] data;

        Packet(int fromAddr, int fromPort, byte[] data) {
            this.fromAddr = fromAddr;
            this.fromPort = fromPort;
            this.data = data;
        }
    }

    private static final class Socket {
        final int port;
        final ArrayDeque<Packet> queue = new ArrayDeque<>();

        Socket(int port) {
            this.port = port;
        }

        synchronized void offer(Packet p) {
            if (queue.size() < QUEUE_MAX) {
                queue.add(p);
            }
        }

        synchronized Packet poll() {
            return queue.poll();
        }

        synchronized int size() {
            return queue.size();
        }
    }

    /** Takes a host's packets as they arrive, for a host whose engine runs elsewhere. */
    public interface Receiver {
        void deliver(int toPort, int fromAddr, int fromPort, byte[] data);
    }

    /** One engine's place on the network. */
    public final class Host implements AutoCloseable {
        final int address;
        private final Map<Integer, Socket> byHandle = new ConcurrentHashMap<>();
        private final Map<Integer, Socket> byPort = new ConcurrentHashMap<>();
        private int nextHandle = 1, nextPort = EPHEMERAL;

        Host(int address) {
            this.address = address;
        }

        public int address() {
            return address;
        }

        /** The address as text, e.g. "10.0.0.3". */
        public String addressString() {
            return format(address);
        }

        /** Opens a socket on a port (0 = any free one); its handle, or -1 if the port is taken. */
        synchronized int open(int port) {
            if (port == 0) {
                while (byPort.containsKey(nextPort)) {
                    nextPort = nextPort >= 65535 ? EPHEMERAL : nextPort + 1;
                }
                port = nextPort;
                nextPort = nextPort >= 65535 ? EPHEMERAL : nextPort + 1;
            } else if (port < 0 || port > 65535 || byPort.containsKey(port)) {
                return -1;
            }
            Socket s = new Socket(port);
            int handle = nextHandle++;
            byHandle.put(handle, s);
            byPort.put(port, s);
            return handle;
        }

        synchronized void closeSocket(int handle) {
            Socket s = byHandle.remove(handle);
            if (s != null) {
                byPort.remove(s.port);
            }
        }

        int port(int handle) {
            Socket s = byHandle.get(handle);
            return s == null ? 0 : s.port;
        }

        /** Sends a packet; addr -1 broadcasts to that port on every other engine. Returns len, or -1. */
        int send(int handle, int addr, int port, byte[] data) {
            Socket from = byHandle.get(handle);
            if (from == null) {
                return -1;
            }
            Packet p = new Packet(address, from.port, data);
            if (TRACE) {
                int hdr = data.length >= 4 ? ((data[0] & 255) << 24) | ((data[1] & 255) << 16) | ((data[2] & 255) << 8) | (data[3] & 255) : 0;
                int seq = data.length >= 8 ? ((data[4] & 255) << 24) | ((data[5] & 255) << 16) | ((data[6] & 255) << 8) | (data[7] & 255) : -1;
                System.out.printf("NET %s:%d -> %s:%d len %d flags %08x seq %d first %02x%n", format(address), from.port,
                        addr == -1 ? "*" : format(addr), port, data.length, hdr & 0xffff0000, seq, data.length > 8 ? data[8] & 255 : -1);
                if (data.length > 9 && data[8] == 4 && data.length < 200) {
                    System.out.println("    text: " + new String(data, 9, data.length - 9, java.nio.charset.StandardCharsets.ISO_8859_1).replace((char) 0, (char) 124).replace((char) 10, (char) 126));
                }
            }
            if (addr == -1) {
                for (Host h : hosts.values()) {
                    if (h != this) {
                        h.deliver(port, p);
                    }
                }
            } else {
                Host h = hosts.get(addr);
                if (h != null) {
                    h.deliver(port, p);
                }
            }
            return data.length;   // sent, as UDP reports it, even if nobody receives it
        }

        private void deliver(int port, Packet p) {
            Socket s = byPort.get(port);
            if (s == null) {
                return;
            }
            Receiver r = receiver;
            if (r != null) {
                r.deliver(port, p.fromAddr, p.fromPort, p.data);
            } else {
                s.offer(p);
            }
        }

        // ── A host whose engine is elsewhere: a browser page over a WebSocket ──

        private volatile Receiver receiver;
        private final Map<Integer, Integer> handleByPort = new ConcurrentHashMap<>();

        /**
         * Hands every packet for this host's open ports to the receiver instead of queueing it:
         * for a browser page, whose engine reads its packets from the page's WebSocket.
         */
        public void setReceiver(Receiver r) {
            receiver = r;
        }

        /** Opens a socket on exactly this port, as the page's engine did; false if it is taken. */
        public synchronized boolean bind(int port) {
            if (handleByPort.containsKey(port)) {
                return true;
            }
            int h = open(port);
            if (h < 0) {
                return false;
            }
            handleByPort.put(port, h);
            return true;
        }

        public synchronized void unbind(int port) {
            Integer h = handleByPort.remove(port);
            if (h != null) {
                closeSocket(h);
            }
        }

        /** Sends a packet from one of this host's ports (opened on the spot if the page didn't say). */
        public int sendFrom(int port, int addr, int toPort, byte[] data) {
            Integer h = handleByPort.get(port);
            if (h == null) {
                if (!bind(port)) {
                    return -1;
                }
                h = handleByPort.get(port);
            }
            return send(h, addr, toPort, data);
        }

        /** The next packet waiting for a socket, or null. */
        Packet recv(int handle) {
            Socket s = byHandle.get(handle);
            return s == null ? null : s.poll();
        }

        int pending(int handle) {
            Socket s = byHandle.get(handle);
            return s == null ? 0 : s.size();
        }

        /** Leaves the network: its sockets close and packets to it are dropped. */
        @Override
        public void close() {
            hosts.remove(address);
            receiver = null;
            handleByPort.clear();
            byHandle.clear();
            byPort.clear();
        }
    }
}
