// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TriangleCenterTest {
    @Test
    void reusesAllCentersOfAFullyLayeredBiped() {
        var scratch = new TriangleCenter.Scratch();
        for (int frame = 0; frame < 2; frame++) {
            scratch.begin();
            for (int i = 0; i < 472; i++) scratch.take();
            assertEquals(frame * 472, scratch.reused());
        }
    }

    @Test
    void reusesScratchWithoutChangingPointsHeldByASavedSort() {
        var scratch = new TriangleCenter.Scratch();
        scratch.begin();
        var first = scratch.take();
        var other = scratch.take();
        assertNotSame(first, other);
        scratch.begin();
        assertSame(first, scratch.take());
        assertEquals(1, scratch.reused());
        TriangleCenter.sortingPoint(first, 0, 0, 0, 1, 0, 0, 0, 1, 0);
        scratch.detach();
        scratch.begin();
        var next = scratch.take();
        assertNotSame(first, next);
        assertEquals(0, scratch.reused());
        TriangleCenter.sortingPoint(next, 1, 0, 0, 2, 0, 0, 1, 1, 0);
        assertEquals(new Vector3f(0.5F, 0.5F, 0), first);
        assertEquals(new Vector3f(1.5F, 0.5F, 0), next);
    }
    @Test
    void retainsEdgeOrderAndRoundedDistances() {
        assertEquals(new Vector3f(0.5F, 0.5F, 0), TriangleCenter.sortingPoint(0, 0, 0, 1, 0, 0, 0, 1, 0));
        assertEquals(new Vector3f(1, 1, 1), TriangleCenter.sortingPoint(1, 1, 1, 1, 1, 1, 1, 1, 1));
        assertEquals(new Vector3f(1, 0, 0.5F), TriangleCenter.sortingPoint(0, 0, 0, 2, 0, 1, 0, -0.0001F, 0));
        Random random = new Random(20_14_17);
        for (int i = 0; i < 1024; i++) {
            Vector3f[] p = new Vector3f[3];
            for (int j = 0; j < 3; j++) p[j] = new Vector3f(random.nextFloat(), random.nextFloat(), random.nextFloat());
            int edge = 0;
            float longest = p[0].distance(p[1]);
            for (int j = 1; j < 3; j++) {
                Vector3f d = new Vector3f(p[j]).sub(p[(j + 1) % 3]);
                float length = (float) Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
                if (length > longest) { longest = length; edge = j; }
            }
            Vector3f expected = new Vector3f(p[edge]).add(p[(edge + 1) % 3]).mul(0.5F);
            assertEquals(expected, TriangleCenter.sortingPoint(p[0].x, p[0].y, p[0].z, p[1].x, p[1].y, p[1].z,
                    p[2].x, p[2].y, p[2].z));
        }
    }

    @Test
    void primitiveDepthBitsMatchVector3fSortingPointBitForBit() {
        Random random = new Random(1800);
        Vector3f tmp = new Vector3f();
        for (int i = 0; i < 2048; i++) {
            float x0 = (random.nextFloat() - 0.5F) * 64, y0 = (random.nextFloat() - 0.5F) * 64, z0 = (random.nextFloat() - 0.5F) * 64;
            float x1 = (random.nextFloat() - 0.5F) * 64, y1 = (random.nextFloat() - 0.5F) * 64, z1 = (random.nextFloat() - 0.5F) * 64;
            float x2 = (random.nextFloat() - 0.5F) * 64, y2 = (random.nextFloat() - 0.5F) * 64, z2 = (random.nextFloat() - 0.5F) * 64;
            TriangleCenter.sortingPoint(tmp, x0, y0, z0, x1, y1, z1, x2, y2, z2);
            assertEquals(TranslucentBatch.depthBits(tmp.x, tmp.y, tmp.z),
                    TriangleCenter.depthBits(x0, y0, z0, x1, y1, z1, x2, y2, z2));
        }
        // Edge ties and coincident vertices
        TriangleCenter.sortingPoint(tmp, 0, 0, 0, 1, 0, 0, 0, 1, 0);
        assertEquals(TranslucentBatch.depthBits(tmp.x, tmp.y, tmp.z),
                TriangleCenter.depthBits(0, 0, 0, 1, 0, 0, 0, 1, 0));
        TriangleCenter.sortingPoint(tmp, 2, 2, 2, 2, 2, 2, 2, 2, 2);
        assertEquals(TranslucentBatch.depthBits(tmp.x, tmp.y, tmp.z),
                TriangleCenter.depthBits(2, 2, 2, 2, 2, 2, 2, 2, 2));
        assertTrue(TriangleCenter.depthBits(Float.NaN, 0, 0, 1, 0, 0, 0, 1, 0) >= 0x7f800000);
        assertTrue(TriangleCenter.depthBits(Float.POSITIVE_INFINITY, 0, 0, 1, 0, 0, 0, 1, 0) >= 0x7f800000);
    }

    @Test
    void depthBitsMatchExactSqrtAcrossRandomNearTiesOverflowAndNonFinite() {
        Random random = new Random(20_15_50);
        Vector3f tmp = new Vector3f();
        for (int i = 0; i < 20_000; i++) {
            float x0 = (random.nextFloat() - 0.5F) * 128, y0 = (random.nextFloat() - 0.5F) * 128, z0 = (random.nextFloat() - 0.5F) * 128;
            float x1 = (random.nextFloat() - 0.5F) * 128, y1 = (random.nextFloat() - 0.5F) * 128, z1 = (random.nextFloat() - 0.5F) * 128;
            float x2 = (random.nextFloat() - 0.5F) * 128, y2 = (random.nextFloat() - 0.5F) * 128, z2 = (random.nextFloat() - 0.5F) * 128;
            TriangleCenter.sortingPoint(tmp, x0, y0, z0, x1, y1, z1, x2, y2, z2);
            assertEquals(TranslucentBatch.depthBits(tmp.x, tmp.y, tmp.z),
                    TriangleCenter.depthBits(x0, y0, z0, x1, y1, z1, x2, y2, z2));
        }

        // Near-tie edge lengths differing by 1..8 ULPs around several scales
        for (float base : new float[]{1.0F, 2.0F, 4.0F, 1.0E-18F, 1.0E18F, Float.MIN_NORMAL}) {
            float ulp = Math.ulp(base);
            for (int d1 = -8; d1 <= 8; d1++) {
                for (int d2 = -8; d2 <= 8; d2++) {
                    float a = base;
                    float b = base + d1 * ulp;
                    float c = base + d2 * ulp;
                    assertDepthBitsMatch(0, 0, 0, a, 0, 0, 0, b, 0);
                    assertDepthBitsMatch(0, 0, 0, a, 0, 0, 0, b, c);
                    assertDepthBitsMatch(0, 0, 0, a, c, 0, b, 0, 0);
                }
            }
        }

        // Exact ties: equilateral, isosceles right, degenerate coincident vertices
        float h = (float) (Math.sqrt(3.0) * 0.5);
        assertDepthBitsMatch(0, 0, 0, 1, 0, 0, 0.5F, h, 0);
        assertDepthBitsMatch(0, 0, 0, 1, 0, 0, 0, 1, 0);
        assertDepthBitsMatch(3, -2, 5, 3, -2, 5, 3, -2, 5);
        assertDepthBitsMatch(0, 0, 0, 1, 0, 0, 1, 0, 0);

        // Squared-length overflow and non-finite coordinates in each vertex
        assertDepthBitsMatch(0, 0, 0, 1.0E20F, 0, 0, 0, 1.0E20F, 0);
        assertDepthBitsMatch(0, 0, 0, 1.0E20F, 0, 0, 0, 1.0F, 0);
        assertDepthBitsMatch(1.0E20F, 0, 0, 0, 1.0E20F, 0, 0, 0, 1.0E20F);
        float[] specials = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (float s : specials) {
            assertDepthBitsMatch(s, 0, 0, 1, 0, 0, 0, 1, 0);
            assertDepthBitsMatch(0, 0, 0, s, 0, 0, 0, 1, 0);
            assertDepthBitsMatch(0, 0, 0, 1, 0, 0, s, 1, 0);
            assertDepthBitsMatch(0, s, 0, 1, 0, 0, 0, 1, 0);
            assertDepthBitsMatch(0, 0, 0, 1, 0, s, 0, 1, 0);
            assertDepthBitsMatch(0, 0, 0, 1, 0, 0, 0, 1, s);
        }
    }

    private static void assertDepthBitsMatch(float x0, float y0, float z0, float x1, float y1, float z1,
                                             float x2, float y2, float z2) {
        Vector3f tmp = TriangleCenter.sortingPoint(x0, y0, z0, x1, y1, z1, x2, y2, z2);
        assertEquals(TranslucentBatch.depthBits(tmp.x, tmp.y, tmp.z),
                TriangleCenter.depthBits(x0, y0, z0, x1, y1, z1, x2, y2, z2));
    }

    @Test
    void acceptsEpicFight20155BufferBuilderHooksAndRejectsUnknown() {
        assertTrue(TriangleCenter.stockBuilderHooks(java.util.Set.of("yesman.epicfight.mixin.client.MixinBufferBuilder")));
        assertTrue(TriangleCenter.stockBuilderHooks(java.util.Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilder",
                "yesman.epicfight.mixin.client.MixinBufferBuilderIris")));
        assertFalse(TriangleCenter.stockBuilderHooks(java.util.Set.of()));
        assertFalse(TriangleCenter.stockBuilderHooks(java.util.Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilderIris")));
        assertFalse(TriangleCenter.stockBuilderHooks(java.util.Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilder",
                "com.example.ForeignBufferMixin")));
    }
}
