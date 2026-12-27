// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TriangleOrderTest {
    @Test
    void segmentProbeRejectsAChangedComparator() {
        assertTrue(OculusSegmentSort.matchesOriginOrder(VertexSorting.DISTANCE_TO_ORIGIN));
        assertFalse(OculusSegmentSort.matchesOriginOrder(VertexSorting.ORTHOGRAPHIC_Z));
    }

    @Test
    void matchesStockAcrossFramesIncludingOverlapsAndChangesInDrawOrder() {
        Random random = new Random(4604);
        TriangleOrder order = new TriangleOrder();
        for (int n : new int[]{0, 1, 236, 472, 15, 1024, 1025, 2048}) {
            Vector3f[] centers = new Vector3f[n];
            Arrays.setAll(centers, i -> new Vector3f(i % 7, 0, random.nextFloat()));
            for (int frame = 0; frame < 32; frame++) {
                for (int i = 0; i < n; i++) {
                    if (frame % 4 == 1) centers[i].set(0, 0, i);
                    if (frame % 4 == 2) centers[i].set(0, 0, n - i);
                    if (frame % 4 == 3) centers[i].set(0, 0, i % 3);
                }
                if (n > 8 && frame == 31) {
                    centers[1].z = Float.NaN;
                    centers[2].z = Float.POSITIVE_INFINITY;
                    centers[5].set(centers[4]);
                }
                assertArrayEquals(VertexSorting.DISTANCE_TO_ORIGIN.sort(centers), order.sort(centers));
            }
        }
    }

    @Test
    void directPrimitiveSortMatchesStockAcrossFormatsOffsetsTiesAndIndexTypes() {
        Random random = new Random(20_18_00);
        int stride = BulkVertices.STRIDE;
        TriangleOrder order = new TriangleOrder();
        for (VertexFormat.IndexType indexType : new VertexFormat.IndexType[]{VertexFormat.IndexType.SHORT, VertexFormat.IndexType.INT}) {
            int indexBytes = indexType == VertexFormat.IndexType.SHORT ? Short.BYTES : Integer.BYTES;
            for (int base : new int[]{0, 72, 360}) {
                for (int n : new int[]{0, 1, 2, 17, 236, 472, 1024, 2048}) {
                    int vertexBytes = n * 3 * stride;
                    int indexOffset = base + vertexBytes;
                    ByteBuffer buf = ByteBuffer.allocateDirect(indexOffset + n * 3 * indexBytes + 16).order(ByteOrder.nativeOrder());
                    Vector3f[] expectedCenters = new Vector3f[n];
                    for (int t = 0; t < n; t++) {
                        int triBase = base + t * 3 * stride;
                        float x0 = (t % 5 == 0) ? 1.0F : (random.nextFloat() - 0.5F) * 20;
                        float y0 = (t % 5 == 0) ? 2.0F : (random.nextFloat() - 0.5F) * 20;
                        float z0 = (t % 5 == 0) ? 3.0F : (random.nextFloat() - 0.5F) * 20;
                        float x1 = x0 + (t % 5 == 0 ? 1.0F : random.nextFloat());
                        float y1 = y0 + (t % 5 == 0 ? 0.0F : random.nextFloat());
                        float z1 = z0 + (t % 5 == 0 ? 0.0F : random.nextFloat());
                        float x2 = x0 + (t % 5 == 0 ? 0.0F : random.nextFloat());
                        float y2 = y0 + (t % 5 == 0 ? 1.0F : random.nextFloat());
                        float z2 = z0 + (t % 5 == 0 ? 0.0F : random.nextFloat());
                        buf.putFloat(triBase, x0).putFloat(triBase + 4, y0).putFloat(triBase + 8, z0);
                        buf.putFloat(triBase + stride, x1).putFloat(triBase + stride + 4, y1).putFloat(triBase + stride + 8, z1);
                        buf.putFloat(triBase + 2 * stride, x2).putFloat(triBase + 2 * stride + 4, y2).putFloat(triBase + 2 * stride + 8, z2);
                        expectedCenters[t] = TriangleCenter.sortingPoint(x0, y0, z0, x1, y1, z1, x2, y2, z2);
                    }
                    assertArrayEquals(expectedCenters, TriangleOrder.materializeCenters(buf, base, n, stride));
                    assertTrue(order.sortAndWriteDirect(buf, base, indexOffset, n, stride, indexType));

                    int[] expected = VertexSorting.DISTANCE_TO_ORIGIN.sort(expectedCenters);
                    for (int i = 0; i < n; i++) {
                        int baseIdx = expected[i] * 3;
                        for (int k = 0; k < 3; k++) {
                            int pos = indexOffset + (i * 3 + k) * indexBytes;
                            int actual = indexType == VertexFormat.IndexType.SHORT
                                    ? Short.toUnsignedInt(buf.getShort(pos))
                                    : buf.getInt(pos);
                            assertEquals(baseIdx + k, actual, "mismatch at tri " + i + " corner " + k);
                        }
                    }
                }
            }
        }
    }

    @Test
    void directPrimitiveSortDeclinesNonFiniteAndOversizeWithoutMutatingIndices() {
        int stride = BulkVertices.STRIDE;
        TriangleOrder order = new TriangleOrder();
        int n = 4;
        int indexOffset = n * 3 * stride;
        ByteBuffer buf = ByteBuffer.allocateDirect(indexOffset + n * 3 * Short.BYTES).order(ByteOrder.nativeOrder());
        for (int i = 0; i < n * 3; i++) buf.putShort(indexOffset + i * 2, (short) 0x5A5A);
        buf.putFloat(stride * 3, Float.NaN);
        assertFalse(order.sortAndWriteDirect(buf, 0, indexOffset, n, stride, VertexFormat.IndexType.SHORT));
        for (int i = 0; i < n * 3; i++) {
            assertEquals((short) 0x5A5A, buf.getShort(indexOffset + i * 2));
        }
        buf.putFloat(stride * 3, Float.POSITIVE_INFINITY);
        assertFalse(order.sortAndWriteDirect(buf, 0, indexOffset, n, stride, VertexFormat.IndexType.SHORT));
        assertFalse(order.sortAndWriteDirect(buf, 0, indexOffset, TriangleOrder.MAX_TRIANGLES + 1, stride, VertexFormat.IndexType.SHORT));
    }

    @Test
    void provides256DistinctDrawSlotsPerFrameBeforeFallingBack() {
        FrameClock.advance();
        VertexSorting first = TriangleOrder.nextDraw();
        assertTrue(first instanceof TriangleOrder);
        for (int i = 1; i < TriangleOrder.SLOT_COUNT; i++) {
            VertexSorting slot = TriangleOrder.nextDraw();
            assertTrue(slot instanceof TriangleOrder);
            assertNotSame(first, slot);
        }
        assertSame(VertexSorting.DISTANCE_TO_ORIGIN, TriangleOrder.nextDraw());
        FrameClock.advance();
        assertSame(first, TriangleOrder.nextDraw());
    }
}
