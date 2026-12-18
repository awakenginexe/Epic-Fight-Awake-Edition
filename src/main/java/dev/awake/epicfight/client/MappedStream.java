// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL44C.*;

/** One producer on the render thread. A page is fenced after its final draw and never waited on. */
final class MappedStream implements AutoCloseable {
    private static final int FLAGS = GL_MAP_WRITE_BIT | GL_MAP_PERSISTENT_BIT | GL_MAP_COHERENT_BIT;
    private final long[] fences = new long[3];
    private final int pageBytes;
    private final ByteBuffer data;
    private final long baseAddress;
    final int id;
    private int page, cursor;

    MappedStream(int pageBytes) {
        this.pageBytes = pageBytes;
        int bytes = Math.multiplyExact(pageBytes, fences.length);
        int previous = glGetInteger(GL_COPY_WRITE_BUFFER_BINDING);
        id = glGenBuffers();
        try {
            glBindBuffer(GL_COPY_WRITE_BUFFER, id);
            glBufferStorage(GL_COPY_WRITE_BUFFER, bytes, FLAGS);
            data = glMapBufferRange(GL_COPY_WRITE_BUFFER, 0, bytes, FLAGS);
            if (data == null) throw new IllegalStateException("Cannot map the upload buffer");
            baseAddress = MemoryUtil.memAddress(data);
        } catch (RuntimeException error) {
            glDeleteBuffers(id);
            throw error;
        } finally {
            glBindBuffer(GL_COPY_WRITE_BUFFER, previous);
        }
    }

    int upload(ByteBuffer vertices, ByteBuffer indices) {
        int size = vertices.remaining();
        int extra = indices == null ? 0 : indices.remaining();
        if (size < 0 || extra < 0 || size > pageBytes - extra) return -1;
        int start = reserve(size + extra);
        if (start < 0) return -1;
        if (size > 0) {
            if (vertices.isDirect()) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(vertices), baseAddress + start, size);
            } else {
                data.put(start, vertices, vertices.position(), size);
            }
        }
        if (extra > 0) {
            if (indices.isDirect()) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(indices), baseAddress + start + size, extra);
            } else {
                data.put(start + size, indices, indices.position(), extra);
            }
        }
        return start;
    }

    int uploadDirect(ByteBuffer backing, int vertexStart, int vertexBytes, int indexStart, int indexBytes) {
        if (backing == null || !backing.isDirect()
                || vertexStart < 0 || vertexBytes < 0 || indexBytes < 0
                || vertexBytes > pageBytes - indexBytes
                || (long) vertexStart + vertexBytes > backing.capacity()) {
            return -1;
        }
        if (indexBytes > 0 && (indexStart < 0 || (long) indexStart + indexBytes > backing.capacity())) {
            return -1;
        }
        int start = reserve(vertexBytes + indexBytes);
        if (start < 0) return -1;
        if (indexBytes > 0 && vertexStart + vertexBytes == indexStart) {
            MemoryUtil.memCopy(MemoryUtil.memAddress(backing, vertexStart), baseAddress + start,
                    (long) vertexBytes + indexBytes);
        } else {
            if (vertexBytes > 0) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(backing, vertexStart), baseAddress + start, vertexBytes);
            }
            if (indexBytes > 0) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(backing, indexStart), baseAddress + start + vertexBytes, indexBytes);
            }
        }
        return start;
    }

    private int reserve(int total) {
        if (total < 0 || total > pageBytes) return -1;
        if (cursor > pageBytes - total) {
            fences[page] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            if (fences[page] == 0) throw new IllegalStateException("Missing upload fence");
            page = (page + 1) % fences.length;
            cursor = 0;
        }
        long fence = fences[page];
        if (fence != 0) {
            int status = glClientWaitSync(fence, 0, 0);
            if (status == GL_TIMEOUT_EXPIRED) return -1;
            if (status != GL_ALREADY_SIGNALED && status != GL_CONDITION_SATISFIED)
                throw new IllegalStateException("Failed upload fence");
            glDeleteSync(fence);
            fences[page] = 0;
        }
        int start = page * pageBytes + cursor;
        cursor = (cursor + total + 3) & ~3;
        return start;
    }

    @Override public void close() {
        for (long fence : fences) if (fence != 0) glDeleteSync(fence);
        glDeleteBuffers(id);
    }
}
