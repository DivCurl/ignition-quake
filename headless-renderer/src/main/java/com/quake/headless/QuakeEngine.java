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

import com.dylibso.chicory.compiler.InterpreterFallback;
import com.dylibso.chicory.compiler.MachineFactoryCompiler;
import com.dylibso.chicory.runtime.ExportFunction;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.runtime.InterpreterMachine;
import com.dylibso.chicory.runtime.Machine;
import com.dylibso.chicory.runtime.Memory;
import com.dylibso.chicory.wasi.WasiOptions;
import com.dylibso.chicory.wasi.WasiPreview1;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.WasmModule;
import com.dylibso.chicory.wasm.types.FunctionType;
import com.dylibso.chicory.wasm.types.ValType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * One Quake engine: an instance of {@code quake.wasm} (WinQuake built by scripts/build-engine.sh)
 * with its own linear memory, so engines in the same JVM share no state.
 *
 * <p>Not thread-safe: create, drive and close an engine on a single thread. A fatal engine error
 * ({@code Sys_Error}) surfaces as {@link com.dylibso.chicory.wasi.WasiExitException} from the
 * call that hit it and ends only this engine.
 */
public final class QuakeEngine implements AutoCloseable {

    /** Guest path where the game data folder (the one holding {@code id1/}) is mounted. */
    public static final String GUEST_BASEDIR = "/quake";
    /** Guest path of the player's writable folder, when {@link Config#userdir} is set. */
    public static final String GUEST_USERDIR = "/user";

    /** The parsed and compiled engine module. Build once per JVM and share between engines. */
    public static final class Program {
        final WasmModule module;
        final Function<Instance, Machine> machineFactory;
        final boolean compiled;

        private Program(WasmModule module, Function<Instance, Machine> machineFactory, boolean compiled) {
            this.module = module;
            this.machineFactory = machineFactory;
            this.compiled = compiled;
        }

        /**
         * Loads {@code quake.wasm} from the classpath (packaged by the headless-renderer build).
         *
         * @param compile true to translate the module to JVM bytecode (about 35x faster than the
         *                interpreter, which is only useful for debugging)
         */
        public static Program fromClasspath(boolean compile) throws IOException {
            try (InputStream in = QuakeEngine.class.getResourceAsStream("/quake.wasm")) {
                if (in == null) {
                    throw new IOException("quake.wasm not on the classpath; run scripts/build-engine.sh before the Maven build");
                }
                return of(Parser.parse(in), compile);
            }
        }

        public static Program fromFile(Path wasm, boolean compile) {
            return of(Parser.parse(wasm), compile);
        }

        private static Program of(WasmModule module, boolean compile) {
            Function<Instance, Machine> factory = compile
                    ? MachineFactoryCompiler.builder(module).withInterpreterFallback(InterpreterFallback.WARN).compile()
                    : InterpreterMachine::new;
            return new Program(module, factory, compile);
        }

        public boolean isCompiled() {
            return compiled;
        }
    }

    /** Engine settings. {@code basedir} is the host folder that holds {@code id1/}. */
    public static final class Config {
        public Path basedir;
        public int width = 640;
        public int height = 480;
        /** Engine hunk size in MB (WinQuake's -mem). */
        public int memoryMb = 16;
        /** Engine command line after the program name, e.g. {@code +map e1m1} or {@code +timedemo demo1}. */
        public List<String> args = new ArrayList<>();
        /**
         * Optional writable folder for this player (QuakeSpasm's -userdir): saves, config.cfg,
         * screenshots and demos go to {@code <userdir>/<game>/}, which is also searched first.
         * Without it, writes go to the game folder itself.
         */
        public Path userdir;
        /**
         * The network this engine joins (engine/net_headless.c): engines on the same hub can host
         * and join each other's games. Null gives the engine a network of its own.
         */
        public NetHub net;
        public OutputStream stdout = OutputStream.nullOutputStream();
        public OutputStream stderr = OutputStream.nullOutputStream();
    }

