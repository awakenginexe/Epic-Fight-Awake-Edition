// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.held;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.BufferBuilderAccess;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.OculusSegmentSort;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraftforge.fml.ModList;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;

/**
 * Emits Indigo 1.5.3 held-item quads into a plain {@link BufferBuilder} via a single
 * {@link BufferBuilder#putBulkData(ByteBuffer)} call in the 36-byte {@code NEW_ENTITY} layout.
 */
public final class HeldItemBulkQuads {
    public static final int STRIDE = 36;
    public static final int QUAD_BYTES = 4 * STRIDE;

    private static final String ITEM_CONTEXT = "net.fabricmc.fabric.impl.client.indigo.renderer.render.ItemRenderContext";
    private static final String MUTABLE_QUAD = "net.fabricmc.fabric.impl.client.indigo.renderer.mesh.MutableQuadViewImpl";
    private static final String ITEM_MIXIN = "me.jellysquid.mods.sodium.mixin.modcompat.fabric_renderer_indigo.ItemRenderContextMixin";

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static Class<?> itemContextClass;
    private static Class<?> itemQuadClass;
    private static boolean hooksChecked;
    private static boolean oculusLoaded;
    private static boolean checked;
    private static boolean supported;

    private static MethodHandle irisShaderCheck;
    private static MethodHandle ctxMatrix;
    private static MethodHandle ctxNormalMatrix;
    private static MethodHandle ctxOverlay;
    private static MethodHandle quadHasVertexNormals;
    private static MethodHandle quadPopulateMissingNormals;
    private static MethodHandle quadFaceNormal;
    private static MethodHandle quadX;
    private static MethodHandle quadY;
    private static MethodHandle quadZ;
    private static MethodHandle quadColor;
    private static MethodHandle quadU;
    private static MethodHandle quadV;
    private static MethodHandle quadLightmap;
    private static MethodHandle quadNormalX;
    private static MethodHandle quadNormalY;
    private static MethodHandle quadNormalZ;

    private HeldItemBulkQuads() {}

    public static boolean tryEmit(Object context, Object quad, VertexConsumer consumer) throws Throwable {
        if (!enabled() || !RenderSystem.isOnRenderThread() || context == null || quad == null || consumer == null) return false;
        Class<?> ctxClass = context.getClass();
        if (ctxClass != itemContextClass) {
            if (itemContextClass != null || !ITEM_CONTEXT.equals(ctxClass.getName())) return false;
            itemContextClass = ctxClass;
        }
        if (!ComputePolicy.inWorldPass()
                || consumer.getClass() != BufferBuilder.class) {
            if (RenderStats.ENABLED) RenderStats.heldItemFallbackQuads++;
            return false;
        }
        BufferBuilder builder = (BufferBuilder) consumer;
        if (!readyBuilder(builder) || !ensureReady(ctxClass) || quad.getClass() != itemQuadClass) {
            if (RenderStats.ENABLED) RenderStats.heldItemFallbackQuads++;
            return false;
        }
        Matrix4f mat = (Matrix4f) ctxMatrix.invokeExact(context);
        Matrix3f normMat = (Matrix3f) ctxNormalMatrix.invokeExact(context);
        if (mat == null || normMat == null) {
            if (RenderStats.ENABLED) RenderStats.heldItemFallbackQuads++;
            return false;
        }
        int overlay = (int) ctxOverlay.invokeExact(context);
        boolean hasVertexNormals = (boolean) quadHasVertexNormals.invokeExact(quad);
        float faceNx = 0.0F;
        float faceNy = 0.0F;
        float faceNz = 0.0F;
        Scratch s = SCRATCH.get();
        // Once Indigo may mutate the quad, propagate any failure without replaying the stock loop.
        if (hasVertexNormals) {
            quadPopulateMissingNormals.invokeExact(quad);
            for (int i = 0; i < 4; i++) {
                s.nx[i] = (float) quadNormalX.invokeExact(quad, i);
                s.ny[i] = (float) quadNormalY.invokeExact(quad, i);
                s.nz[i] = (float) quadNormalZ.invokeExact(quad, i);
            }
        } else {
            Vector3f fn = (Vector3f) quadFaceNormal.invokeExact(quad);
            faceNx = fn.x;
            faceNy = fn.y;
            faceNz = fn.z;
        }
        for (int i = 0; i < 4; i++) {
            s.x[i] = (float) quadX.invokeExact(quad, i);
            s.y[i] = (float) quadY.invokeExact(quad, i);
            s.z[i] = (float) quadZ.invokeExact(quad, i);
            s.color[i] = (int) quadColor.invokeExact(quad, i);
            s.u[i] = (float) quadU.invokeExact(quad, i);
            s.v[i] = (float) quadV.invokeExact(quad, i);
            s.light[i] = (int) quadLightmap.invokeExact(quad, i);
        }
        packQuad(s.buf, mat, normMat, overlay, hasVertexNormals, faceNx, faceNy, faceNz,
                s.x, s.y, s.z, s.color, s.u, s.v, s.light, s.nx, s.ny, s.nz);
        builder.putBulkData(s.buf);
        if (RenderStats.ENABLED) RenderStats.heldItemBulkQuads++;
        return true;
    }

