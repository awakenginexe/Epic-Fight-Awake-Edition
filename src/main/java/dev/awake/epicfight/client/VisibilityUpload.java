// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;

import java.util.Arrays;

public final class VisibilityUpload implements IArrayBufferProxy {
    private final IArrayBufferProxy buffer;
    private final Integer[] flags;
    private final Integer[] uploaded;
    private boolean valid;

    public VisibilityUpload(IArrayBufferProxy buffer, Integer[] flags) {
        this.buffer = buffer;
        this.flags = flags;
        this.uploaded = new Integer[flags.length];
    }

    @Override
    public void updateAll() {
        if (valid && Arrays.equals(flags, uploaded)) return;
        buffer.updateAll();
        System.arraycopy(flags, 0, uploaded, 0, flags.length);
        valid = true;
    }

    @Override
    public void updateFromTo(int from, int to) {
        valid = false;
        buffer.updateFromTo(from, to);
    }

    @Override public void bindBufferBase(int binding) { buffer.bindBufferBase(binding); }
    @Override public void unbind() { buffer.unbind(); }
    @Override public void close() { valid = false; buffer.close(); }
}
