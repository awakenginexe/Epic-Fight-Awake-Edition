// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.AwakeConfig;
import net.minecraftforge.fml.ModList;

import java.util.Set;

/** Keep Indigo's own quad loop, changing only where it sends the seven attribute calls. */
public final class IndigoQuads {
    private static final String ITEM = "net.fabricmc.fabric.impl.client.indigo.renderer.render.ItemRenderContext";
    private static Class<?> itemContext;
    private static boolean hooksChecked, oculusLoaded, checked, supported, logged;

    private IndigoQuads() {}

    public static VertexConsumer writer(Class<?> context, VertexConsumer original) {
        if (!RenderSystem.isOnRenderThread() || !ComputePolicy.inWorldPass()) return original;
        if (context != itemContext) {
            if (itemContext != null || !ITEM.equals(context.getName())) return original;
            itemContext = context;
        }
        if (RenderStats.ENABLED) RenderStats.itemQuads++;
        if (checked && !supported) return original;
        if (original.getClass() != BufferBuilder.class
                || !BulkVertices.entityMode((BufferBuilder) original, VertexFormat.Mode.QUADS)) return original;
        try {
            if (!hooksChecked) {
                hooksChecked = true;
                ModList mods = ModList.get();
                var hooks = StockRenderTypes.foreignHooks(context);
                oculusLoaded = mods.isLoaded("oculus");
                boolean unvalidatedShaderMod = mods.isLoaded("iris") || mods.isLoaded("vulkanmod") || mods.isLoaded("optifine")
                        || IndigoQuads.class.getClassLoader().getResource("net/optifine/Config.class") != null;
                boolean oculusOk = !oculusLoaded
                        || (TranslucentBatch.version(mods, "oculus", "1.8.0") && OculusSegmentSort.irisProbeAvailable());
                if (unvalidatedShaderMod || !oculusOk
                        || !TranslucentBatch.version(mods, "fabric_renderer_indigo", "1.5.3+b5b2da4177")
                        || !knownHooks(hooks) || !StockRenderTypes.stockHooks(context.getSuperclass())) {
                    checked = true;
                    supported = false;
                    AwakeConfig.LOGGER.info("Keeping original Indigo writer for version, shader mod, or hook mismatch: {}", hooks);
                    return original;
                }
            }
            if (oculusLoaded && !OculusSegmentSort.irisShadersOff()) return original;
            if (!checked) {
                checked = true;
                supported = verify();
                AwakeConfig.LOGGER.info("Indigo item writer passed delegate and vertex checks={}", supported);
            }
            if (supported) {
                VertexConsumer delegate = TranslucentBatch.Embeddium.reference((BufferBuilder) original);
                if (TranslucentBatch.Embeddium.builder(delegate) == original) {
                    if (RenderStats.ENABLED) RenderStats.itemDelegateQuads++;
                    if (!logged) {
                        logged = true;
                        AwakeConfig.LOGGER.info("Submitting Indigo item quads through the active Embeddium delegate");
                    }
                    return delegate;
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            checked = true;
            supported = false;
            AwakeConfig.LOGGER.warn("Keeping Indigo's original vertex writer", failure);
        }
        return original;
    }

    static boolean allowsOculusState(boolean oculusPresent, boolean probeAvailable, boolean shadersOff) {
        return !oculusPresent || (probeAvailable && shadersOff);
    }

    static boolean knownHooks(Set<String> hooks) {
        // Embeddium 0.3.31 marks the sprite at material lookup, before Indigo calls bufferQuad.
        return hooks.isEmpty() || hooks.equals(Set.of(
                "me.jellysquid.mods.sodium.mixin.modcompat.fabric_renderer_indigo.ItemRenderContextMixin"));
    }

    private static boolean verify() throws ReflectiveOperationException {
        BufferBuilder stock = new BufferBuilder(1024), fast = new BufferBuilder(1024);
        try {
            stock.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            fast.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            VertexConsumer delegate = TranslucentBatch.Embeddium.reference(fast);
            if (TranslucentBatch.Embeddium.builder(delegate) != fast) {
                AwakeConfig.LOGGER.info("No idle Embeddium writer for a plain quad buffer");
                return false;
            }
            for (int i = 0; i < 16; i++) {
                write(stock, i);
                write(delegate, i);
            }
            if (TranslucentBatch.Embeddium.builder(delegate) != fast) return false;
            var left = stock.end();
            var right = fast.end();
            try {
                var a = left.vertexBuffer();
                var b = right.vertexBuffer();
                if (a.remaining() != 16 * BulkVertices.STRIDE || a.remaining() != b.remaining()) return false;
                for (int i = 0; i < a.remaining(); i++) {
                    if (i % BulkVertices.STRIDE != BulkVertices.STRIDE - 1 && a.get(a.position() + i) != b.get(b.position() + i)) {
                        AwakeConfig.LOGGER.warn("Indigo delegate differs at vertex byte {}", i);
                        return false;
                    }
                }
                return true;
            } finally {
                left.release();
                right.release();
            }
        } finally {
            stock.discard();
            fast.discard();
        }
    }

    private static void write(VertexConsumer v, int i) {
        v.vertex(i * 0.125, -2.5, 7.0);
        v.color(255 - 17 * i, 17 * i, 126, 245);
        v.uv(0.75F, i / 16F);
        v.overlayCoords(0x000a0003);
        v.uv2(0x00f000e0);
        v.normal(i / 7F - 1, -0.75F, 0.9F);
        v.endVertex();
    }
}