    private final WasiPreview1 wasi;
    private final NetHub.Host netHost;
    private final Instance instance;
    private final Memory memory;
    private final ExportFunction fnFrame, fnTimedemo, fnKey, fnMouse, fnCmd, fnAlloc, fnFree;
    private final int width, height, rowBytes, framebufferPtr, palettePtr;
    private final ExportFunction fnAudioPlayed, fnCdSerial, fnCdState, fnCdVolume, fnLoading;
    private final ExportFunction fnSvMap, fnSvMaxPlayers, fnSvPlayerName, fnSvPlayerFrags, fnSvReport, fnClConnected;
    private final int audioRate, audioRingPtr, audioRingFrames;
    private int audioRead = -1;

    public QuakeEngine(Program program, Config config) {
        List<String> argv = new ArrayList<>();
        argv.add("quake");
        if (config.userdir != null) {
            argv.add("-userdir");
            argv.add(GUEST_USERDIR);
        }
        argv.addAll(config.args);
        WasiOptions.Builder ob = WasiOptions.builder()
                .withStdout(config.stdout)
                .withStderr(config.stderr)
                .withArguments(argv)
                .withDirectory(GUEST_BASEDIR, config.basedir.toAbsolutePath().normalize())
                .withThrowOnExit0(true);   // "quit" (Sys_Quit) ends the engine like an error does
        if (config.userdir != null) {
            ob.withDirectory(GUEST_USERDIR, config.userdir.toAbsolutePath().normalize());
        }
        WasiOptions options = ob.build();
        WasiPreview1 w = WasiPreview1.builder().withOptions(options).build();
        NetHub.Host host = (config.net != null ? config.net : new NetHub()).join();
        try {
            instance = Instance.builder(program.module)
                    .withImportValues(ImportValues.builder().addFunction(w.toHostFunctions())
                            .addFunction(netFunctions(host)).build())
                    .withMachineFactory(program.machineFactory)
                    .withStart(false)
                    .build();
            memory = instance.memory();
            instance.export("_initialize").apply();
            instance.export("qk_init").apply(config.width, config.height, config.memoryMb);
        } catch (RuntimeException | Error e) {
            w.close();
            host.close();
            throw e;
        }
        wasi = w;
        netHost = host;
        fnFrame = instance.export("qk_frame");
        fnTimedemo = instance.export("qk_timedemo");
        fnKey = instance.export("qk_key");
        fnMouse = instance.export("qk_mouse");
        fnCmd = instance.export("qk_cmd");
        fnAlloc = instance.export("qk_alloc");
        fnFree = instance.export("qk_free");
        // The video mode is fixed at init, so the buffer addresses don't change afterwards.
        width = (int) instance.export("qk_width").apply()[0];
        height = (int) instance.export("qk_height").apply()[0];
        rowBytes = (int) instance.export("qk_rowbytes").apply()[0];
        framebufferPtr = (int) instance.export("qk_framebuffer").apply()[0];
        palettePtr = (int) instance.export("qk_palette").apply()[0];
        fnAudioPlayed = instance.export("qk_audio_played");
        fnCdSerial = instance.export("qk_cd_serial");
        fnLoading = instance.export("qk_loading");
        fnSvMap = instance.export("qk_sv_map");
        fnSvMaxPlayers = instance.export("qk_sv_maxplayers");
        fnSvPlayerName = instance.export("qk_sv_player_name");
        fnSvPlayerFrags = instance.export("qk_sv_player_frags");
        fnSvReport = instance.export("qk_sv_report");
        fnClConnected = instance.export("qk_cl_connected");
        fnCdState = instance.export("qk_cd_state");
        fnCdVolume = instance.export("qk_cd_volume");
        audioRate = (int) instance.export("qk_audio_rate").apply()[0];
        audioRingPtr = (int) instance.export("qk_audio_buffer").apply()[0];
        audioRingFrames = (int) instance.export("qk_audio_ring_frames").apply()[0];
    }

    /** CD music: a counter that changes whenever the track, looping or paused state changes. */
    /** True while a map loads: nothing is drawn until it is done. */
    public boolean loading() {
        return fnLoading.apply()[0] != 0;
    }

    /** A server's current map ("dm1"), or "" when no server is running. */
    public String serverMap() {
        return memory.readCString((int) fnSvMap.apply()[0]);
    }

