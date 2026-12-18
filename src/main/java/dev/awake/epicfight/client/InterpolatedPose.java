// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import yesman.epicfight.api.utils.math.OpenMatrix4f;

final class InterpolatedPose {
    private OpenMatrix4f[] start, end;
    boolean constant;
    private boolean safe;

    InterpolatedPose(int joints) {
        start = OpenMatrix4f.allocateMatrixArray(joints);
        end = OpenMatrix4f.allocateMatrixArray(joints);
    }

    void start(OpenMatrix4f[] pose) { copy(pose, start); }

    void advance() {
        OpenMatrix4f[] previous = start;
        start = end;
        end = previous;
    }

    void end(OpenMatrix4f[] pose) {
        copy(pose, end);
        safe = constant = true;
        for (int i = 0; i < end.length; i++) {
            OpenMatrix4f a = start[i], b = end[i];
            if (!affine(a) || !affine(b)
                    || !closeBasis(a.m00, a.m01, a.m02, b.m00, b.m01, b.m02)
                    || !closeBasis(a.m10, a.m11, a.m12, b.m10, b.m11, b.m12)
                    || !closeBasis(a.m20, a.m21, a.m22, b.m20, b.m21, b.m22)) {
                safe = constant = false;
                return;
            }
            constant &= ChangedPoseBuffer.same(a, b);
        }
    }

    boolean apply(OpenMatrix4f[] pose, float delta) {
        if (!safe || !(delta >= 0 && delta <= 1) || pose.length < end.length) return false;
        if (constant || delta == 0 || delta == 1) {
            OpenMatrix4f[] source = delta == 1 ? end : start;
            for (int i = 0; i < end.length; i++) pose[i] = new OpenMatrix4f(source[i]);
        } else {
            for (int i = 0; i < end.length; i++) {
                OpenMatrix4f out = new OpenMatrix4f();
                lerp(start[i], end[i], delta, out);
                pose[i] = out;
            }
        }
        return true;
    }

    private static void copy(OpenMatrix4f[] from, OpenMatrix4f[] to) {
        for (int i = 0; i < to.length; i++) to[i].load(from[i]);
    }

    private static boolean affine(OpenMatrix4f value) {
        return value.m03 == 0 && value.m13 == 0 && value.m23 == 0 && value.m33 == 1
                && Float.isFinite(value.m30) && Float.isFinite(value.m31) && Float.isFinite(value.m32);
    }

    private static boolean closeBasis(float ax, float ay, float az, float bx, float by, float bz) {
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float length = Math.min(ax * ax + ay * ay + az * az, bx * bx + by * by + bz * bz);
        // Bound the scale error from affine interpolation across large rotations.
        return Float.isFinite(length) && dx * dx + dy * dy + dz * dz <= 0.16F * length;
    }

    private static void lerp(OpenMatrix4f a, OpenMatrix4f b, float t, OpenMatrix4f out) {
        out.m00 = a.m00 + (b.m00 - a.m00) * t;
        out.m01 = a.m01 + (b.m01 - a.m01) * t;
        out.m02 = a.m02 + (b.m02 - a.m02) * t;
        out.m10 = a.m10 + (b.m10 - a.m10) * t;
        out.m11 = a.m11 + (b.m11 - a.m11) * t;
        out.m12 = a.m12 + (b.m12 - a.m12) * t;
        out.m20 = a.m20 + (b.m20 - a.m20) * t;
        out.m21 = a.m21 + (b.m21 - a.m21) * t;
        out.m22 = a.m22 + (b.m22 - a.m22) * t;
        out.m30 = a.m30 + (b.m30 - a.m30) * t;
        out.m31 = a.m31 + (b.m31 - a.m31) * t;
        out.m32 = a.m32 + (b.m32 - a.m32) * t;
        out.m03 = out.m13 = out.m23 = 0;
        out.m33 = 1;
    }
}
