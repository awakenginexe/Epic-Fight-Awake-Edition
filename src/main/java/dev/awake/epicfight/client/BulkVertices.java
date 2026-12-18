// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.AwakeConfig;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Writes skinned corners into a staging buffer in the vanilla NEW_ENTITY layout, then hands the bytes to the stock
 * {@link BufferBuilder#putBulkData(ByteBuffer)}. The stock path pays a call chain per attribute for every corner.
 * Eligibility is checked per draw, and the packed bytes are compared once against the stock path at first use.
 */
final class BulkVertices {
    static final int STRIDE = 36;
    private static final int INITIAL_BYTES = 64 * STRIDE * 16;
    private ByteBuffer staging = allocate(INITIAL_BYTES);

    private static ByteBuffer allocate(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    /** Lets kernel benchmarks time the stock path. Production code never sets this. */
    static boolean suppressed;

    static boolean enabled() {
        return !suppressed && AwakeConfig.INSTANCE.bulkVertexSubmission && Access.VERIFIED;
    }

    /** True when the consumer is a plain vanilla entity BufferBuilder that accepts packed NEW_ENTITY vertices. */
    static boolean accepts(VertexConsumer consumer) {
        return consumer.getClass() == BufferBuilder.class && Access.ready((BufferBuilder) consumer);
    }

    static boolean entityTriangles(BufferBuilder builder) {
        return entityMode(builder, VertexFormat.Mode.TRIANGLES);
    }

    static boolean entityMode(BufferBuilder builder, VertexFormat.Mode mode) {
        if (!accepts(builder)) return false;
        return Access.mode(builder) == mode;
    }

    static int triangles(BufferBuilder builder) {
        if (builder instanceof TranslucentBatch.Buffer indexed) return indexed.awake$triangleCount();
        if (builder instanceof BufferBuilderAccess access) return access.awake$vertices() / 3;
        return StockRenderTypes.triangles(builder);
    }

    /** Reserves room for the given number of corners and returns the staging buffer with its limit set. */
    ByteBuffer begin(int corners) {
        int bytes = corners * STRIDE;
        if (staging.capacity() < bytes) staging = allocate(Math.max(bytes, staging.capacity() * 2));
        staging.clear();
        return staging;
    }

    static int color(float r, float g, float b, float a) {
        return (byte) (int) (r * 255.0F) & 0xFF | ((byte) (int) (g * 255.0F) & 0xFF) << 8
                | ((byte) (int) (b * 255.0F) & 0xFF) << 16 | ((byte) (int) (a * 255.0F) & 0xFF) << 24;
    }

    /** Packs one part. {@code vertices} holds six floats per sample: position, then normal. Returns the next offset. */
    static int pack(ByteBuffer out, int offset, int[] sampleIds, int[] uvOffsets, float[] vertices, int[] normals, float[] uv,
                    int color, int light, int overlay) {
        return pack(out, offset, sampleIds, uvOffsets, sampleIds.length, vertices, normals, uv, color, light, overlay);
    }

    static int pack(ByteBuffer out, int offset, int[] sampleIds, int[] uvOffsets, int count,
                    float[] vertices, int[] normals, float[] uv, int color, int light, int overlay) {
        int end = checkRange(out, offset, sampleIds, uvOffsets, count);
        long lighting = words(overlay, light);
        long address = MemoryUtil.memAddress0(out) + offset;
        for (int i = 0; i < count; i++) {
            int sample = sampleIds[i];
            int index = sample * 6;
            int texture = uvOffsets[i];
            put(address, vertices[index], vertices[index + 1], vertices[index + 2], color, uv[texture], uv[texture + 1],
                    lighting, normals[sample]);
            address += STRIDE;
        }
        return end;
    }

    // Each compiled corner addresses the transformed position and normal directly, in the original order.
    static int packView(ByteBuffer out, int offset, int[] slots, int[] uvOffsets, float[] x, float[] y, float[] z,
                        int[] normals, float[] uv, int color, int light, int overlay) {
        int end = checkRange(out, offset, slots, uvOffsets, slots.length);
        long lighting = words(overlay, light);
        long address = MemoryUtil.memAddress0(out) + offset;
        for (int i = 0; i < slots.length; i++) {
            int slot = slots[i], p = slot & 0xffff, t = uvOffsets[i];
            put(address, x[p], y[p], z[p], color, uv[t], uv[t + 1], lighting, normals[slot >>> 16]);
            address += STRIDE;
        }
        return end;
    }

    private static int checkRange(ByteBuffer out, int offset, int[] ids, int[] uvOffsets, int count) {
        long end = (long) offset + (long) count * STRIDE;
        if (offset < 0 || count < 0 || end > out.capacity() || count > ids.length || count > uvOffsets.length || !out.isDirect()) {
            throw new IndexOutOfBoundsException("Packed corners do not fit the staging buffer");
        }
        return (int) end;
    }

    private static void put(long address, float x, float y, float z, int color, float u, float v, long lighting, int normal) {
        MemoryUtil.memPutLong(address, words(Float.floatToRawIntBits(x), Float.floatToRawIntBits(y)));
        MemoryUtil.memPutLong(address + 8, words(Float.floatToRawIntBits(z), color));
        MemoryUtil.memPutLong(address + 16, words(Float.floatToRawIntBits(u), Float.floatToRawIntBits(v)));
        MemoryUtil.memPutLong(address + 24, lighting);
        MemoryUtil.memPutInt(address + 32, normal);
    }

    private static long words(int low, int high) {
        return (low & 0xFFFFFFFFL) | ((long) high << 32);
    }

    static int packNormal(float[] vertices, int offset) {
        return packNormal(vertices[offset + 3], vertices[offset + 4], vertices[offset + 5]);
    }

    static int packNormal(float x, float y, float z) {
        return normal(x) | normal(y) << 8 | normal(z) << 16;
    }

    private static int normal(float value) {
        return BufferVertexConsumer.normalIntValue(value) & 0xFF;
    }

    static void submit(BufferBuilder builder, ByteBuffer staged, int bytes) {
        staged.position(0).limit(bytes);
        builder.putBulkData(staged);
    }

    private static final class Access {
        private static final Field FORMAT = field(BufferBuilder.class, VertexFormat.class);
        private static final Field MODE = field(BufferBuilder.class, VertexFormat.Mode.class);
        private static final Field DEFAULT_COLOR = field(BufferBuilder.class.getSuperclass(), boolean.class);
        private static final boolean VERIFIED = verify();

        static boolean ready(BufferBuilder builder) {
            if (!VERIFIED || !builder.building() || DefaultVertexFormat.NEW_ENTITY.getVertexSize() != STRIDE) return false;
            if (builder instanceof BufferBuilderAccess access && builder instanceof BufferBuilderAccess.Defaulted defaulted) {
                if (access.awake$format() != DefaultVertexFormat.NEW_ENTITY || defaulted.awake$defaultColorSet()) return false;
                VertexFormat.Mode mode = access.awake$mode();
                return mode != VertexFormat.Mode.LINES && mode != VertexFormat.Mode.LINE_STRIP;
            }
            if (FORMAT == null || MODE == null || DEFAULT_COLOR == null) return false;
            try {
                if (FORMAT.get(builder) != DefaultVertexFormat.NEW_ENTITY || DEFAULT_COLOR.getBoolean(builder)) return false;
                Object mode = MODE.get(builder);
                return mode != VertexFormat.Mode.LINES && mode != VertexFormat.Mode.LINE_STRIP;
            } catch (IllegalAccessException | RuntimeException error) {
                return false;
            }
        }

        static VertexFormat.Mode mode(BufferBuilder builder) {
            if (builder instanceof BufferBuilderAccess access) return access.awake$mode();
            if (MODE == null) return null;
            try {
                return (VertexFormat.Mode) MODE.get(builder);
            } catch (IllegalAccessException | RuntimeException error) {
                return null;
            }
        }

        private static VertexFormat format(BufferBuilder builder) throws IllegalAccessException {
            if (builder instanceof BufferBuilderAccess access) return access.awake$format();
            return FORMAT == null ? null : (VertexFormat) FORMAT.get(builder);
        }

        private static Field field(Class<?> owner, Class<?> type) {
            Field result = null;
            try {
                for (Field candidate : owner.getDeclaredFields()) {
                    if (candidate.getType() != type || java.lang.reflect.Modifier.isStatic(candidate.getModifiers())) continue;
                    if (result != null || !candidate.trySetAccessible()) return null;
                    result = candidate;
                }
            } catch (RuntimeException error) {
                return null;
            }
            return result;
        }

        // Compares the stock per-vertex path with the packed path on this runtime's BufferBuilder.
        private static boolean verify() {
            boolean hasAccessors = BufferBuilderAccess.class.isAssignableFrom(BufferBuilder.class)
                    && BufferBuilderAccess.Defaulted.class.isAssignableFrom(BufferBuilder.class);
            if ((!hasAccessors && (FORMAT == null || MODE == null || DEFAULT_COLOR == null))
                    || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN
                    || DefaultVertexFormat.NEW_ENTITY.getVertexSize() != STRIDE || !AwakeConfig.INSTANCE.bulkVertexSubmission) return false;
            BufferBuilder stock = null, packed = null;
            try {
                stock = new BufferBuilder(1024);
                packed = new BufferBuilder(1024);
                stock.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                packed.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                if (format(stock) != DefaultVertexFormat.NEW_ENTITY || format(packed) != DefaultVertexFormat.NEW_ENTITY) {
                    return false;
                }
                float[] vertices = {1.5F, -2.25F, 3.0F, 0.6F, -0.8F, 0.0F, -4.0F, 5.5F, -6.75F, 0.0F, 1.0F, -1.0F};
                float[] uv = {0.125F, 0.25F, 0.75F, 0.5F};
                int[] samples = {0, 1, 1, 0, 0, 1};
                int[] uvOffsets = {0, 2, 0, 2, 2, 0};
                int light = 0xF000E0, overlay = 0x000A0003;
                float r = 0.2F, g = 0.8F, b = 1.0F, a = 0.5F;
                for (int i = 0; i < samples.length; i++) {
                    int s = samples[i] * 6;
                    stock.vertex(vertices[s], vertices[s + 1], vertices[s + 2], r, g, b, a, uv[uvOffsets[i]],
                            uv[uvOffsets[i] + 1], overlay, light, vertices[s + 3], vertices[s + 4], vertices[s + 5]);
                }
                ByteBuffer out = allocate(samples.length * STRIDE);
                int[] normals = {packNormal(vertices, 0), packNormal(vertices, 6)};
                int end = pack(out, 0, samples, uvOffsets, vertices, normals, uv, color(r, g, b, a), light, overlay);
                submit(packed, out, end);
                BufferBuilder.RenderedBuffer left = stock.end(), right = packed.end();
                try {
                    ByteBuffer x = left.vertexBuffer(), y = right.vertexBuffer();
                    if (left.drawState().vertexCount() != samples.length || right.drawState().vertexCount() != samples.length
                            || x.remaining() != y.remaining()) return false;
                    for (int i = 0; i < x.remaining(); i++) {
                        if (i % STRIDE != STRIDE - 1 && x.get(x.position() + i) != y.get(y.position() + i)) return false;
                    }
                } finally {
                    left.release();
                    right.release();
                }
                return true;
            } catch (Throwable error) {
                AwakeConfig.LOGGER.warn("Bulk vertex submission is unavailable. Using per-vertex submission.", error);
                return false;
            } finally {
                if (stock != null) stock.discard();
                if (packed != null) packed.discard();
            }
        }
    }
}
