// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import org.joml.Vector3f;
import java.util.Set;

public final class TriangleCenter {
    private TriangleCenter() {}

    public static Vector3f sortingPoint(float x0, float y0, float z0, float x1, float y1, float z1,
                                        float x2, float y2, float z2) {
        return sortingPoint(new Vector3f(), x0, y0, z0, x1, y1, z1, x2, y2, z2);
    }

    public static Vector3f sortingPoint(Vector3f into, float x0, float y0, float z0, float x1, float y1, float z1,
                                        float x2, float y2, float z2) {
        // Keep the rounded lengths and first-edge ties used by Epic Fight 20.15.5.
        float first = length(x1 - x0, y1 - y0, z1 - z0);
        float second = length(x2 - x1, y2 - y1, z2 - z1);
        float last = length(x0 - x2, y0 - y2, z0 - z2);
        if (second > first) {
            if (!(last > second)) return midpoint(into, x1, y1, z1, x2, y2, z2);
        } else if (!(last > first)) {
            return midpoint(into, x0, y0, z0, x1, y1, z1);
        }
        return midpoint(into, x2, y2, z2, x0, y0, z0);
    }

    public static int depthBits(float x0, float y0, float z0, float x1, float y1, float z1,
                                float x2, float y2, float z2) {
        float dx0 = x1 - x0, dy0 = y1 - y0, dz0 = z1 - z0;
        float dx1 = x2 - x1, dy1 = y2 - y1, dz1 = z2 - z1;
        float dx2 = x0 - x2, dy2 = y0 - y2, dz2 = z0 - z2;
        float s0 = dx0 * dx0 + dy0 * dy0 + dz0 * dz0;
        float s1 = dx1 * dx1 + dy1 * dy1 + dz1 * dz1;
        float s2 = dx2 * dx2 + dy2 * dy2 + dz2 * dz2;
        float cx, cy, cz;
        if (s1 > s0) {
            if (s1 - s0 <= s1 * 5.0E-7F) return depthBitsExact(x0, y0, z0, x1, y1, z1, x2, y2, z2, s0, s1, s2);
            if (!(s2 > s1)) {
                cx = (x1 + x2) * 0.5F;
                cy = (y1 + y2) * 0.5F;
                cz = (z1 + z2) * 0.5F;
            } else {
                if (s2 - s1 <= s2 * 5.0E-7F) return depthBitsExact(x0, y0, z0, x1, y1, z1, x2, y2, z2, s0, s1, s2);
                cx = (x2 + x0) * 0.5F;
                cy = (y2 + y0) * 0.5F;
                cz = (z2 + z0) * 0.5F;
            }
        } else if (!(s2 > s0)) {
            cx = (x0 + x1) * 0.5F;
            cy = (y0 + y1) * 0.5F;
            cz = (z0 + z1) * 0.5F;
        } else {
            if (s2 - s0 <= s2 * 5.0E-7F) return depthBitsExact(x0, y0, z0, x1, y1, z1, x2, y2, z2, s0, s1, s2);
            cx = (x2 + x0) * 0.5F;
            cy = (y2 + y0) * 0.5F;
            cz = (z2 + z0) * 0.5F;
        }
        return TranslucentBatch.depthBits(cx, cy, cz);
    }

    private static int depthBitsExact(float x0, float y0, float z0, float x1, float y1, float z1,
                                      float x2, float y2, float z2, float s0, float s1, float s2) {
        float first = (float) Math.sqrt(s0);
        float second = (float) Math.sqrt(s1);
        float last = (float) Math.sqrt(s2);
        float cx, cy, cz;
        if (second > first) {
            if (!(last > second)) {
                cx = (x1 + x2) * 0.5F;
                cy = (y1 + y2) * 0.5F;
                cz = (z1 + z2) * 0.5F;
            } else {
                cx = (x2 + x0) * 0.5F;
                cy = (y2 + y0) * 0.5F;
                cz = (z2 + z0) * 0.5F;
            }
        } else if (!(last > first)) {
            cx = (x0 + x1) * 0.5F;
            cy = (y0 + y1) * 0.5F;
            cz = (z0 + z1) * 0.5F;
        } else {
            cx = (x2 + x0) * 0.5F;
            cy = (y2 + y0) * 0.5F;
            cz = (z2 + z0) * 0.5F;
        }
        return TranslucentBatch.depthBits(cx, cy, cz);
    }

    static int longest(float first, float second, float last) {
        if (second > first) return last > second ? 2 : 1;
        return last > first ? 2 : 0;
    }

    static float length(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static Vector3f midpoint(Vector3f into, float x0, float y0, float z0, float x1, float y1, float z1) {
        return into.set((x0 + x1) * 0.5F, (y0 + y1) * 0.5F, (z0 + z1) * 0.5F);
    }

    public static boolean supportsReuse(Object buffer) {
        return buffer.getClass() == BufferBuilder.class && stockBuilderHooks();
    }

    static boolean stockBuilderHooks() { return ReuseSupport.STOCK; }

    static boolean stockBuilderHooks(Set<String> hooks) {
        return hooks.contains("yesman.epicfight.mixin.client.MixinBufferBuilder")
                && hooks.stream().allMatch(h -> h.equals("yesman.epicfight.mixin.client.MixinBufferBuilder")
                        || h.equals("yesman.epicfight.mixin.client.MixinBufferBuilderIris"));
    }

    private static final class ReuseSupport {
        static final boolean STOCK = stockBuilderHooks(StockRenderTypes.foreignHooks(BufferBuilder.class));
    }

    public interface SortScope {
        void awake$beginSortCenters();
        void awake$endSortCenters();
    }

    public static final class Scratch {
        private static final int CAPACITY = 512;
        private Vector3f[] centers;
        private int next;
        private int reused;

        public void begin() {
            next = 0;
            reused = 0;
        }

        public Vector3f take() {
            if (centers == null) centers = new Vector3f[CAPACITY];
            if (next == centers.length) return new Vector3f();
            if (centers[next] == null) centers[next] = new Vector3f();
            else reused++;
            return centers[next++];
        }

        public int reused() { return reused; }

        /** The current points can outlive the batch when retained by a sort state or a custom sorter. */
        public void detach() {
            centers = null;
        }
    }
}
