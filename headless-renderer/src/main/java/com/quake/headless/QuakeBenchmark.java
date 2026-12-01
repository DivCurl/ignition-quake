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

import com.dylibso.chicory.wasi.WasiExitException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Render benchmark: runs {@code timedemo} in one or more engines in parallel (one thread each),
 * reports milliseconds per frame, and saves sample frames as PNG. See docs/building.md.
 *
 * <pre>
 * java -cp "target/classes;target/lib/*" com.quake.headless.QuakeBenchmark [options] [-- engine args]
 *   --basedir PATH     folder holding id1/ (default ../assets/quake-data)
 *   --wasm PATH        engine module (default: quake.wasm on the classpath)
 *   --size WxH         render size (default 640x480)
 *   --interpreter      use Chicory's interpreter instead of compiling to JVM bytecode
 *   --instances N      engines run in parallel (default 1)
 *   --timedemo NAME    demo to play (default demo1)
 *   --repeat N         timedemo passes; the first warms up the JIT (default 3)
 *   --png LIST         frame numbers to save as PNG in each pass (default 300; "" for none)
 *   --out DIR          PNG folder (default target/frames)
 *   --mem MB           engine hunk size (default 16)
 * </pre>
 */
public final class QuakeBenchmark {

    private Path basedir = Path.of("../assets/quake-data");
    private Path wasm;
    private int width = 640, height = 480;
    private boolean compile = true;
    private int instances = 1;
    private String timedemo = "demo1";
    private int repeat = 3;
    private final Set<Integer> png = new HashSet<>(List.of(300));
    private Path out = Path.of("target/frames");
    private int memoryMb = 16;
    private final List<String> engineArgs = new ArrayList<>();

    private static final int MAX_FRAMES = 20000;

    public static void main(String[] args) throws Exception {
        QuakeBenchmark b = new QuakeBenchmark();
        b.parse(args);
        b.run();
    }

    private void run() throws Exception {
        System.out.printf(Locale.ROOT, "java %s (%s), %d cores, max heap %d MB%n",
                System.getProperty("java.version"), System.getProperty("os.name"),
                Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory() >> 20);

        long t0 = System.nanoTime();
        QuakeEngine.Program program = wasm != null
                ? QuakeEngine.Program.fromFile(wasm, compile)
                : QuakeEngine.Program.fromClasspath(compile);
        System.out.printf(Locale.ROOT, "load and %s: %.0f ms (once per JVM, shared by all engines)%n",
                compile ? "compile to bytecode" : "set up interpreter", ms(System.nanoTime() - t0));

        Files.createDirectories(out);
        List<Result> results = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < instances; i++) {
            Result r = new Result(i);
            results.add(r);
            Thread t = new Thread(() -> runEngine(program, r), "quake-" + i);
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join();
        }