    /** Most players the server takes (maxplayers). */
    public int serverMaxPlayers() {
        return (int) fnSvMaxPlayers.apply()[0];
    }

    /** One player in a server: name and frags. */
    public static final class Player {
        public final String name;
        public final int frags;

        Player(String name, int frags) {
            this.name = name;
            this.frags = frags;
        }
    }

    /** The players in the game on this server, in slot order (players still connecting are left out). */
    public List<Player> serverPlayers() {
        List<Player> players = new ArrayList<>();
        int max = serverMaxPlayers();
        for (int i = 0; i < max; i++) {
            int ptr = (int) fnSvPlayerName.apply(i)[0];
            if (ptr != 0) {
                players.add(new Player(memory.readCString(ptr), (int) fnSvPlayerFrags.apply(i)[0]));
            }
        }
        return players;
    }

    /**
     * The server's game as text, for the gateway (engine/sv_report.c has the format): the level, the
     * players, monsters near them, and the deaths since the last call, which this takes. "" while no
     * level runs.
     */
    public String serverReport() {
        return memory.readCString((int) fnSvReport.apply()[0]);
    }

    /** A client: true while connected to a server, false when disconnected or playing a demo. */
    public boolean clientConnected() {
        return fnClConnected.apply()[0] != 0;
    }

    public int cdSerial() {
        return (int) fnCdSerial.apply()[0];
    }

    /** CD music track (1-99), or 0 when no music plays. */
    public int cdTrack() {
        return (int) fnCdState.apply()[0] & 255;
    }

    public boolean cdLooping() {
        return ((int) fnCdState.apply()[0] & 256) != 0;
    }

    public boolean cdPaused() {
        return ((int) fnCdState.apply()[0] & 512) != 0;
    }

    /** CD music volume (bgmvolume, the options menu's setting) as 0-100. */
    public int cdVolume() {
        return (int) fnCdVolume.apply()[0];
    }

    /** Output sample rate of the engine's mixer in Hz (stereo, 16-bit), or 0 when sound is off. */
    public int audioRate() {
        return audioRate;
    }

    /**
     * The mixed sound "played" since the last call, as interleaved stereo 16-bit little-endian
     * samples, or null when there is none. Call after {@link #frame()}: the mixer paints ahead of
     * the play position, so everything up to it is final. If more than half the ring buffer went
     * unread, the oldest part is skipped.
     */
    public byte[] readAudio() {
        if (audioRate == 0) {
            return null;
        }
        int played = (int) fnAudioPlayed.apply()[0];
        if (audioRead < 0) {
            audioRead = played;   // start from now
            return null;
        }
        if (played - audioRead > audioRingFrames / 2) {
            audioRead = played - audioRingFrames / 2;
        }
        int frames = played - audioRead;
        if (frames <= 0) {
            return null;
        }
        byte[] out = new byte[frames * 4];
        int start = audioRead & (audioRingFrames - 1);
        int first = Math.min(frames, audioRingFrames - start);
        System.arraycopy(memory.readBytes(audioRingPtr + start * 4, first * 4), 0, out, 0, first * 4);
        if (first < frames) {
            System.arraycopy(memory.readBytes(audioRingPtr, (frames - first) * 4), 0, out, first * 4, (frames - first) * 4);
        }
        audioRead = played;
        return out;
    }

    /**
     * Runs one host frame with real elapsed time. Returns the engine's frame counter, which only
     * advances when a frame was actually run and rendered (outside a timedemo the engine caps
     * itself at 72 frames per second).
     */
    public int frame() {
        return (int) fnFrame.apply()[0];
    }

    /** True while a {@code timedemo} is playing. */
    public boolean timedemoRunning() {
        return fnTimedemo.apply()[0] != 0;
    }

    /** Key event with a Quake key code (keys.h: ASCII for printable keys, K_* for the rest). */
    public void key(int quakeKey, boolean down) {
        fnKey.apply(quakeKey, down ? 1 : 0);
    }

