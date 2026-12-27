// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraftforge.fml.ModList;
import yesman.epicfight.client.renderer.ModelOverlays;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Deque;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Verifies that neither {@code ModelPart} nor {@code MultiBufferSource.BufferSource} carries
 * unverified hooks that could inject extra render-type overlays into {@code ModelOverlays.of}.
 */
public final class ModelOverlaysFastPath {
    private static final String EMBEDDIUM_BUFFER_SOURCE =
            "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.fast_delegate.BufferSourceMixin";
    private static final MethodHandle POOL_FREE = bindPoolFree();
    private static final MethodHandle BUILDER_RESET = bindBuilderReset();

    private static final class Support {
        static final boolean VERIFIED = verify();
    }

    private static final class DiscardSupport {
        static final boolean VERIFIED = verifyDiscard();
    }

    private ModelOverlaysFastPath() {}

    public static boolean canSkipProbe() {
        return Support.VERIFIED;
    }

    public static boolean canFastDiscard() {
        return POOL_FREE != null && BUILDER_RESET != null && DiscardSupport.VERIFIED;
    }

    @SuppressWarnings("unchecked")
    public static Deque<BufferBuilder> poolFree(Object bufferPool) {
        if (POOL_FREE == null || bufferPool == null) return null;
        try {
            Object raw = POOL_FREE.invokeExact(bufferPool);
            return raw instanceof Deque<?> deque ? (Deque<BufferBuilder>) deque : null;
        } catch (Throwable unavailable) {
            return null;
        }
    }

    public static boolean resetAndDiscard(BufferBuilder builder) {
        return resetAndDiscard(builder, BUILDER_RESET);
    }

    static boolean resetAndDiscard(BufferBuilder builder, MethodHandle resetHandle) {
        if (resetHandle == null || builder == null || builder.getClass() != BufferBuilder.class || !builder.building()) {
            return false;
        }
        try {
            resetHandle.invokeExact(builder);
        } catch (Throwable unavailable) {
            return false;
        }
        builder.discard();
        return true;
    }

    private static MethodHandle bindPoolFree() {
        Class<?> poolClass = TickGuards.loadClass("yesman.epicfight.client.renderer.ModelOverlays$BufferPool");
        Field freeField = TickGuards.findField(poolClass, "free");
        return TickGuards.unreflectGetterExact(freeField, MethodType.methodType(Object.class, Object.class));
    }

    private static MethodHandle bindBuilderReset() {
        Method reset = TickGuards.findMethod(BufferBuilder.class, new Class<?>[0], "reset", "m_231178_");
        return TickGuards.unreflectExact(reset, MethodType.methodType(void.class, BufferBuilder.class));
    }

    static boolean supportedHooks(BiPredicate<String, String> hasVersion,
                                  Set<String> overlaysHooks,
                                  Set<String> modelPartHooks,
                                  Set<String> bufferSourceHooks,
                                  Set<String> bufferBuilderHooks) {
        if (!overlaysHooks.isEmpty() || !modelPartHooks.isEmpty()) return false;
        for (String hook : bufferSourceHooks) {
            if (!EMBEDDIUM_BUFFER_SOURCE.equals(hook) || !hasVersion.test("embeddium", "0.3.31")) {
                return false;
            }
        }
        return TriangleCenter.stockBuilderHooks(bufferBuilderHooks)
                || OculusSegmentSort.supportedBuilderHooks(hasVersion, bufferBuilderHooks);
    }

    static boolean supportedDiscardHooks(BiPredicate<String, String> hasVersion,
                                         Set<String> overlaysHooks,
                                         Set<String> recorderHooks,
                                         Set<String> bufferBuilderHooks) {
        if (!overlaysHooks.isEmpty() || !recorderHooks.isEmpty()) return false;
        return TriangleCenter.stockBuilderHooks(bufferBuilderHooks)
                || OculusSegmentSort.supportedBuilderHooks(hasVersion, bufferBuilderHooks);
    }

    private static boolean verifyDiscard() {
        try {
            ModList mods = ModList.get();
            if (mods == null) return false;
            Class<?> recorderClass = Class.forName("yesman.epicfight.client.renderer.ModelOverlays$Recorder",
                    false, ModelOverlaysFastPath.class.getClassLoader());
            Set<String> overlaysHooks = StockRenderTypes.foreignHooks(ModelOverlays.class);
            Set<String> recorderHooks = StockRenderTypes.foreignHooks(recorderClass);
            Set<String> bufferBuilderHooks = StockRenderTypes.foreignHooks(BufferBuilder.class);
            boolean ok = supportedDiscardHooks(
                    (id, ver) -> TranslucentBatch.version(mods, id, ver),
                    overlaysHooks, recorderHooks, bufferBuilderHooks);
            if (ok) {
                AwakeConfig.LOGGER.info("ModelOverlays single-buffer fast discard enabled (verified hooks)");
            } else {
                AwakeConfig.LOGGER.info("Keeping stock ModelOverlays recorder finish for hooks: overlays={}, recorder={}, bufferBuilder={}",
                        overlaysHooks, recorderHooks, bufferBuilderHooks);
            }
            return ok;
        } catch (ClassNotFoundException | RuntimeException | LinkageError unavailable) {
            AwakeConfig.LOGGER.warn("ModelOverlays fast discard verification unavailable", unavailable);
            return false;
        }
    }

    private static boolean verify() {
        try {
            ModList mods = ModList.get();
            if (mods == null) return false;
            Set<String> overlaysHooks = StockRenderTypes.foreignHooks(ModelOverlays.class);
            Set<String> modelPartHooks = StockRenderTypes.foreignHooks(ModelPart.class);
            Set<String> bufferSourceHooks = StockRenderTypes.foreignHooks(MultiBufferSource.BufferSource.class);
            Set<String> bufferBuilderHooks = StockRenderTypes.foreignHooks(BufferBuilder.class);
            boolean ok = supportedHooks(
                    (id, ver) -> TranslucentBatch.version(mods, id, ver),
                    overlaysHooks, modelPartHooks, bufferSourceHooks, bufferBuilderHooks);
            if (ok) {
                AwakeConfig.LOGGER.info("ModelOverlays probe fast path enabled (no overlay hooks detected)");
            } else {
                AwakeConfig.LOGGER.info("Keeping stock ModelOverlays probe for hooks: overlays={}, modelPart={}, bufferSource={}, bufferBuilder={}",
                        overlaysHooks, modelPartHooks, bufferSourceHooks, bufferBuilderHooks);
            }
            return ok;
        } catch (RuntimeException | LinkageError unavailable) {
            AwakeConfig.LOGGER.warn("ModelOverlays fast path verification unavailable", unavailable);
            return false;
        }
    }
}