    /**
     * Transforms and packs one quad (4 vertices × 36 bytes = 144 bytes) in the stock
     * {@code NEW_ENTITY} layout, matching Indigo's per-vertex {@code BufferBuilder} emission bit-for-bit.
     */
    public static void packQuad(ByteBuffer out, Matrix4f mat, Matrix3f normMat, int overlay,
                                boolean hasVertexNormals, float faceNx, float faceNy, float faceNz,
                                float[] x, float[] y, float[] z, int[] color,
                                float[] u, float[] v, int[] light,
                                float[] nx, float[] ny, float[] nz) {
        if (out == null || !out.isDirect() || out.order() != ByteOrder.nativeOrder() || out.capacity() < QUAD_BYTES) {
            throw new IllegalArgumentException("Expected direct native-order ByteBuffer with capacity >= 144");
        }
        Scratch s = SCRATCH.get();
        Vector4f posVec = s.posVec;
        Vector3f normalVec = s.normalVec;
        int facePackedNormal = 0;
        if (!hasVertexNormals) {
            normalVec.set(faceNx, faceNy, faceNz);
            normalVec.mul(normMat);
            facePackedNormal = packNormal(normalVec.x, normalVec.y, normalVec.z);
        }
        long base = MemoryUtil.memAddress0(out);
        for (int i = 0; i < 4; i++) {
            posVec.set(x[i], y[i], z[i], 1.0F);
            posVec.mul(mat);
            int c = color[i];
            int abgr = ((c >>> 24) << 24) | ((c & 0xFF) << 16) | (c & 0x0000FF00) | ((c >>> 16) & 0xFF);
            int packedNormal;
            if (hasVertexNormals) {
                normalVec.set(nx[i], ny[i], nz[i]);
                normalVec.mul(normMat);
                packedNormal = packNormal(normalVec.x, normalVec.y, normalVec.z);
            } else {
                packedNormal = facePackedNormal;
            }
            long addr = base + (long) i * STRIDE;
            MemoryUtil.memPutLong(addr, words(Float.floatToRawIntBits(posVec.x), Float.floatToRawIntBits(posVec.y)));
            MemoryUtil.memPutLong(addr + 8, words(Float.floatToRawIntBits(posVec.z), abgr));
            MemoryUtil.memPutLong(addr + 16, words(Float.floatToRawIntBits(u[i]), Float.floatToRawIntBits(v[i])));
            MemoryUtil.memPutLong(addr + 24, words(overlay, light[i]));
            MemoryUtil.memPutInt(addr + 32, packedNormal);
        }
        out.position(0).limit(QUAD_BYTES);
    }

    private static boolean enabled() {
        return AwakeConfig.INSTANCE.heldItemBulkQuads
                || (AwakeConfig.INSTANCE.diagnostics && AwakeConfig.diagnosticHeldItemBulk);
    }

    private static boolean readyBuilder(BufferBuilder builder) {
        if (!builder.building() || DefaultVertexFormat.NEW_ENTITY.getVertexSize() != STRIDE) return false;
        if (!(builder instanceof BufferBuilderAccess access)
                || !(builder instanceof BufferBuilderAccess.Defaulted defaulted)) {
            return false;
        }
        return access.awake$format() == DefaultVertexFormat.NEW_ENTITY
                && access.awake$mode() == VertexFormat.Mode.QUADS
                && (long) access.awake$nextElementByte() - access.awake$renderedBufferPointer() == (long) access.awake$vertices() * STRIDE
                && !defaulted.awake$defaultColorSet();
    }

