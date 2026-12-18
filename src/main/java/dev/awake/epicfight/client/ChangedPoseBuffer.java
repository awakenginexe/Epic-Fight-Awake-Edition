// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;

import java.util.Arrays;

public final class ChangedPoseBuffer implements IArrayBufferProxy {
    private final IArrayBufferProxy buffer;
    private final OpenMatrix4f[] current;
    private final OpenMatrix4f[] uploaded;

    public ChangedPoseBuffer(IArrayBufferProxy buffer, OpenMatrix4f[] current) {
        this.buffer = buffer;
        this.current = current;
        uploaded = new OpenMatrix4f[current.length];
    }

    @Override
    public void updateFromTo(int first, int end) {
        int start = first;
        while (start < end && same(current[start], uploaded[start])) start++;
        if (start == end) {
            if (RenderStats.ENABLED) RenderStats.poseUpload(0, end - first);
            return;
        }
        int limit = end;
        while (limit > start + 1 && same(current[limit - 1], uploaded[limit - 1])) limit--;
        buffer.updateFromTo(start, limit);
        for (int i = start; i < limit; i++) {
            if (uploaded[i] == null) uploaded[i] = new OpenMatrix4f();
            uploaded[i].load(current[i]);
        }
        if (RenderStats.ENABLED) RenderStats.poseUpload(limit - start, end - first);
    }

    static boolean same(OpenMatrix4f a, OpenMatrix4f b) {
        return a != null && b != null && bits(a.m00, b.m00) && bits(a.m01, b.m01) && bits(a.m02, b.m02) && bits(a.m03, b.m03)
                && bits(a.m10, b.m10) && bits(a.m11, b.m11) && bits(a.m12, b.m12) && bits(a.m13, b.m13)
                && bits(a.m20, b.m20) && bits(a.m21, b.m21) && bits(a.m22, b.m22) && bits(a.m23, b.m23)
                && bits(a.m30, b.m30) && bits(a.m31, b.m31) && bits(a.m32, b.m32) && bits(a.m33, b.m33);
    }

    private static boolean bits(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }

    @Override public void updateAll() { Arrays.fill(uploaded, null); buffer.updateAll(); }
    @Override public void bindBufferBase(int binding) { buffer.bindBufferBase(binding); }
    @Override public void unbind() { buffer.unbind(); }
    @Override public void close() { Arrays.fill(uploaded, null); buffer.close(); }
}
