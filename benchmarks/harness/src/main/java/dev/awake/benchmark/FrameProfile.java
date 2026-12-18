// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import jdk.jfr.Event;
import jdk.jfr.Name;

/** Partition the interval between consecutive probe timestamps on the render thread. */
public enum FrameProfile {
    OTHER, TICK, ENTITIES, LIVING, RENDER, LEVEL, ACTOR, VISIBILITY, NAME, PARTICLES, DISPLAY,
    EPIC, MODEL, ORIGINAL, ARMOR, HELD, FLUSH, COLLECT, ORDER, SEGMENT, UPLOAD, DRAW,
    POSE, SKIN, PACK, SORT, LAYERS, PREPARE;

    public static final boolean ENABLED = Boolean.getBoolean("awakebench.frameProfile");
    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static final FrameProfile[] STACK = new FrameProfile[64];
    private static final long[] COUNTERS = new long[2 + values().length * 3];
    private static final List<long[]> ROWS = new ArrayList<>();
    private static Thread owner;
    private static int depth, untilSample;
    private static long last, cpu;

    @Name("awakebench.WeaponQuery")
    static class Query extends Event {}

    public static void weapon() {
        if (Thread.currentThread() != owner || depth < 0) return;
        COUNTERS[4 + 3 * STACK[depth].ordinal()]++;
        if (--untilSample <= 0) {
            new Query().commit();
            untilSample = 16381;
        }
    }

    public void enter() {
        if (Thread.currentThread() == owner) enterAt(System.nanoTime());
    }

    public void leave() {
        if (Thread.currentThread() == owner) leaveAt(System.nanoTime());
    }

    private static void charge(long now) {
        COUNTERS[2 + 3 * STACK[depth].ordinal()] += now - last;
        last = now;
    }

    void enterAt(long now) {
        if (depth < 0 || depth + 1 == STACK.length) {
            depth = -1;
            return;
        }
        charge(now);
        STACK[++depth] = this;
        COUNTERS[3 + 3 * ordinal()]++;
    }

    void leaveAt(long now) {
        if (depth <= 0 || STACK[depth] != this) {
            depth = -1;
            return;
        }
        charge(now);
        depth--;
    }

    static void frame(long now) {
        long current = CPU.isCurrentThreadCpuTimeSupported() && CPU.isThreadCpuTimeEnabled()
                ? CPU.getCurrentThreadCpuTime() : -1;
        if (owner != null) {
            if (depth == 0) charge(now);
            COUNTERS[0] = depth == 0 ? 1 : 0;
            COUNTERS[1] = current < 0 || cpu < 0 ? -1 : current - cpu;
            ROWS.add(COUNTERS.clone());
            java.util.Arrays.fill(COUNTERS, 0);
        }
        owner = Thread.currentThread();
        STACK[depth = 0] = OTHER;
        last = now;
        cpu = current;
    }

    static void write(Path dir) throws IOException {
        owner = null;
        try (var out = Files.newBufferedWriter(dir.resolve("profile.csv"))) {
            out.write("balanced,cpu_ns");
            for (var scope : values()) out.write("," + scope + "_ns," + scope + "_calls," + scope + "_queries");
            out.newLine();
            for (long[] row : ROWS) {
                out.write(Long.toString(row[0]));
                for (int i = 1; i < row.length; i++) out.write("," + row[i]);
                out.newLine();
            }
        }
        ROWS.clear();
    }
}