    private static boolean ensureReady(Class<?> ctxClass) {
        if (checked && !supported) return false;
        try {
            if (!hooksChecked) {
                hooksChecked = true;
                if (ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN
                        || DefaultVertexFormat.NEW_ENTITY.getVertexSize() != STRIDE) {
                    checked = true;
                    supported = false;
                    return false;
                }
                ModList mods = ModList.get();
                if (mods == null) {
                    checked = true;
                    supported = false;
                    return false;
                }
                oculusLoaded = mods.isLoaded("oculus");
                boolean unvalidatedShaderMod = mods.isLoaded("iris") || mods.isLoaded("vulkanmod")
                        || mods.isLoaded("optifine")
                        || HeldItemBulkQuads.class.getClassLoader().getResource("net/optifine/Config.class") != null;
                boolean oculusOk = !oculusLoaded || (modVersion(mods, "oculus", "1.8.0") && bindIrisProbe());
                Set<String> hooks = StockRenderTypes.foreignHooks(ctxClass);
                Set<String> builderHooks = StockRenderTypes.foreignHooks(BufferBuilder.class);
                if (unvalidatedShaderMod || !oculusOk
                        || !modVersion(mods, "fabric_renderer_indigo", "1.5.3+b5b2da4177")
                        || !modVersion(mods, "epicfight", "20.14.17")
                        || !knownHooks(hooks)
                        || (!hooks.isEmpty() && !modVersion(mods, "embeddium", "0.3.31"))
                        || !OculusSegmentSort.supportedBuilderHooks((id, version) -> modVersion(mods, id, version), builderHooks)
                        || !StockRenderTypes.stockHooks(BufferVertexConsumer.class)
                        || !StockRenderTypes.stockHooks(VertexConsumer.class)
                        || !StockRenderTypes.stockHooks(BufferBuilder.class.getSuperclass())
                        || !StockRenderTypes.stockHooks(ctxClass.getSuperclass())) {
                    checked = true;
                    supported = false;
                    AwakeConfig.LOGGER.info("Keeping stock Indigo item quad loop for version, shader mod, or hook mismatch: context={}, builder={}", hooks, builderHooks);
                    return false;
                }
            }
            if (oculusLoaded && !irisShadersOff()) return false;
            if (!checked) {
                checked = true;
                supported = bindHandles(ctxClass) && verify();
                AwakeConfig.LOGGER.info("Held-item bulk quad emission self-check={}", supported);
            }
            return supported;
        } catch (Throwable failure) {
            checked = true;
            supported = false;
            AwakeConfig.LOGGER.warn("Disabling held-item bulk quad emission after setup failure", failure);
            return false;
        }
    }

    private static boolean bindHandles(Class<?> context) throws ReflectiveOperationException {
        Class<?> abstractContext = context.getSuperclass();
        ClassLoader loader = context.getClassLoader();
        Class<?> quadCls = Class.forName(MUTABLE_QUAD, false, loader);
        itemQuadClass = Class.forName(ITEM_CONTEXT + "$1", false, loader);
        if (itemQuadClass.getSuperclass() != quadCls || !StockRenderTypes.stockHooks(itemQuadClass)
                || !StockRenderTypes.stockHooks(quadCls) || !StockRenderTypes.stockHooks(quadCls.getSuperclass())) {
            return false;
        }
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Field fMatrix = abstractContext.getDeclaredField("matrix");
        Field fNormalMatrix = abstractContext.getDeclaredField("normalMatrix");
        Field fOverlay = abstractContext.getDeclaredField("overlay");
        if (!fMatrix.trySetAccessible() || !fNormalMatrix.trySetAccessible() || !fOverlay.trySetAccessible()) {
            return false;
        }
        ctxMatrix = lookup.unreflectGetter(fMatrix).asType(MethodType.methodType(Matrix4f.class, Object.class));
        ctxNormalMatrix = lookup.unreflectGetter(fNormalMatrix).asType(MethodType.methodType(Matrix3f.class, Object.class));
        ctxOverlay = lookup.unreflectGetter(fOverlay).asType(MethodType.methodType(int.class, Object.class));

        quadHasVertexNormals = unreflect(lookup, quadCls, "hasVertexNormals",
                MethodType.methodType(boolean.class, Object.class));
        quadPopulateMissingNormals = unreflect(lookup, quadCls, "populateMissingNormals",
                MethodType.methodType(void.class, Object.class));
        quadFaceNormal = unreflect(lookup, quadCls, "faceNormal",
                MethodType.methodType(Vector3f.class, Object.class));
        MethodType intToFloat = MethodType.methodType(float.class, Object.class, int.class);
        MethodType intToInt = MethodType.methodType(int.class, Object.class, int.class);
        quadX = unreflect(lookup, quadCls, "x", intToFloat, int.class);
        quadY = unreflect(lookup, quadCls, "y", intToFloat, int.class);
        quadZ = unreflect(lookup, quadCls, "z", intToFloat, int.class);
        quadColor = unreflect(lookup, quadCls, "color", intToInt, int.class);
        quadU = unreflect(lookup, quadCls, "u", intToFloat, int.class);
        quadV = unreflect(lookup, quadCls, "v", intToFloat, int.class);
        quadLightmap = unreflect(lookup, quadCls, "lightmap", intToInt, int.class);
        quadNormalX = unreflect(lookup, quadCls, "normalX", intToFloat, int.class);
        quadNormalY = unreflect(lookup, quadCls, "normalY", intToFloat, int.class);
        quadNormalZ = unreflect(lookup, quadCls, "normalZ", intToFloat, int.class);
        return true;
    }

