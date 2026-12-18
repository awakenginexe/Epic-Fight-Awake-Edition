// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.client.model.transformer.VanillaModelTransformer.VanillaMeshPartDefinition;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranslucentBatchTest {
    @Test
    void mixedBatchesPreserveTheStockOrderAndExpandForSavedStates() {
        var physical = new Vector3f[]{
                new Vector3f(0, 0, 3), new Vector3f(1, 0, 3), new Vector3f(1, 1, 3),
                new Vector3f(0, 0, 3), new Vector3f(1, 0, 3), new Vector3f(1, 1, 3), new Vector3f(0, 1, 3),
                new Vector3f(0, 0, 10), new Vector3f(1, 0, 10), new Vector3f(1, 1, 10)};
        int[] quad = {0, 1, 2, 0, 2, 3};
        int[] submitted = {0, 1, 2, 3, 4, 5, 3, 5, 6, 7, 8, 9};
        int stride = BulkVertices.STRIDE;
        var buffer = ByteBuffer.allocate(submitted.length * stride + submitted.length * Integer.BYTES).order(ByteOrder.nativeOrder());
        for (int i = 0; i < physical.length; i++) {
            var point = physical[i];
            int start = i * stride;
            buffer.putFloat(start, point.x).putFloat(start + 4, point.y).putFloat(start + 8, point.z);
            buffer.putInt(start + 12, 0xAAFFAB00 + i);
        }
        var expectedCenters = new Vector3f[submitted.length / 3];
        for (int i = 0; i < expectedCenters.length; i++) {
            var a = physical[submitted[i * 3]];
            var b = physical[submitted[i * 3 + 1]];
            var c = physical[submitted[i * 3 + 2]];
            expectedCenters[i] = TriangleCenter.sortingPoint(a.x, a.y, a.z, b.x, b.y, b.z, c.x, c.y, c.z);
        }
        var batch = new TranslucentBatch();
        batch.append(3, 4, quad, quad.length, null);
        batch.finish(physical.length);
        assertEquals(submitted.length, batch.size());
        for (var sorting : List.of(VertexSorting.DISTANCE_TO_ORIGIN, VertexSorting.ORTHOGRAPHIC_Z)) {
            int offset = submitted.length * stride;
            int keys = batch.writeIndices(buffer, 0, offset, VertexFormat.IndexType.INT, sorting);
            if (sorting == VertexSorting.DISTANCE_TO_ORIGIN) assertEquals(2, keys);
            for (int triangle : sorting.sort(expectedCenters)) {
                for (int i = 0; i < 3; i++, offset += Integer.BYTES) {
                    assertEquals(submitted[triangle * 3 + i], buffer.getInt(offset));
                }
            }
        }
        batch.expand(buffer, 0, physical.length);
        for (int i = 0; i < submitted.length; i++) {
            assertEquals(0xAAFFAB00 + submitted[i], buffer.getInt(i * stride + 12));
        }
    }

    @Test
    void oversizedOrdinaryTailExpandsWithoutEnlargingTheIndexBatch() {
        var batch = new TranslucentBatch();
        int[] quad = {0, 1, 2, 0, 2, 3};
        batch.append(0, 4, quad, quad.length, null);
        int limit = TranslucentBatch.MAX_CORNERS;
        assertFalse(batch.fits(limit, 0));
        assertTrue(batch.fits(limit - 2, 0));
        int stride = BulkVertices.STRIDE;
        var data = ByteBuffer.allocate((limit + 2) * stride).order(ByteOrder.nativeOrder());
        data.putInt(3 * stride, 314);
        data.putInt((limit - 1) * stride, 926);
        batch.expand(data, 0, limit);
        assertEquals(314, data.getInt(5 * stride));
        assertEquals(926, data.getInt((limit + 1) * stride));
        assertEquals(6, batch.size());
    }

    @Test
    void visibleTopologyReusesQuadEdgesAndTracksPartVisibility() {
        var a = new VertexBuilder(0, 0, 0);
        var b = new VertexBuilder(1, 1, 0);
        var c = new VertexBuilder(2, 2, 0);
        var d = new VertexBuilder(3, 3, 0);
        var overlay = new VertexBuilder(4, 0, 1);
        var mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{0F, 0F, 8F, 1F, 0F, 8F, 1F, 1F, 8F, 0F, 1F, 8F, 5F, 5F, 5F},
                "normals", new Number[]{0F, 0F, 1F, 1F, 0F, 0F},
                "uvs", new Number[]{0F, 0F, 1F, 0F, 1F, 1F, 0F, 1F},
                "weights", new Number[]{1F}, "vcounts", new Number[]{1, 1, 1, 1, 1},
                "vindices", new Number[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0}),
                Map.of(VanillaMeshPartDefinition.of("base"), List.of(a, b, c, a, c, d),
                        VanillaMeshPartDefinition.of("overlay"), List.of(overlay, overlay, overlay)), null, null);
        var layout = new RetainedGeometry(part -> true).layout(mesh);
        assertNotNull(layout);
        var geometry = layout.translucent();
        mesh.getPart("overlay").setHidden(true);
        geometry.selectVisibleParts();
        assertEquals(4, geometry.vertexCount);
        assertEquals(6, geometry.cornerCount);
        assertEquals(5, geometry.edgeCount);
        assertTrue(geometry.sampleCount < layout.samples.length);
        float[] positions = new float[layout.samples.length * 6];
        for (int i = 0; i < layout.samples.length; i++) {
            System.arraycopy(mesh.positions(), layout.samples[i].position * 3, positions, i * 6, 3);
        }
        var depths = geometry.depths(positions);
        assertEquals(TranslucentBatch.depthBits(0.5F, 0.5F, 8), depths[0]);
        assertEquals(depths[0], depths[1]);
        mesh.getPart("overlay").setHidden(false);
        geometry.selectVisibleParts();
        assertEquals(9, geometry.cornerCount);
        assertEquals(layout.samples.length, geometry.sampleCount);
    }
}
