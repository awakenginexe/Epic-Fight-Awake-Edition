// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraftforge.fml.ModList;
import yesman.epicfight.client.renderer.EpicFightRenderTypes;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Fast path for Oculus 1.8.0's {@code GraphTranslucencyRenderOrderManager}.
 * Solves empty, single-node, zero-edge, and small acyclic render-type graphs with scratch arrays,
 * matching {@code Digraphs.toposort(graph, false)} exactly (including reverse insertion order on zero edges).
 * Any cycle or unverified graph delegates unmodified to Oculus's {@code FeedbackArcSetProvider}.
 */
public final class OculusOrderFastPath {
    private static final String MANAGER_NAME = "net.irisshaders.batchedentityrendering.impl.ordering.GraphTranslucencyRenderOrderManager";
    private static final String DIGRAPH_NAME = "de.odysseus.ithaka.digraph.MapDigraph";
    private static final String TRANSPARENCY_TYPE_NAME = "net.irisshaders.batchedentityrendering.impl.TransparencyType";
    static final int MAX_FAST_VERTICES = 256;
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);
    private static boolean disabled, logged;

    private static final class Support {
        static final Handles HANDLES = bind();
    }

    private record Handles(Class<?> managerClass, Class<?> digraphClass, int expectedTypes,
                           MethodHandle vertexMap, MethodHandle edgeCountGet, MethodHandle edgeCountSet) {}

    private OculusOrderFastPath() {}

    // Epic Fight memoizes a triangle copy of the sheet without Oculus's decal classification.
    // Restore it before batching, independently of the optional graph solver.
    static void restoreTrimPhase() {
        if (!TranslucentBatch.version(ModList.get(), "oculus", "1.8.0")) return;
        try {
            Class<?> holder = Class.forName("net.irisshaders.batchedentityrendering.impl.BlendingStateHolder");
            RenderType sheet = Sheets.armorTrimsSheet();
            if (copyTrimPhase(holder, sheet, EpicFightRenderTypes.getTriangulated(sheet))) {
                AwakeConfig.LOGGER.info("Restored Oculus opaque decal order for Epic Fight armor trims");
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            AwakeConfig.LOGGER.warn("Keeping upstream armor trim order", unavailable);
        }
    }

    static boolean copyTrimPhase(Class<?> holder, Object sheet, Object triangles) throws ReflectiveOperationException {
        if (!holder.isInstance(sheet) || !holder.isInstance(triangles)) return false;
        var getter = holder.getMethod("getTransparencyType");
        if (!(getter.invoke(sheet) instanceof Enum<?> source) || !source.name().equals("OPAQUE_DECAL")
                || !(getter.invoke(triangles) instanceof Enum<?> target) || !target.name().equals("OPAQUE")) return false;
        holder.getMethod("setTransparencyType", getter.getReturnType()).invoke(triangles, source);
        return true;
    }

    public static List<RenderType> tryGetRenderOrder(Class<?> owner, EnumMap<?, ?> types) {
        if (disabled || types == null) return null;
        Handles handles = Support.HANDLES;
        if (handles == null || owner != handles.managerClass) return null;
        Scratch scratch = SCRATCH.get();
        if (scratch.active) return null;
        scratch.active = true;
        int graphCount = 0;
        try {
            int totalVertices = 0;
            for (Object graph : types.values()) {
                if (graph == null || graph.getClass() != handles.digraphClass) return null;
                Map<?, ?> vertexMap = (Map<?, ?>) handles.vertexMap.invokeExact(graph);
                int edgeCount = (int) handles.edgeCountGet.invokeExact(graph);
                scratch.ensureGraphs(graphCount + 1);
                scratch.maps[graphCount] = vertexMap;
                scratch.edgeCounts[graphCount] = edgeCount;
                graphCount++;
                totalVertices += vertexMap.size();
            }
            ArrayList<RenderType> out = new ArrayList<>(totalVertices);
            if (totalVertices == 0) return out;
            for (int i = 0; i < graphCount; i++) {
                if (!scratch.appendAcyclic(scratch.maps[i], scratch.edgeCounts[i], out)) {
                    return null;
                }
            }
            if (!logged) {
                logged = true;
                AwakeConfig.LOGGER.info("Using verified Oculus render-order fast path for acyclic translucency graphs");
            }
            return out;
        } catch (Throwable failure) {
            disabled = true;
            AwakeConfig.LOGGER.warn("Oculus render-order fast path unavailable, retaining upstream graph solver", failure);
            return null;
        } finally {
            Arrays.fill(scratch.maps, 0, graphCount, null);
            scratch.active = false;
        }
    }

    public static boolean tryReset(Class<?> owner, EnumMap<?, ?> types) {
        if (disabled || types == null) return false;
        Handles handles = Support.HANDLES;
        if (handles == null || owner != handles.managerClass || types.size() != handles.expectedTypes) return false;
        try {
            for (Object graph : types.values()) {
                if (graph == null || graph.getClass() != handles.digraphClass) return false;
            }
            for (Object graph : types.values()) {
                Map<?, ?> vertexMap = (Map<?, ?>) handles.vertexMap.invokeExact(graph);
                if (!vertexMap.isEmpty()) vertexMap.clear();
                handles.edgeCountSet.invokeExact(graph, 0);
            }
            return true;
        } catch (Throwable failure) {
            disabled = true;
            AwakeConfig.LOGGER.warn("Oculus render-order reset fast path failed, retaining upstream reset", failure);
            return false;
        }
    }

    public static boolean tryResetType(Class<?> owner, EnumMap<?, ?> types, Object type) {
        if (disabled || types == null || type == null) return false;
        Handles handles = Support.HANDLES;
        if (handles == null || owner != handles.managerClass) return false;
        try {
            Object graph = types.get(type);
            if (graph == null || graph.getClass() != handles.digraphClass) return false;
            Map<?, ?> vertexMap = (Map<?, ?>) handles.vertexMap.invokeExact(graph);
            if (!vertexMap.isEmpty()) vertexMap.clear();
            handles.edgeCountSet.invokeExact(graph, 0);
            return true;
        } catch (Throwable failure) {
            disabled = true;
            AwakeConfig.LOGGER.warn("Oculus render-order resetType fast path failed, retaining upstream reset", failure);
            return false;
        }
    }

    /** Package-private entry point for differential fuzzing against reference {@code Digraphs.toposort(g, false)}. */
    static <V> List<V> orderAcyclic(List<Map<V, Object2IntMap<V>>> graphs, int[] edgeCounts) {
        int total = 0;
        for (Map<V, Object2IntMap<V>> map : graphs) total += map.size();
        ArrayList<V> out = new ArrayList<>(total);
        if (total == 0) return out;
        Scratch scratch = SCRATCH.get();
        if (scratch.active) return null;
        scratch.active = true;
        try {
            for (int i = 0; i < graphs.size(); i++) {
                if (!scratch.appendAcyclic(graphs.get(i), edgeCounts[i], out)) return null;
            }
            return out;
        } finally {
            scratch.active = false;
        }
    }

    private static Handles bind() {
        try {
            ModList mods = ModList.get();
            if (mods == null || !TranslucentBatch.version(mods, "oculus", "1.8.0")) return null;
            ClassLoader loader = OculusOrderFastPath.class.getClassLoader();
            Class<?> manager = Class.forName(MANAGER_NAME, false, loader);
            Class<?> digraph = Class.forName(DIGRAPH_NAME, false, loader);
            Class<?> transparency = Class.forName(TRANSPARENCY_TYPE_NAME, false, loader);
            Object[] constants = transparency.getEnumConstants();
            if (constants == null || constants.length == 0
                    || !StockRenderTypes.stockHooks(manager) || !StockRenderTypes.stockHooks(digraph)) {
                AwakeConfig.LOGGER.info("Keeping upstream Oculus render-order manager for unexpected hooks");
                return null;
            }
            Field vertexMapField = digraph.getDeclaredField("vertexMap");
            Field edgeCountField = digraph.getDeclaredField("edgeCount");
            if (vertexMapField.getType() != Map.class || edgeCountField.getType() != int.class
                    || !vertexMapField.trySetAccessible() || !edgeCountField.trySetAccessible()) {
                return null;
            }
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            MethodHandle vertexMap = lookup.unreflectGetter(vertexMapField)
                    .asType(MethodType.methodType(Map.class, Object.class));
            MethodHandle edgeGet = lookup.unreflectGetter(edgeCountField)
                    .asType(MethodType.methodType(int.class, Object.class));
            MethodHandle edgeSet = lookup.unreflectSetter(edgeCountField)
                    .asType(MethodType.methodType(void.class, Object.class, int.class));
            return new Handles(manager, digraph, constants.length, vertexMap, edgeGet, edgeSet);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            AwakeConfig.LOGGER.warn("Oculus render-order fast path check unavailable", failure);
            return null;
        }
    }

    private static final class Scratch {
        Map<?, ?>[] maps = new Map<?, ?>[8];
        int[] edgeCounts = new int[8];
        Object[] nodes = new Object[32];
        Object2IntMap<?>[] adj = new Object2IntMap<?>[32];
        byte[] state = new byte[32];
        int[] postOrder = new int[32];
        final Object2IntOpenHashMap<Object> idMap = new Object2IntOpenHashMap<>(32);
        int postCount;
        boolean active;

        Scratch() {
            idMap.defaultReturnValue(-1);
        }

        void ensureGraphs(int count) {
            if (maps.length < count) {
                int cap = Math.max(count, maps.length * 2);
                maps = Arrays.copyOf(maps, cap);
                edgeCounts = Arrays.copyOf(edgeCounts, cap);
            }
        }

        void ensureNodes(int count) {
            if (nodes.length < count) {
                int cap = Math.max(count, nodes.length * 2);
                nodes = new Object[cap];
                adj = new Object2IntMap<?>[cap];
                state = new byte[cap];
                postOrder = new int[cap];
            }
        }

        @SuppressWarnings("unchecked")
        <V> boolean appendAcyclic(Map<?, ?> vertexMap, int edgeCount, List<V> out) {
            int n = vertexMap.size();
            if (n == 0) return true;
            if (edgeCount == 0) {
                if (n == 1) {
                    out.add((V) vertexMap.keySet().iterator().next());
                    return true;
                }
                ensureNodes(n);
                int idx = 0;
                try {
                    for (Object v : vertexMap.keySet()) nodes[idx++] = v;
                    for (int i = idx - 1; i >= 0; i--) out.add((V) nodes[i]);
                    return true;
                } finally {
                    Arrays.fill(nodes, 0, idx, null);
                }
            }
            if (n > MAX_FAST_VERTICES) return false;
            ensureNodes(n);
            int idx = 0;
            try {
                for (Map.Entry<?, ?> entry : vertexMap.entrySet()) {
                    Object vertex = entry.getKey();
                    Object edges = entry.getValue();
                    if (edges != null && !(edges instanceof Object2IntMap<?>)) return false;
                    nodes[idx] = vertex;
                    adj[idx] = (Object2IntMap<?>) edges;
                    idMap.put(vertex, idx);
                    idx++;
                }
                Arrays.fill(state, 0, idx, (byte) 0);
                postCount = 0;
                for (int i = 0; i < idx; i++) {
                    if (state[i] == 0 && !dfs(i)) return false;
                }
                for (int i = postCount - 1; i >= 0; i--) {
                    out.add((V) nodes[postOrder[i]]);
                }
                return true;
            } finally {
                idMap.clear();
                Arrays.fill(nodes, 0, idx, null);
                Arrays.fill(adj, 0, idx, null);
            }
        }

        private boolean dfs(int u) {
            state[u] = 1;
            Object2IntMap<?> out = adj[u];
            if (out != null && !out.isEmpty()) {
                for (Object target : out.keySet()) {
                    int v = idMap.getInt(target);
                    if (v < 0) continue;
                    byte s = state[v];
                    if (s == 1) return false;
                    if (s == 0 && !dfs(v)) return false;
                }
            }
            state[u] = 2;
            postOrder[postCount++] = u;
            return true;
        }
    }
}