    private static MethodHandle unreflect(MethodHandles.Lookup lookup, Class<?> owner, String name,
                                          MethodType erased, Class<?>... params) throws ReflectiveOperationException {
        var method = owner.getMethod(name, params);
        method.trySetAccessible();
        return lookup.unreflect(method).asType(erased);
    }

    private static boolean verify() {
        BufferBuilder stock = new BufferBuilder(1024);
        BufferBuilder packed = new BufferBuilder(1024);
        try {
            stock.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            packed.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            Matrix4f mat = new Matrix4f()
                    .translate(-1.25F, 0.5F, 2.75F)
                    .rotateXYZ(0.35F, -0.75F, 0.2F)
                    .scale(1.5F, 0.75F, 2.25F);
            Matrix3f normMat = new Matrix3f(mat).invert().transpose();
            int overlay = 0x000A0003;
            float[] x = {0.0F, 0.0F, 1.0F, 1.0F};
            float[] y = {0.0F, 1.0F, 1.0F, 0.0F};
            float[] z = {0.25F, 0.25F, -0.125F, -0.125F};
            int[] color = {0xF5FF117E, 0x8020CC44, 0xFFFFFFFF, 0x400099EE};
            float[] u = {0.125F, 0.125F, 0.875F, 0.875F};
            float[] v = {0.25F, 0.75F, 0.75F, 0.25F};
            int[] light = {0x00F000E0, 0x00C000A0, 0x00800040, 0x00F000F0};
            float[] nx = {0.6F, -0.8F, 0.0F, 0.28F};
            float[] ny = {-0.8F, 0.0F, 1.0F, 0.96F};
            float[] nz = {0.0F, 0.6F, 0.0F, 0.0F};

            ByteBuffer staging = ByteBuffer.allocateDirect(QUAD_BYTES).order(ByteOrder.nativeOrder());
            emitStockQuad(stock, mat, normMat, overlay, false, 0.0F, 0.0F, 1.0F, x, y, z, color, u, v, light, nx, ny, nz);
            packQuad(staging, mat, normMat, overlay, false, 0.0F, 0.0F, 1.0F, x, y, z, color, u, v, light, nx, ny, nz);
            packed.putBulkData(staging);

            emitStockQuad(stock, mat, normMat, overlay, true, 0.0F, 0.0F, 1.0F, x, y, z, color, u, v, light, nx, ny, nz);
            packQuad(staging, mat, normMat, overlay, true, 0.0F, 0.0F, 1.0F, x, y, z, color, u, v, light, nx, ny, nz);
            packed.putBulkData(staging);

            BufferBuilder.RenderedBuffer expected = stock.end();
            BufferBuilder.RenderedBuffer actual = packed.end();
            try {
                ByteBuffer a = expected.vertexBuffer();
                ByteBuffer b = actual.vertexBuffer();
                if (expected.drawState().vertexCount() != 8 || actual.drawState().vertexCount() != 8
                        || a.remaining() != 8 * STRIDE || a.remaining() != b.remaining()) {
                    return false;
                }
                for (int i = 0; i < a.remaining(); i++) {
                    if (i % STRIDE != STRIDE - 1 && a.get(a.position() + i) != b.get(b.position() + i)) {
                        return false;
                    }
                }
                return true;
            } finally {
                expected.release();
                actual.release();
            }
        } catch (Throwable failure) {
            AwakeConfig.LOGGER.warn("Held-item bulk quad self-check failed", failure);
            return false;
        } finally {
            stock.discard();
            packed.discard();
        }
    }

