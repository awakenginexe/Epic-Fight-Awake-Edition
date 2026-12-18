// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.util.Annotations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OculusOrderFastPathTest {
    enum Phase { OPAQUE, OPAQUE_DECAL, GENERAL_TRANSPARENT }

    static class Sheet {
        Phase phase;
        Sheet(Phase phase) { this.phase = phase; }
        public Phase getTransparencyType() { return phase; }
        public void setTransparencyType(Phase phase) { this.phase = phase; }
    }

    @Test
    void onlyOpaqueTrianglesInheritTheSheetsDecalPhase() throws ReflectiveOperationException {
        Sheet sheet = new Sheet(Phase.OPAQUE_DECAL);
        Sheet triangles = new Sheet(Phase.OPAQUE);
        OculusOrderFastPath.copyTrimPhase(Sheet.class, sheet, triangles);
        assertEquals(Phase.OPAQUE_DECAL, triangles.phase);
        triangles.phase = Phase.GENERAL_TRANSPARENT;
        OculusOrderFastPath.copyTrimPhase(Sheet.class, sheet, triangles);
        assertEquals(Phase.GENERAL_TRANSPARENT, triangles.phase);
        triangles.phase = Phase.OPAQUE;
        OculusOrderFastPath.copyTrimPhase(Sheet.class, new Sheet(Phase.GENERAL_TRANSPARENT), triangles);
        assertEquals(Phase.OPAQUE, triangles.phase);
        OculusOrderFastPath.copyTrimPhase(Sheet.class, sheet, new Object());
    }

    @Test
    void matchesReferenceDigraphToposortAndCycleRejectionAcrossTenThousandGraphs() {
        Random random = new Random(0x0C0105);
        for (int trial = 0; trial < 10_000; trial++) {
            int graphCount = 1 + (trial % 4);
            List<Map<String, Object2IntMap<String>>> graphs = new ArrayList<>(graphCount);
            int[] edgeCounts = new int[graphCount];
            boolean anyCycle = false;

            for (int g = 0; g < graphCount; g++) {
                Map<String, Object2IntMap<String>> map = new LinkedHashMap<>();
                int n;
                if (trial < 100) {
                    n = trial % 5;
                } else {
                    n = random.nextInt(14);
                }
                List<String> nodes = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String name = "g" + g + "_v" + i;
                    nodes.add(name);
                    map.put(name, Object2IntMaps.emptyMap());
                }
                int mode = (trial + g) % 6;
                int edges = 0;
                if (mode == 0 || n == 0) {
                    // 0-edge graph: verify exact reverse insertion order
                } else if (mode == 1) {
                    // Chain
                    for (int i = 0; i < n - 1; i++) edges += addEdge(map, nodes.get(i), nodes.get(i + 1));
                } else if (mode == 2 && n >= 4) {
                    // Diamond DAG
                    edges += addEdge(map, nodes.get(0), nodes.get(1));
                    edges += addEdge(map, nodes.get(0), nodes.get(2));
                    edges += addEdge(map, nodes.get(1), nodes.get(3));
                    edges += addEdge(map, nodes.get(2), nodes.get(3));
                } else if (mode == 3 || mode == 4) {
                    // Random DAG (respecting a random permutation)
                    int[] perm = new int[n];
                    for (int i = 0; i < n; i++) perm[i] = i;
                    for (int i = n - 1; i > 0; i--) {
                        int j = random.nextInt(i + 1);
                        int tmp = perm[i]; perm[i] = perm[j]; perm[j] = tmp;
                    }
                    int attempts = random.nextInt(n * 2 + 1);
                    for (int e = 0; e < attempts; e++) {
                        int a = random.nextInt(n), b = random.nextInt(n);
                        if (a == b) continue;
                        int u = Math.min(a, b), v = Math.max(a, b);
                        edges += addEdge(map, nodes.get(perm[u]), nodes.get(perm[v]));
                    }
                } else {
                    // Unrestricted random graph (may contain self-loops, 2-cycles, or longer cycles)
                    int attempts = 1 + random.nextInt(n * 2 + 1);
                    for (int e = 0; e < attempts; e++) {
                        int u = random.nextInt(n), v = random.nextInt(n);
                        edges += addEdge(map, nodes.get(u), nodes.get(v));
                    }
                }
                edgeCounts[g] = edges;
                graphs.add(map);
                if (hasCycleOracle(map)) anyCycle = true;
            }

            List<String> actual = OculusOrderFastPath.orderAcyclic(graphs, edgeCounts);
            if (anyCycle) {
                assertNull(actual, "Cyclic graph must fall back to upstream FAS on trial " + trial);
            } else {
                List<String> expected = new ArrayList<>();
                for (var map : graphs) expected.addAll(toposortOracle(map));
                assertEquals(expected, actual, "Mismatch on trial " + trial);
            }
        }
    }

    @Test
    void zeroEdgeGraphEmitsExactReverseInsertionOrderAndSelfLoopFallsBack() {
        Map<String, Object2IntMap<String>> zeroEdges = new LinkedHashMap<>();
        zeroEdges.put("first", Object2IntMaps.emptyMap());
        zeroEdges.put("second", Object2IntMaps.emptyMap());
        zeroEdges.put("third", Object2IntMaps.emptyMap());
        assertEquals(List.of("third", "second", "first"),
                OculusOrderFastPath.orderAcyclic(List.of(zeroEdges), new int[]{0}));

        Map<String, Object2IntMap<String>> selfLoop = new LinkedHashMap<>();
        selfLoop.put("only", Object2IntMaps.emptyMap());
        int edges = addEdge(selfLoop, "only", "only");
        assertNull(OculusOrderFastPath.orderAcyclic(List.of(selfLoop), new int[]{edges}));
    }

    @Test
    void oculusOrderMixinCoversGetRenderOrderResetAndResetType() throws Exception {
        ClassNode mixin = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.client.OculusOrderMixin").accept(mixin, ClassReader.SKIP_CODE);
        assertNotNull(Annotations.getInvisible(mixin, Pseudo.class));

        Set<String> methods = new HashSet<>();
        for (var m : mixin.methods) {
            var inject = Annotations.getVisible(m, Inject.class);
            if (inject != null) {
                assertEquals(0, (int) Annotations.getValue(inject, "require", -1));
                List<String> targets = Annotations.getValue(inject, "method");
                if (targets != null) methods.addAll(targets);
            }
        }
        assertTrue(methods.contains("getRenderOrder()Ljava/util/List;"));
        assertTrue(methods.contains("reset()V"));
        assertTrue(methods.contains("resetType(Lnet/irisshaders/batchedentityrendering/impl/TransparencyType;)V"));
    }

    private static int addEdge(Map<String, Object2IntMap<String>> map, String u, String v) {
        Object2IntMap<String> out = map.get(u);
        if (out == Object2IntMaps.<String>emptyMap()) {
            out = new Object2IntLinkedOpenHashMap<>();
            out.defaultReturnValue(Integer.MIN_VALUE);
            map.put(u, out);
        }
        int prev = out.getInt(v);
        out.put(v, prev == Integer.MIN_VALUE ? 1 : prev + 1);
        return prev == Integer.MIN_VALUE ? 1 : 0;
    }

    private static List<String> toposortOracle(Map<String, Object2IntMap<String>> graph) {
        List<String> list = new ArrayList<>();
        Set<String> visited = new HashSet<>(graph.size());
        for (String v : graph.keySet()) {
            if (!visited.contains(v)) dfsOracle(graph, v, visited, list);
        }
        Collections.reverse(list);
        return list;
    }

    private static void dfsOracle(Map<String, Object2IntMap<String>> graph, String v, Set<String> visited, List<String> out) {
        if (visited.add(v)) {
            for (String target : graph.get(v).keySet()) {
                dfsOracle(graph, target, visited, out);
            }
            out.add(v);
        }
    }

    private static boolean hasCycleOracle(Map<String, Object2IntMap<String>> graph) {
        Set<String> visiting = new HashSet<>();
        Set<String> done = new HashSet<>();
        for (String v : graph.keySet()) {
            if (!done.contains(v) && cycleDfs(graph, v, visiting, done)) return true;
        }
        return false;
    }

    private static boolean cycleDfs(Map<String, Object2IntMap<String>> graph, String u, Set<String> visiting, Set<String> done) {
        visiting.add(u);
        for (String v : graph.get(u).keySet()) {
            if (visiting.contains(v)) return true;
            if (!done.contains(v) && cycleDfs(graph, v, visiting, done)) return true;
        }
        visiting.remove(u);
        done.add(u);
        return false;
    }
}
