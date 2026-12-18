// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.effects;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/** Run directly with Java 17; this models list operations, not GPU or full particle work. */
public final class TrailStorageBenchmark {
    private static volatile long sink;
    private static final int TICKS = 600;

    public static void main(String[] args) {
        Locale.setDefault(Locale.ROOT);
        System.out.println("edges,linked_ns_per_tick,array_ns_per_tick");
        for (int size : new int[] {32, 128, 512}) {
            for (int i = 0; i < 3; i++) { run(size, false); run(size, true); }
            long[] linked = new long[7], array = new long[7];
            for (int i = 0; i < linked.length; i++) {
                if ((i & 1) == 0) { linked[i] = run(size, false); array[i] = run(size, true); }
                else { array[i] = run(size, true); linked[i] = run(size, false); }
            }
            Arrays.sort(linked); Arrays.sort(array);
            System.out.printf("%d,%d,%d%n", size, linked[3] / TICKS, array[3] / TICKS);
        }
    }

    private static long run(int size, boolean indexed) {
        List<Edge> edges = indexed ? new ArrayList<>() : new LinkedList<>();
        for (int i = 0; i < size; i++) edges.add(new Edge(i, i + 1));
        long sum = 0, start = System.nanoTime();
        for (int tick = 0; tick < TICKS; tick++) {
            edges.removeIf(edge -> --edge.life <= 0);
            edges.add(new Edge(tick, size));
            // Two renders per tick; upstream gets adjacent edges in indexed order.
            for (int frame = 0; frame < 2; frame++) {
                for (int i = 0; i < edges.size() - 1; i++) sum += edges.get(i).id + edges.get(i + 1).id;
            }
        }
        long elapsed = System.nanoTime() - start;
        sink = sum;
        return elapsed;
    }

    private static final class Edge {
        final int id;
        int life;
        Edge(int id, int life) { this.id = id; this.life = life; }
    }
}