    private static void emitStockQuad(VertexConsumer out, Matrix4f mat, Matrix3f normMat, int overlay,
                                      boolean hasVertexNormals, float faceNx, float faceNy, float faceNz,
                                      float[] x, float[] y, float[] z, int[] color,
                                      float[] u, float[] v, int[] light,
                                      float[] nx, float[] ny, float[] nz) {
        Vector4f pos = new Vector4f();
        Vector3f norm = new Vector3f();
        if (!hasVertexNormals) {
            norm.set(faceNx, faceNy, faceNz);
            norm.mul(normMat);
        }
        for (int i = 0; i < 4; i++) {
            pos.set(x[i], y[i], z[i], 1.0F);
            pos.mul(mat);
            out.vertex(pos.x(), pos.y(), pos.z());
            int c = color[i];
            out.color((c >>> 16) & 0xFF, (c >>> 8) & 0xFF, c & 0xFF, (c >>> 24) & 0xFF);
            out.uv(u[i], v[i]);
            out.overlayCoords(overlay);
            out.uv2(light[i]);
            if (hasVertexNormals) {
                norm.set(nx[i], ny[i], nz[i]);
                norm.mul(normMat);
            }
            out.normal(norm.x(), norm.y(), norm.z());
            out.endVertex();
        }
    }

    public static boolean knownHooks(Set<String> hooks) {
        return hooks.isEmpty() || hooks.equals(Set.of(ITEM_MIXIN));
    }

    public static boolean allowsOculusState(boolean oculusPresent, boolean probeAvailable, boolean shadersOff) {
        return !oculusPresent || (probeAvailable && shadersOff);
    }

    private static boolean modVersion(ModList mods, String id, String version) {
        return mods.getModContainerById(id).map(mod -> {
            String loaded = mod.getModInfo().getVersion().toString();
            return loaded.equals(version) || loaded.startsWith(version + "+");
        }).orElse(false);
    }

    private static boolean bindIrisProbe() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            irisShaderCheck = MethodHandles.publicLookup()
                    .unreflect(api.getMethod("isShaderPackInUse"))
                    .bindTo(api.getMethod("getInstance").invoke(null))
                    .asType(MethodType.methodType(boolean.class));
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            AwakeConfig.LOGGER.warn("Oculus shader probe unavailable for held-item bulk quads", failure);
            return false;
        }
    }

    private static boolean irisShadersOff() {
        if (irisShaderCheck == null) return false;
        try {
            return !(boolean) irisShaderCheck.invokeExact();
        } catch (Throwable failure) {
            irisShaderCheck = null;
            checked = true;
            supported = false;
            AwakeConfig.LOGGER.warn("Disabling held-item bulk quads after Oculus state query failure", failure);
            return false;
        }
    }

    private static int packNormal(float x, float y, float z) {
        return (BufferVertexConsumer.normalIntValue(x) & 0xFF)
                | ((BufferVertexConsumer.normalIntValue(y) & 0xFF) << 8)
                | ((BufferVertexConsumer.normalIntValue(z) & 0xFF) << 16);
    }

    private static long words(int low, int high) {
        return (low & 0xFFFFFFFFL) | ((long) high << 32);
    }

    private static final class Scratch {
        final ByteBuffer buf = ByteBuffer.allocateDirect(QUAD_BYTES).order(ByteOrder.nativeOrder());
        final Vector4f posVec = new Vector4f();
        final Vector3f normalVec = new Vector3f();
        final float[] x = new float[4];
        final float[] y = new float[4];
        final float[] z = new float[4];
        final int[] color = new int[4];
        final float[] u = new float[4];
        final float[] v = new float[4];
        final int[] light = new int[4];
        final float[] nx = new float[4];
        final float[] ny = new float[4];
        final float[] nz = new float[4];
    }
}
