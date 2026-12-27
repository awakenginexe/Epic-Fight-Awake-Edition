// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.AwakeConfig;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraftforge.fml.ModList;
import org.joml.Vector3f;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Set;

/** Corner order for one BufferSource batch, including vertices from ordinary emitters. */
public final class TranslucentBatch {
    private static final int STRIDE = BulkVertices.STRIDE;
    public static final int MAX_CORNERS = 65_535;
    private static final int UNSET_DEPTH = Integer.MIN_VALUE;
    private static final Vector3f ORIGIN = new Vector3f();
    private int[] indices = new int[0];
    private int[] depths = new int[0];
    private int[] starts = new int[0];
    private long[] order = new long[0];
    private int physicalEnd;
    private int size;

    public interface Buffer {
        void awake$allowIndexedGeometry(boolean allowed);
        boolean awake$canIndexGeometry(int corners);
        int awake$triangleCount();
        void awake$appendIndexedGeometry(int vertices, int[] corners, int count, int[] triangleDepths);
    }

    public static boolean supported() {
        return Compatibility.ENABLED;
    }

    public static BufferBuilder builder(VertexConsumer consumer) {
        if (consumer == null) return null;
        if (consumer.getClass() == BufferBuilder.class) return (BufferBuilder) consumer;
        return Embeddium.builder(consumer);
    }

    /** Returns the backing BufferBuilder even if the Embeddium delegate has partial attributes written. */
    public static BufferBuilder ownerBuilder(VertexConsumer consumer) {
        if (consumer == null) return null;
        if (consumer.getClass() == BufferBuilder.class) return (BufferBuilder) consumer;
        return Embeddium.owner(consumer);
    }

    public int size() { return size; }

    public int sizeWithTail(int vertices) { return size + vertices - physicalEnd; }

    public boolean fits(int vertices, int added) { return vertices <= MAX_CORNERS - added - (size - physicalEnd); }


    public void reset() {
        size = physicalEnd = 0;
    }

    public void append(int first, int vertices, int[] corners, int count, int[] triangleDepths) {
        finish(first);
        int start = size;
        reserve(start + count);
        for (int i = 0; i < count; i++) indices[size++] = first + corners[i];
        if (start % 3 == 0 && triangleDepths != null) {
            System.arraycopy(triangleDepths, 0, depths, start / 3, count / 3);
        } else {
            Arrays.fill(depths, start / 3, size / 3, UNSET_DEPTH);
        }
        physicalEnd = first + vertices;
    }

    public void finish(int vertices) {
        if (vertices == physicalEnd) return;
        int start = size;
        reserve(size + vertices - physicalEnd);
        for (int vertex = physicalEnd; vertex < vertices; vertex++) indices[size++] = vertex;
        Arrays.fill(depths, start / 3, size / 3, UNSET_DEPTH);
        physicalEnd = vertices;
    }

    private void reserve(int count) {
        if (indices.length < count) {
            indices = Arrays.copyOf(indices, Math.min(MAX_CORNERS, Math.max(count, indices.length * 2)));
            depths = Arrays.copyOf(depths, indices.length / 3);
        }
    }

    public void expand(ByteBuffer buffer, int base, int vertices) {
        // Each physical vertex is written at first use, so reverse expansion cannot overwrite an earlier source.
        for (int i = sizeWithTail(vertices) - 1; i >= 0; i--) {
            int from = base + corner(i) * STRIDE;
            int to = base + i * STRIDE;
            if (from == to) continue;
            for (int offset = 0; offset < STRIDE; offset += Integer.BYTES) {
                buffer.putInt(to + offset, buffer.getInt(from + offset));
            }
        }
    }

    public Vector3f[] sortingPoints(ByteBuffer buffer, int base, int vertices) {
        Vector3f[] result = new Vector3f[sizeWithTail(vertices) / 3];
        for (int i = 0; i < result.length; i++) result[i] = center(buffer, base, i * 3, new Vector3f());
        return result;
    }

    public int writeIndices(ByteBuffer buffer, int base, int offset, VertexFormat.IndexType type, VertexSorting sorting) {
        if (sorting == null) {
            writeRange(buffer, offset, type, 0, size);
            return 0;
        }
        if (sorting != VertexSorting.DISTANCE_TO_ORIGIN) {
            for (int triangle : sorting.sort(sortingPoints(buffer, base, physicalEnd))) {
                offset = writeRange(buffer, offset, type, triangle * 3, triangle * 3 + 3);
            }
            writeRange(buffer, offset, type, size - size % 3, size);
            return size / 3;
        }

        int triangles = size / 3;
        if (order.length < triangles) {
            order = new long[triangles];
            starts = new int[triangles + 1];
        }
        int groups = 0, previous = 0;
        Vector3f point = null;
        for (int i = 0; i < triangles; i++) {
            int depth = depths[i];
            if (depth == UNSET_DEPTH) {
                if (point == null) point = new Vector3f();
                center(buffer, base, i * 3, point);
                depth = depthBits(point.x, point.y, point.z);
            }
            if (groups > 0 && depth == previous) continue;
            previous = depth;
            starts[groups] = i * 3;
            int orderedDepth = depth ^ ((depth >> 31) & Integer.MAX_VALUE);
            order[groups] = ((long) ~orderedDepth << 32) | groups;
            groups++;
        }
        if (groups > 0) {
            starts[groups] = triangles * 3;
            Arrays.sort(order, 0, groups);
            for (int i = 0; i < groups; i++) {
                int group = (int) order[i];
                offset = writeRange(buffer, offset, type, starts[group], starts[group + 1]);
            }
        }
        writeRange(buffer, offset, type, triangles * 3, size);
        return groups;
    }

