// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;

import java.util.function.Supplier;

public final class LazyComputeBuffer implements IArrayBufferProxy {
    private final Supplier<IArrayBufferProxy> factory;
    private IArrayBufferProxy delegate;

    public LazyComputeBuffer(Supplier<IArrayBufferProxy> factory) {
        this.factory = factory;
    }

    @Override
    public void updateFromTo(int from, int to) {
        buffer().updateFromTo(from, to);
    }

    @Override
    public void bindBufferBase(int binding) {
        buffer().bindBufferBase(binding);
    }

    @Override
    public void unbind() {
        if (delegate != null) delegate.unbind();
    }

    @Override
    public void updateAll() {
        buffer().updateAll();
    }

    @Override
    public void close() {
        if (delegate != null) {
            delegate.close();
            delegate = null;
        }
    }

    private IArrayBufferProxy buffer() {
        if (delegate == null) delegate = factory.get();
        return delegate;
    }
}
