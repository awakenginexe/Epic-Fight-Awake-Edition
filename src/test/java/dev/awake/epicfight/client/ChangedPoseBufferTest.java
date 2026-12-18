// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChangedPoseBufferTest {
    @Test
    void preservesRawChangesAndInvalidatesOnExternalUpdatesAndClose() {
        OpenMatrix4f[] pose = OpenMatrix4f.allocateMatrixArray(5);
        List<String> writes = new ArrayList<>();
        ChangedPoseBuffer buffer = new ChangedPoseBuffer(new IArrayBufferProxy() {
            @Override public void updateAll() { writes.add("all"); }
            @Override public void updateFromTo(int first, int end) { writes.add(first + ":" + end); }
            @Override public void bindBufferBase(int binding) {}
            @Override public void unbind() {}
            @Override public void close() { writes.add("close"); }
        }, pose);
        buffer.updateFromTo(0, 4);
        buffer.updateFromTo(0, 4);
        pose[2].m01 = -0F;
        buffer.updateFromTo(0, 4);
        pose[3].m31 = 1F;
        buffer.updateFromTo(2, 5);
        buffer.updateAll();
        buffer.updateFromTo(1, 3);
        buffer.close();
        assertEquals(List.of("0:4", "2:3", "3:5", "all", "1:3", "close"), writes);
    }
}