    static int depthBits(float x, float y, float z) {
        return Float.floatToIntBits(ORIGIN.distanceSquared(x, y, z));
    }

    private Vector3f center(ByteBuffer buffer, int base, int corner, Vector3f into) {
        int a = base + corner(corner) * STRIDE;
        int b = base + corner(corner + 1) * STRIDE;
        int c = base + corner(corner + 2) * STRIDE;
        return TriangleCenter.sortingPoint(into,
                buffer.getFloat(a), buffer.getFloat(a + 4), buffer.getFloat(a + 8),
                buffer.getFloat(b), buffer.getFloat(b + 4), buffer.getFloat(b + 8),
                buffer.getFloat(c), buffer.getFloat(c + 4), buffer.getFloat(c + 8));
    }

    private int corner(int i) { return i < size ? indices[i] : physicalEnd + i - size; }

    private int writeRange(ByteBuffer buffer, int offset, VertexFormat.IndexType type, int start, int end) {
        if (type == VertexFormat.IndexType.SHORT) {
            for (int i = start; i < end; i++, offset += Short.BYTES) buffer.putShort(offset, (short) indices[i]);
        } else {
            for (int i = start; i < end; i++, offset += Integer.BYTES) buffer.putInt(offset, indices[i]);
        }
        return offset;
    }

    static boolean version(ModList mods, String id, String version) {
        return mods.getModContainerById(id).map(mod -> {
            String loaded = mod.getModInfo().getVersion().toString();
            return loaded.equals(version) || loaded.startsWith(version + "+");
        }).orElse(false);
    }