        System.gc();
        Runtime rt = Runtime.getRuntime();
        System.out.printf(Locale.ROOT, "%nJVM heap used after the run: %d MB%n", (rt.totalMemory() - rt.freeMemory()) >> 20);
        for (Result r : results) {
            r.print();
        }
    }

    private final class Result {
        final int id;
        double startMs;
        long memoryBytes;
        final List<double[]> passes = new ArrayList<>();
        Throwable error;

        Result(int id) {
            this.id = id;
        }

        void print() {
            System.out.printf(Locale.ROOT, "%n== engine %d: %dx%d, %s%n", id, width, height,
                    compile ? "compiled to JVM bytecode" : "interpreter");
            if (error != null) {
                System.out.println("   FAILED: " + error);
            }
            System.out.printf(Locale.ROOT, "   start %.0f ms, memory %d MB%n", startMs, memoryBytes >> 20);
            for (int p = 0; p < passes.size(); p++) {
                double[] s = passes.get(p).clone();
                if (s.length == 0) {
                    continue;
                }
                Arrays.sort(s);
                double mean = Arrays.stream(s).sum() / s.length;
                System.out.printf(Locale.ROOT,
                        "   pass %d%s: %d frames, mean %.2f ms (%.1f fps), p50 %.2f, p95 %.2f, p99 %.2f, max %.2f ms%n",
                        p + 1, p == 0 && passes.size() > 1 ? " (warm-up)" : "", s.length, mean, 1000.0 / mean,
                        pct(s, 50), pct(s, 95), pct(s, 99), s[s.length - 1]);
            }
        }
    }

    private void runEngine(QuakeEngine.Program program, Result r) {
        String tag = "[q" + r.id + "] ";
        QuakeEngine.Config cfg = new QuakeEngine.Config();
        cfg.basedir = basedir;
        cfg.width = width;
        cfg.height = height;
        cfg.memoryMb = memoryMb;
        cfg.args.add("+timedemo");
        cfg.args.add(timedemo);
        cfg.args.addAll(engineArgs);
        cfg.stdout = new LinePrefixStream(System.out, tag);
        cfg.stderr = new LinePrefixStream(System.err, tag);

        long t0 = System.nanoTime();
        try (QuakeEngine engine = new QuakeEngine(program, cfg)) {
            r.startMs = ms(System.nanoTime() - t0);
            byte[] frame = new byte[engine.width() * engine.height()];
            for (int p = 0; p < repeat; p++) {
                if (p > 0) {
                    engine.command("timedemo " + timedemo);
                }
                double[] times = new double[MAX_FRAMES];
                int n = 0;
                boolean started = false;
                int last = engine.frame();
                try {
                    while (n < MAX_FRAMES) {
                        long s = System.nanoTime();
                        int count = engine.frame();
                        long e = System.nanoTime();
                        if (count == last) {
                            continue; // no frame run (72 fps cap outside a timedemo)
                        }
                        last = count;
                        if (engine.timedemoRunning()) {
                            started = true;
                        } else if (started) {
                            break; // timedemo finished
                        } else {
                            continue;
                        }
                        times[n++] = ms(e - s);
                        if (png.contains(n)) {
                            engine.readFramebuffer(frame);
                            writePng(frame, engine.palette(), engine.width(), engine.height(),
                                    out.resolve(String.format(Locale.ROOT, "q%d-%dx%d-pass%d-f%04d.png",
                                            r.id, width, height, p + 1, n)));
                        }
                    }
                } finally {
                    r.passes.add(Arrays.copyOf(times, n));
                    r.memoryBytes = engine.memoryBytes();
                }
            }
        } catch (WasiExitException e) {
            r.error = new RuntimeException("engine exited with code " + e.exitCode());
        } catch (Throwable t) {
            r.error = t;
            t.printStackTrace();
        }
    }

    static void writePng(byte[] pixels, byte[] palette, int w, int h, Path file) throws IOException {
        byte[] rr = new byte[256], gg = new byte[256], bb = new byte[256];
        for (int i = 0; i < 256; i++) {
            rr[i] = palette[i * 3];
            gg[i] = palette[i * 3 + 1];
            bb[i] = palette[i * 3 + 2];
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, new IndexColorModel(8, 256, rr, gg, bb));
        System.arraycopy(pixels, 0, ((DataBufferByte) img.getRaster().getDataBuffer()).getData(), 0, w * h);
        ImageIO.write(img, "png", file.toFile());
    }

    private static double ms(long ns) {
        return ns / 1_000_000.0;
    }

    private static double pct(double[] sorted, int p) {
        int i = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
    }

    private void parse(String[] args) {
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--basedir": basedir = Path.of(args[++i]); break;
                case "--wasm": wasm = Path.of(args[++i]); break;
                case "--size": {
                    String[] wh = args[++i].toLowerCase(Locale.ROOT).split("x");
                    width = Integer.parseInt(wh[0]);
                    height = Integer.parseInt(wh[1]);
                    break;
                }
                case "--interpreter": compile = false; break;
                case "--instances": instances = Integer.parseInt(args[++i]); break;
                case "--timedemo": timedemo = args[++i]; break;
                case "--repeat": repeat = Integer.parseInt(args[++i]); break;
                case "--png":
                    png.clear();
                    for (String s : args[++i].split(",")) {
                        if (!s.isBlank()) {
                            png.add(Integer.parseInt(s.trim()));
                        }
                    }
                    break;
                case "--out": out = Path.of(args[++i]); break;
                case "--mem": memoryMb = Integer.parseInt(args[++i]); break;
                case "--":
                    engineArgs.addAll(Arrays.asList(args).subList(i + 1, args.length));
                    i = args.length;
                    break;
                default:
                    throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
    }

    /** Prefixes each output line so parallel engines can be told apart. */
    static final class LinePrefixStream extends OutputStream {
        private final PrintStream target;
        private final String prefix;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        LinePrefixStream(PrintStream target, String prefix) {
            this.target = target;
            this.prefix = prefix;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                flushLine();
            } else {
                line.write(b);
            }
        }

        private void flushLine() {
            byte[] bytes = line.toByteArray();
            StringBuilder sb = new StringBuilder(bytes.length);
            for (byte value : bytes) {
                char ch = (char) (value & 0x7f); // Quake marks "red" console text with the high bit
                sb.append(ch < 32 && ch != '\t' ? '.' : ch);
            }
            target.println(prefix + sb);
            line.reset();
        }

        @Override
        public synchronized void flush() {
            if (line.size() > 0) {
                flushLine();
            }
            target.flush();
        }
    }
}
