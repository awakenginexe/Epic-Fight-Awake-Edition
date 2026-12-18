// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class BoxProjection {
    private static final Vec3[] AABB_AXES = {new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)};

    private BoxProjection() {}

    public static Boolean overlaps(Vec3 axis, Vec3 offset, Vec3[] left, Vec3[] right) {
        double leftDot = maxAbsDot(axis, left);
        double rightDot = maxAbsDot(axis, right);
        if (leftDot < 0 || rightDot < 0) return null;

        // Keep the upstream component rounding and strict comparison at contact.
        double scale = 1.0 / (axis.x * axis.x + axis.y * axis.y + axis.z * axis.z);
        return length(axis, axis.dot(offset), scale) < length(axis, leftDot, scale) + length(axis, rightDot, scale);
    }

    public static Boolean intersectsCandidate(Vec3 center, Vec3[] axes, Vec3[] vertices, AABB bounds) {
        double x = (bounds.maxX - bounds.minX) * 0.5;
        double y = (bounds.maxY - bounds.minY) * 0.5;
        double z = (bounds.maxZ - bounds.minZ) * 0.5;
        double dx = -((float) bounds.minX + x) - center.x;
        double dy = ((float) bounds.minY + y) - center.y;
        double dz = -((float) bounds.minZ + z) - center.z;
        if (!Double.isFinite(x + y + z) || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) return null;
        for (Vec3 axis : axes) {
            Boolean overlap = axisCandidate(axis, vertices, x, y, z, dx, dy, dz);
            if (overlap != Boolean.TRUE) return overlap;
        }
        for (Vec3 axis : AABB_AXES) {
            Boolean overlap = axisCandidate(axis, vertices, x, y, z, dx, dy, dz);
            if (overlap != Boolean.TRUE) return overlap;
        }
        return true;
    }

    private static Boolean axisCandidate(Vec3 axis, Vec3[] vertices, double x, double y, double z,
                                          double dx, double dy, double dz) {
        double left = maxAbsDot(axis, vertices);
        // The four corners and their negatives cover all sign combinations of an axis-aligned box.
        double right = Math.abs(axis.x * x) + Math.abs(axis.y * y) + Math.abs(axis.z * z);
        if (left < 0 || !Double.isFinite(right)) return null;
        double scale = 1.0 / (axis.x * axis.x + axis.y * axis.y + axis.z * axis.z);
        double offset = axis.x * dx + axis.y * dy + axis.z * dz;
        return length(axis, offset, scale) < length(axis, left, scale) + length(axis, right, scale);
    }

    private static double maxAbsDot(Vec3 axis, Vec3[] vertices) {
        double max = -1;
        for (Vec3 vertex : vertices) {
            double dot = Math.abs(axis.dot(vertex));
            if (dot > max) max = dot;
        }
        return max;
    }

    private static double length(Vec3 axis, double dot, double scale) {
        double x = dot * axis.x * scale;
        double y = dot * axis.y * scale;
        double z = dot * axis.z * scale;
        return Math.sqrt(x * x + y * y + z * z);
    }
}