    static final Set<String> EMBEDDIUM = Set.of(
                "me.jellysquid.mods.sodium.mixin.core.render.immediate.consumer.BufferBuilderMixin",
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.BufferBuilderMixin",
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.intrinsics.BufferBuilderMixin",
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.sorting.BufferBuilderMixin");

    private static final class Compatibility {
        private static final boolean ENABLED = validate();

        private static boolean validate() {
            ModList mods = ModList.get();
            if (mods.isLoaded("oculus") || mods.isLoaded("iris") || mods.isLoaded("vulkanmod") || mods.isLoaded("optifine")
                    || TranslucentBatch.class.getClassLoader().getResource("net/optifine/Config.class") != null) return false;
            boolean embeddium = version(mods, "embeddium", "0.3.31");
            boolean modernFix = version(mods, "modernfix", "5.28.9");
            boolean epicFight20155 = version(mods, "epicfight", "20.15.5");
            for (String name : StockRenderTypes.foreignHooks(BufferBuilder.class)) {
                if (name.equals("yesman.epicfight.mixin.client.MixinBufferBuilder")
                        || (epicFight20155 && name.equals("yesman.epicfight.mixin.client.MixinBufferBuilderIris"))
                        || (embeddium && EMBEDDIUM.contains(name))
                        || (modernFix && name.equals("org.embeddedt.modernfix.common.mixin.bugfix.buffer_builder_leak.BufferBuilderMixin"))) continue;
                AwakeConfig.LOGGER.info("Indexed translucent geometry unavailable with buffer mixin {}", name);
                return false;
            }
            if (!StockRenderTypes.foreignHooks(MultiBufferSource.BufferSource.class).stream().allMatch(name ->
                    embeddium && name.equals(
                            "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.fast_delegate.BufferSourceMixin"))) return false;
            boolean verified = verifyWriter();
            if (verified) AwakeConfig.LOGGER.info("Indexed translucent geometry verified against the active triangle writer");
            else AwakeConfig.LOGGER.warn("Indexed translucent triangle validation failed. Using expanded vertex submission.");
            return verified;
        }

        private static boolean verifyWriter() {
            BufferBuilder stock = new BufferBuilder(256);
            BufferBuilder indexed = new BufferBuilder(256);
            try {
                if (!(indexed instanceof Buffer target)) return false;
                stock.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                indexed.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
                int[] corners = {0, 1, 2, 0, 2, 3, 0, 2, 1};
                VertexConsumer reference = Embeddium.reference(stock);
                for (int corner : corners) reference.vertex(corner & 1, corner >> 1, corner * 3,
                        0.2F, 0.8F, 1.0F, 0.5F, corner * 0.25F, 0, 0x000A0003, 0xF000E0, 0.6F, -0.8F, 0.2F);
                float[] geometry = new float[4 * 6], uv = new float[4 * 2];
                int[] normals = new int[4];
                for (int i = 0; i < 4; i++) {
                    int start = i * 6;
                    geometry[start] = i & 1;
                    geometry[start + 1] = i >> 1;
                    geometry[start + 2] = i * 3;
                    geometry[start + 3] = 0.6F;
                    geometry[start + 4] = -0.8F;
                    geometry[start + 5] = 0.2F;
                    uv[i * 2] = i * 0.25F;
                    normals[i] = BulkVertices.packNormal(geometry, start);
                }
                ByteBuffer packed = ByteBuffer.allocateDirect(4 * STRIDE).order(ByteOrder.nativeOrder());
                int end = BulkVertices.pack(packed, 0, new int[]{0, 1, 2, 3}, new int[]{0, 2, 4, 6}, geometry, normals, uv,
                        BulkVertices.color(0.2F, 0.8F, 1.0F, 0.5F), 0xF000E0, 0x000A0003);
                BulkVertices.submit(indexed, packed, end);
                target.awake$appendIndexedGeometry(4, corners, corners.length, null);
                stock.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
                indexed.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
                var expected = stock.end();
                try {
                    var actual = indexed.end();
                    try {
                        var actualIndices = actual.indexBuffer();
                        var expectedIndices = expected.indexBuffer();
                        var actualVertices = actual.vertexBuffer();
                        var expectedVertices = expected.vertexBuffer();
                        if (expected.drawState().indexCount() != corners.length || actual.drawState().vertexCount() != 4
                                || actual.drawState().indexCount() != corners.length || actual.drawState().sequentialIndex()) return false;
                        for (int i = 0; i < corners.length; i++) {
                            int stockCorner = Short.toUnsignedInt(expectedIndices.getShort(i * Short.BYTES));
                            int compact = Short.toUnsignedInt(actualIndices.getShort(i * Short.BYTES));
                            if (compact != corners[stockCorner]) return false;
                            for (int j = 0; j < STRIDE - 1; j++) {
                                if (actualVertices.get(compact * STRIDE + j) != expectedVertices.get(stockCorner * STRIDE + j)) return false;
                            }
                        }
                        return true;
                    } finally {
                        actual.release();
                    }
                } finally {
                    expected.release();
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                AwakeConfig.LOGGER.warn("Could not verify indexed translucent triangle submission", failure);
                return false;
            } finally {
                stock.discard();
                indexed.discard();
            }
        }

    }

    record Embeddium(Class<?> type, Method owner, Method delegate, Field written) {
        private static final Embeddium INSTANCE = find();

        static BufferBuilder builder(VertexConsumer consumer) {
            if (INSTANCE == null || consumer.getClass() != INSTANCE.type) return null;
            try {
                if (INSTANCE.written.getInt(consumer) != 0) return null;
                return (BufferBuilder) INSTANCE.owner.invoke(consumer);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return null;
            }
        }

        static BufferBuilder owner(VertexConsumer consumer) {
            if (INSTANCE == null || consumer.getClass() != INSTANCE.type) return null;
            try {
                return (BufferBuilder) INSTANCE.owner.invoke(consumer);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return null;
            }
        }

        static VertexConsumer reference(BufferBuilder builder) throws ReflectiveOperationException {
            if (INSTANCE == null) return builder;
            Object consumer = INSTANCE.delegate.invoke(builder);
            return consumer instanceof VertexConsumer delegate ? delegate : builder;
        }

        private static Embeddium find() {
            if (!version(ModList.get(), "embeddium", "0.3.31")) return null;
            try {
                Class<?> type = Class.forName("me.jellysquid.mods.sodium.client.render.vertex.buffer.SodiumBufferBuilder", false,
                        TranslucentBatch.class.getClassLoader());
                // Oculus 1.8.0 skips endVertex extensions for the plain NEW_ENTITY layout checked by BulkVertices.
                var hooks = StockRenderTypes.foreignHooks(type);
                if (!hooks.isEmpty() && !(version(ModList.get(), "oculus", "1.8.0") && hooks.equals(Set.of(
                        "net.irisshaders.iris.compat.sodium.mixin.vertex_format.MixinSodiumBufferBuilder")))) return null;
                Field written = type.getDeclaredField("writtenAttributes");
                return written.trySetAccessible() ? new Embeddium(type, type.getMethod("getOriginalBufferBuilder"),
                        BufferBuilder.class.getMethod("sodium$getDelegate"), written) : null;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
    }
}