    /**
     * Mouse movement in pixels, added up until the engine's next frame and applied as in
     * WinQuake's in_win.c (sensitivity, m_yaw, m_pitch, +mlook, lookstrafe, m_filter).
     * Buttons and the wheel are keys: K_MOUSE1..3 (200..202), K_MWHEELUP/DOWN (239/240).
     */
    public void mouse(int dx, int dy) {
        fnMouse.apply(dx, dy);
    }

    /** Appends console text; a command runs on the next frame. A newline is added if missing. */
    public void command(String text) {
        String line = text.endsWith("\n") ? text : text + "\n";
        byte[] bytes = (line + "\0").getBytes(StandardCharsets.ISO_8859_1);
        int ptr = (int) fnAlloc.apply(bytes.length)[0];
        try {
            memory.write(ptr, bytes);
            fnCmd.apply(ptr);
        } finally {
            fnFree.apply(ptr);
        }
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Copies the 8-bit framebuffer ({@code width*height} palette indexes, no padding) into {@code dst}. */
    public void readFramebuffer(byte[] dst) {
        if (rowBytes == width) {
            System.arraycopy(memory.readBytes(framebufferPtr, width * height), 0, dst, 0, width * height);
        } else {
            for (int y = 0; y < height; y++) {
                System.arraycopy(memory.readBytes(framebufferPtr + y * rowBytes, width), 0, dst, y * width, width);
            }
        }
    }

    /** The current palette, 256 RGB triplets (changes with damage and item flashes). */
    public byte[] palette() {
        return memory.readBytes(palettePtr, 768);
    }

    /** Size of this engine's linear memory in bytes. */
    public long memoryBytes() {
        return memory.pages() * 65536L;
    }

    /**
     * Shuts the engine down as "quit" does (Host_Shutdown), which writes config.cfg. Call before
     * {@link #close()} when ending a game that is still running; harmless after a quit.
     */
    public void shutdown() {
        instance.export("qk_shutdown").apply();
    }

    @Override
    public void close() {
        netHost.close();
        wasi.close();
    }

    /** This engine's network address, e.g. "10.0.0.3" (others connect to it there). */
    public String netAddress() {
        return netHost.addressString();
    }

    /** The "quake_net" imports of engine/net_headless.c, bound to this engine's place on the network. */
    private static HostFunction[] netFunctions(NetHub.Host host) {
        return new HostFunction[] {
            new HostFunction("quake_net", "myaddr", sig(0, true), (inst, a) -> new long[] {host.address()}),
            new HostFunction("quake_net", "open", sig(1, true), (inst, a) -> new long[] {host.open((int) a[0])}),
            new HostFunction("quake_net", "close", sig(1, false), (inst, a) -> {
                host.closeSocket((int) a[0]);
                return null;
            }),
            new HostFunction("quake_net", "port", sig(1, true), (inst, a) -> new long[] {host.port((int) a[0])}),
            new HostFunction("quake_net", "send", sig(5, true),
                    (inst, a) -> {
                        byte[] data = inst.memory().readBytes((int) a[3], (int) a[4]);
                        return new long[] {host.send((int) a[0], (int) a[1], (int) a[2], data)};
                    }),
            new HostFunction("quake_net", "recv", sig(4, true),
                    (inst, a) -> {
                        NetHub.Packet p = host.recv((int) a[0]);
                        if (p == null) {
                            return new long[] {0};
                        }
                        int n = Math.min(p.data.length, (int) a[2]);   // longer packets are cut short, as recvfrom does
                        Memory m = inst.memory();
                        m.write((int) a[1], p.data, 0, n);
                        m.writeI32((int) a[3], p.fromAddr);
                        m.writeI32((int) a[3] + 4, p.fromPort);
                        return new long[] {n};
                    }),
            new HostFunction("quake_net", "pending", sig(1, true), (inst, a) -> new long[] {host.pending((int) a[0])}),
        };
    }

    /** A function type of 32-bit ints: that many parameters, and one result or none. */
    private static FunctionType sig(int params, boolean result) {
        ValType[] p = new ValType[params];
        Arrays.fill(p, ValType.I32);
        return FunctionType.of(p, result ? new ValType[] {ValType.I32} : new ValType[0]);
    }
}
