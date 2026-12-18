// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.effects;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TrailStorageTest {
    @Test
    void retainsIndexedEdgesAndExpiryOrder() {
        List<Edge> original = new LinkedList<>();
        List<Edge> optimized = new ArrayList<>();
        for (int tick = 0; tick < 40; tick++) {
            original.add(new Edge(tick, tick % 5 + 1));
            optimized.add(new Edge(tick, tick % 5 + 1));
            original.removeIf(Edge::expired);
            optimized.removeIf(Edge::expired);
            assertEquals(original.size(), optimized.size());
            for (int i = 0; i < original.size(); i++) {
                assertEquals(original.get(i).id, optimized.get(i).id);
                assertEquals(original.get(i).lifetime, optimized.get(i).lifetime);
            }
        }
    }

    private static final class Edge {
        final int id;
        int lifetime;
        Edge(int id, int lifetime) { this.id = id; this.lifetime = lifetime; }
        boolean expired() { return --lifetime <= 0; }
    }
}
