// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Previous order is only a hint. A different mesh, view or actor in the slot is always safe. */
public final class TriangleOrder implements VertexSorting {
    public static final int MAX_TRIANGLES = 16384;
    static final int SLOT_COUNT = 256;
    private static final TriangleOrder[] SLOTS = new TriangleOrder[SLOT_COUNT];
    private static int frame, next;
    private int[] order = new int[0];
    private int[] depths = new int[0];
    private long[] keys = new long[0];

    public static VertexSorting nextDraw() {
        if (frame != FrameClock.frame()) {
            frame = FrameClock.frame();
            next = 0;
        }
        if (next == SLOTS.length) return DISTANCE_TO_ORIGIN;
        int slot = next++;
        if (SLOTS[slot] == null) SLOTS[slot] = new TriangleOrder();
        return SLOTS[slot];
    }

    @Override public int[] sort(Vector3f[] points) {
        int count = points.length;
        if (count > MAX_TRIANGLES) return DISTANCE_TO_ORIGIN.sort(points);
        ensureScratch(count);

        // Finite squared distances are nonnegative. The original index breaks ties.
        for (int i = 0; i < count; i++) {
            int index = order[i];
            Vector3f p = points[index];
            int depth = TranslucentBatch.depthBits(p.x, p.y, p.z);
            // Embeddium compares with float operators, whose NaN behavior differs from Float.compare.
            if (depth >= 0x7f800000) return DISTANCE_TO_ORIGIN.sort(points);
            keys[i] = ((long) ~depth << 32) | index;
        }
        sortKeys(count);
        for (int i = 0; i < count; i++) order[i] = (int) keys[i];
        return order;
    }

    /**
     * Reads triangle vertex positions directly from the backing direct ByteBuffer, computes exact
     * {@link TriangleCenter} rounded midpoints and depths, sorts far-to-near with original-index tie breaks,
     * and writes triangle indices directly without allocating {@code Vector3f[]}, {@code FloatBuffer}, or consumers.
     * Returns {@code false} without modifying the index region if fallback to {@link #DISTANCE_TO_ORIGIN} is needed.
     */
    public boolean sortAndWriteDirect(ByteBuffer buffer, int vertexBase, int indexOffset,
                                      int count, int stride, VertexFormat.IndexType indexType) {
        if (count < 0 || count > MAX_TRIANGLES || buffer == null || !buffer.isDirect()
                || stride < 12 || (stride & 3) != 0 || buffer.order() != ByteOrder.nativeOrder()) {
            return false;
        }
        if (count == 0) return true;
        int indexBytes = indexType == VertexFormat.IndexType.SHORT ? Short.BYTES : Integer.BYTES;
        long vertexEnd = (long) vertexBase + (long) count * 3L * stride;
        long indexEnd = (long) indexOffset + (long) count * 3L * indexBytes;
        if (vertexBase < 0 || indexOffset < 0 || vertexEnd > buffer.capacity() || indexEnd > buffer.capacity()
                || indexOffset < vertexEnd) {
            return false;
        }
        ensureScratch(count);
        long a = MemoryUtil.memAddress(buffer, vertexBase);
        int triStride = stride * 3;
        int stride2 = stride * 2;
        for (int idx = 0; idx < count; idx++) {
            long b = a + stride;
            long c = a + stride2;
            float x0 = MemoryUtil.memGetFloat(a);
            float y0 = MemoryUtil.memGetFloat(a + 4);
            float z0 = MemoryUtil.memGetFloat(a + 8);
            float x1 = MemoryUtil.memGetFloat(b);
            float y1 = MemoryUtil.memGetFloat(b + 4);
            float z1 = MemoryUtil.memGetFloat(b + 8);
            float x2 = MemoryUtil.memGetFloat(c);
            float y2 = MemoryUtil.memGetFloat(c + 4);
            float z2 = MemoryUtil.memGetFloat(c + 8);
            int depth = TriangleCenter.depthBits(x0, y0, z0, x1, y1, z1, x2, y2, z2);
            if (depth >= 0x7f800000) return false;
            depths[idx] = ~depth;
            a += triStride;
        }
        for (int i = 0; i < count; i++) {
            int index = order[i];
            keys[i] = ((long) depths[index] << 32) | index;
        }
        sortKeys(count);
        long dst = MemoryUtil.memAddress(buffer, indexOffset);
        if (indexType == VertexFormat.IndexType.SHORT) {
            for (int i = 0; i < count; i++) {
                int tri = (int) keys[i];
                order[i] = tri;
                int v = tri * 3;
                MemoryUtil.memPutShort(dst, (short) v);
                MemoryUtil.memPutShort(dst + 2, (short) (v + 1));
                MemoryUtil.memPutShort(dst + 4, (short) (v + 2));
                dst += 6;
            }
        } else {
            for (int i = 0; i < count; i++) {
                int tri = (int) keys[i];
                order[i] = tri;
                int v = tri * 3;
                MemoryUtil.memPutInt(dst, v);
                MemoryUtil.memPutInt(dst + 4, v + 1);
                MemoryUtil.memPutInt(dst + 8, v + 2);
                dst += 12;
            }
        }
        return true;
    }

    /** Materializes exact {@link TriangleCenter} sorting points lazily for {@code getSortState()} or fallback paths. */
    public static Vector3f[] materializeCenters(ByteBuffer buffer, int vertexBase, int count, int stride) {
        if (count <= 0 || buffer == null || !buffer.isDirect()) return new Vector3f[0];
        Vector3f[] result = new Vector3f[count];
        long baseAddress = MemoryUtil.memAddress(buffer, vertexBase);
        int triStride = stride * 3;
        for (int i = 0; i < count; i++) {
            long a = baseAddress + (long) i * triStride;
            long b = a + stride;
            long c = b + stride;
            result[i] = TriangleCenter.sortingPoint(
                    MemoryUtil.memGetFloat(a), MemoryUtil.memGetFloat(a + 4), MemoryUtil.memGetFloat(a + 8),
                    MemoryUtil.memGetFloat(b), MemoryUtil.memGetFloat(b + 4), MemoryUtil.memGetFloat(b + 8),
                    MemoryUtil.memGetFloat(c), MemoryUtil.memGetFloat(c + 4), MemoryUtil.memGetFloat(c + 8));
        }
        return result;
    }

    private void ensureScratch(int count) {
        if (order.length != count) {
            order = new int[count];
            keys = new long[count];
            for (int i = 0; i < count; i++) order[i] = i;
        }
        if (depths.length < count) {
            depths = new int[count];
        }
    }

    private void sortKeys(int count) {
        int budget = count * 2;
        for (int i = 1; i < count; i++) {
            long key = keys[i];
            if (key >= keys[i - 1]) continue;
            int j = i;
            do {
                keys[j] = keys[j - 1];
                j--;
            } while (j > 0 && key < keys[j - 1]);
            keys[j] = key;
            if ((budget -= i - j) < 0) {
                Arrays.sort(keys, 0, count);
                break;
            }
        }
    }
}
