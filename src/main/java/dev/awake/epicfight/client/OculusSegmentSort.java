// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.AwakeConfig;
import net.minecraftforge.fml.ModList;
import org.joml.Vector3f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.Arrays;
import java.util.Set;
import java.util.function.BiPredicate;

/** Oculus still owns segment finalization, index emission, upload and release. */
public final class OculusSegmentSort {
    private static final String SEGMENT = "net.irisshaders.batchedentityrendering.impl.SegmentedBufferBuilder";
    private static final String EPIC = "yesman.epicfight.mixin.client.MixinBufferBuilder";
    private static final String EPIC_IRIS = "yesman.epicfight.mixin.client.MixinBufferBuilderIris";
    private static final Set<String> OCULUS = Set.of(
            "net.irisshaders.iris.mixin.vertices.MixinBufferBuilder",
            "net.irisshaders.iris.mixin.vertices.block_rendering.MixinBufferBuilder_SeparateAo",
            "net.irisshaders.batchedentityrendering.mixin.MixinBufferBuilder",
            "net.irisshaders.batchedentityrendering.mixin.MixinBufferBuilder_SegmentRendering");
    private static boolean disabled, logged;

    private static final class IrisProbe {
        static final MethodHandle SHADERS = bindShaderState();
    }

    private static final class Support {
        static final boolean VERIFIED = verify();
    }

    private OculusSegmentSort() {}

    public static void sort(Class<?> owner, BufferBuilder builder, VertexSorting sorting) {
        if (sorting != VertexSorting.DISTANCE_TO_ORIGIN || !RenderSystem.isOnRenderThread()
                || !ComputePolicy.inWorldPass() || !(builder instanceof TriangleCenter.SortScope scope)
                || !BulkVertices.entityTriangles(builder)) {
            builder.setQuadSorting(sorting);
            return;
        }
        int count = BulkVertices.triangles(builder);
        if (count <= 0 || count > TriangleOrder.MAX_TRIANGLES || !owner.getName().equals(SEGMENT) || !shadersOff()) {
            if (RenderStats.ENABLED) RenderStats.sortedTriangles("segment:fallback", count);
            builder.setQuadSorting(sorting);
            return;
        }
        VertexSorting order = TriangleOrder.nextDraw();
        scope.awake$beginSortCenters();
        try {
            builder.setQuadSorting(order);
        } finally {
            scope.awake$endSortCenters();
        }
        if (RenderStats.ENABLED) RenderStats.sortedTriangles(order instanceof TriangleOrder ? "segment:temporal" : "segment:centers", count);
        if (!logged) {
            logged = true;
            AwakeConfig.LOGGER.info("Using verified Oculus segment sorting for world entity triangles");
        }
    }

    static boolean irisProbeAvailable() {
        return !disabled && IrisProbe.SHADERS != null;
    }

    static boolean irisShadersOff() {
        if (IrisProbe.SHADERS == null || disabled) return false;
        try {
            return !(boolean) IrisProbe.SHADERS.invokeExact();
        } catch (Throwable failure) {
            disabled = true;
            AwakeConfig.LOGGER.warn("Oculus shader state unavailable, retaining provider sorting", failure);
            return false;
        }
    }

    static boolean shadersOff() {
        return Support.VERIFIED && irisShadersOff();
    }

    private static MethodHandle bindShaderState() {
        try {
            ModList mods = ModList.get();
            if (mods == null || !TranslucentBatch.version(mods, "oculus", "1.8.0")) return null;
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            return MethodHandles.publicLookup().unreflect(api.getMethod("isShaderPackInUse"))
                    .bindTo(api.getMethod("getInstance").invoke(null));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            AwakeConfig.LOGGER.warn("Oculus shader probe unavailable", failure);
            return null;
        }
    }

    private static boolean verify() {
        try {
            ModList mods = ModList.get();
            var hooks = StockRenderTypes.foreignHooks(BufferBuilder.class);
            if (!TranslucentBatch.version(mods, "oculus", "1.8.0")
                    || !TranslucentBatch.version(mods, "embeddium", "0.3.31")
                    || !StockRenderTypes.stockHooks(Class.forName(SEGMENT, false, OculusSegmentSort.class.getClassLoader()))
                    || !supportedBuilderHooks((id, ver) -> TranslucentBatch.version(mods, id, ver), hooks)
                    || !VertexSorting.DISTANCE_TO_ORIGIN.getClass().getName().equals(
                            "me.jellysquid.mods.sodium.client.util.sorting.VertexSorters$SortByDistance")
                    || !matchesOriginOrder(VertexSorting.DISTANCE_TO_ORIGIN)
                    || !irisProbeAvailable()) {
                AwakeConfig.LOGGER.info("Keeping provider sorting for unverified segment hooks or sorter: {}", hooks);
                return false;
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            AwakeConfig.LOGGER.warn("Oculus segment check unavailable, retaining provider sorting", failure);
            return false;
        }
    }

    public static boolean supportedBuilderHooks(BiPredicate<String, String> hasVersion, Set<String> hooks) {
        return hooks.contains(EPIC) && hooks.stream().allMatch(name -> supported(hasVersion, name));
    }

    private static boolean supported(BiPredicate<String, String> hasVersion, String name) {
        return switch (name) {
            case EPIC -> true;
            case EPIC_IRIS -> hasVersion.test("epicfight", "20.15.5");
            case "org.embeddedt.modernfix.common.mixin.bugfix.buffer_builder_leak.BufferBuilderMixin" ->
                    hasVersion.test("modernfix", "5.27.91") || hasVersion.test("modernfix", "5.28.9");
            case "net.raphimc.immediatelyfast.injection.mixins.core.MixinBufferBuilder" ->
                    hasVersion.test("immediatelyfast", "1.5.5");
            case "me.fzzyhmstrs.particle_core.mixins.BufferBuilderVertexMixin" ->
                    hasVersion.test("particle_core", "0.3.3");
            default -> (OCULUS.contains(name) && hasVersion.test("oculus", "1.8.0"))
                    || (TranslucentBatch.EMBEDDIUM.contains(name) && hasVersion.test("embeddium", "0.3.31"));
        };
    }

    static boolean matchesOriginOrder(VertexSorting sorter) {
        TriangleOrder order = new TriangleOrder();
        Vector3f[] points = new Vector3f[236];
        for (int frame = 0; frame < 3; frame++) {
            for (int i = 0; i < points.length; i++) {
                int j = frame == 0 ? i : frame == 1 ? points.length - i : i % 5;
                points[i] = new Vector3f(j % 7, j * 0.125F, -j % 11);
            }
            if (!Arrays.equals(sorter.sort(points), order.sort(points))) return false;
        }
        return true;
    }
}
