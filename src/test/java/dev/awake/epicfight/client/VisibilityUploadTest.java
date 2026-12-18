// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VisibilityUploadTest {
    @Test
    void uploadsOnFirstUseAndFlagChange() {
        TestBuffer buffer = new TestBuffer();
        Integer[] flags = {0, 256};
        VisibilityUpload upload = new VisibilityUpload(buffer, flags);
        upload.updateAll();
        upload.updateAll();
        assertEquals(1, buffer.uploads);
        flags[1] = 512;
        upload.updateAll();
        assertEquals(2, buffer.uploads);
        upload.updateFromTo(0, 1);
        upload.updateAll();
        assertEquals(4, buffer.uploads);
    }

    private static final class TestBuffer implements IArrayBufferProxy {
        int uploads;
        @Override public void updateAll() { uploads++; }
        @Override public void updateFromTo(int from, int to) { uploads++; }
        @Override public void bindBufferBase(int binding) {}
        @Override public void unbind() {}
        @Override public void close() {}
    }
}
