// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.lwjgl.opengl.GL44C.*;

final class StreamVerification {
    static void run() {
        ByteBuffer vertices = ByteBuffer.allocateDirect(36).order(ByteOrder.nativeOrder());
        ByteBuffer indices = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder());
        int output = glGenBuffers();
        glBindBuffer(GL_COPY_WRITE_BUFFER, output);
        glBufferData(GL_COPY_WRITE_BUFFER, 12 * 42, GL_STREAM_READ);
        int id;
        try (MappedStream stream = new MappedStream(96)) {
            id = stream.id;
            glBindBuffer(GL_COPY_READ_BUFFER, id);
            if (stream.upload(ByteBuffer.allocateDirect(97), null) >= 0) throw new AssertionError("oversize");
            for (int i = 0; i < 12; i++) {
                vertices.putInt(0, i + 100).putInt(32, ~i);
                indices.putShort(4, (short) (i + 300));
                int offset = stream.upload(vertices, indices);
                if (offset < 0 || offset % 4 != 0) throw new AssertionError("space / alignment");
                glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, offset, i * 42L, 42);
                if (i % 4 == 3) glFinish();
            }
            ByteBuffer data = ByteBuffer.allocateDirect(12 * 42).order(ByteOrder.nativeOrder());
            glGetBufferSubData(GL_COPY_WRITE_BUFFER, 0, data);
            for (int i = 0; i < 12; i++) {
                if (data.getInt(i * 42) != i + 100 || data.getInt(i * 42 + 32) != ~i
                        || data.getShort(i * 42 + 40) != i + 300) throw new AssertionError("corrupt stream");
            }
        } finally {
            glDeleteBuffers(output);
        }
        if (glIsBuffer(id) || glGetError() != GL_NO_ERROR) throw new AssertionError("stream cleanup");
        directCopy();
        RenderSystem.initRenderThread();
        overlaps();
        entityQuads();
        textQuads();
        System.out.println("Verified coherent mapped stream wrap, direct memCopy, quads and readback on " + glGetString(GL_RENDERER));
    }

    private static void directCopy() {
        ByteBuffer backing = ByteBuffer.allocateDirect(256).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 64; i++) backing.putInt(i * 4, 0x1000_0000 + i);
        int output = glGenBuffers();
        glBindBuffer(GL_COPY_WRITE_BUFFER, output);
        glBufferData(GL_COPY_WRITE_BUFFER, 96, GL_STREAM_READ);
        try (MappedStream stream = new MappedStream(128)) {
            glBindBuffer(GL_COPY_READ_BUFFER, stream.id);
            if (stream.uploadDirect(backing, -1, 36, 0, 0) >= 0) throw new AssertionError("negative start");
            if (stream.uploadDirect(backing, 240, 36, 0, 0) >= 0) throw new AssertionError("overflow");
            if (stream.uploadDirect(backing, 0, 129, 0, 0) >= 0) throw new AssertionError("oversize direct");
            // Contiguous vertices + indices
            int contiguous = stream.uploadDirect(backing, 16, 36, 52, 12);
            if (contiguous < 0 || contiguous % 4 != 0) throw new AssertionError("contiguous direct");
            glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, contiguous, 0, 48);
            // Split vertices + indices
            int split = stream.uploadDirect(backing, 80, 36, 160, 12);
            if (split < 0 || split % 4 != 0) throw new AssertionError("split direct");
            glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, split, 48, 48);
            glFinish();
            ByteBuffer readback = ByteBuffer.allocateDirect(96).order(ByteOrder.nativeOrder());
            glGetBufferSubData(GL_COPY_WRITE_BUFFER, 0, readback);
            for (int i = 0; i < 12; i++) {
                if (readback.getInt(i * 4) != 0x1000_0000 + 4 + i) throw new AssertionError("contiguous data " + i);
            }
            for (int i = 0; i < 9; i++) {
                if (readback.getInt(48 + i * 4) != 0x1000_0000 + 20 + i) throw new AssertionError("split vertex " + i);
            }
            for (int i = 0; i < 3; i++) {
                if (readback.getInt(84 + i * 4) != 0x1000_0000 + 40 + i) throw new AssertionError("split index " + i);
            }
        } finally {
            glDeleteBuffers(output);
        }
        if (glGetError() != GL_NO_ERROR) throw new AssertionError("directCopy GL error");
    }

    private static void entityQuads() {
        var format = DefaultVertexFormat.NEW_ENTITY;
        var state = new BufferBuilder.DrawState(format, 4, 6, VertexFormat.Mode.QUADS,
                VertexFormat.IndexType.SHORT, false, true);
        var bytes = ByteBuffer.allocateDirect(state.vertexBufferSize()).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 4; i++) {
            bytes.putFloat(i > 1 ? 1 : -1).putFloat(i == 1 || i == 2 ? 1 : -1).putFloat(0);
            bytes.putInt(-1).putFloat(0).putFloat(0).putInt(0x000a0000).putInt(0x00f000f0).putInt(0x007f0000);
        }
        int program = GpuSkinningBenchmark.graphics(false,
                "layout(location=4) in ivec2 light; void main(){gl_Position=all(equal(light,ivec2(240)))?corner:vec4(0);}");
        glUseProgram(program);
        try (var ring = new MappedStream(1024); var upload = new StreamDraw(format)) {
            int offset = ring.uploadDirect(bytes.flip(), 0, state.vertexBufferSize(), 0, 0);
            if (offset < 0) throw new AssertionError("entity quad direct upload");
            upload.prepare(state, ring.id, offset);
            if (pixel(true, upload::draw) != -1 || glGetError() != GL_NO_ERROR) throw new AssertionError("entity quad");
        } finally {
            glUseProgram(0);
            glDeleteProgram(program);
        }
    }

    private static void textQuads() {
        var format = DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP;
        var state = new BufferBuilder.DrawState(format, 4, 6, VertexFormat.Mode.QUADS,
                VertexFormat.IndexType.SHORT, false, true);
        var bytes = ByteBuffer.allocateDirect(state.vertexBufferSize()).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 4; i++) {
            bytes.putFloat(i > 1 ? 1 : -1).putFloat(i == 1 || i == 2 ? 1 : -1).putFloat(0);
            bytes.putInt(-1).putFloat(0).putFloat(0).putInt(0x00f000f0);
        }
        int program = GpuSkinningBenchmark.graphics(false,
                "layout(location=3) in ivec2 light; void main(){gl_Position=all(equal(light,ivec2(240)))?corner:vec4(0);}");
        glUseProgram(program);
        try (var ring = new MappedStream(1024); var upload = new StreamDraw(format)) {
            int offset = ring.upload(bytes.flip(), null);
            upload.prepare(state, ring.id, offset);
            if (pixel(true, upload::draw) != -1 || glGetError() != GL_NO_ERROR) throw new AssertionError("text quad");
        } finally {
            glUseProgram(0);
            glDeleteProgram(program);
        }
    }

    private static void overlaps() {
        var format = DefaultVertexFormat.NEW_ENTITY;
        var state = new BufferBuilder.DrawState(format, 9, 9, VertexFormat.Mode.TRIANGLES,
                VertexFormat.IndexType.SHORT, false, false);
        var vertices = ByteBuffer.allocateDirect(state.vertexBufferSize()).order(ByteOrder.nativeOrder());
        Vector3f[] centers = {new Vector3f(0, 0, .15f), new Vector3f(0, 0, .7f), new Vector3f(0, 0, .7f)};
        for (int v = 0; v < 9; v++) {
            int o = v * format.getVertexSize();
            vertices.putFloat(o, v % 3 - 1).putFloat(o + 4, v % 3 == 1 ? 1 : -1).putFloat(o + 8, centers[v / 3].z);
            vertices.put(o + 12 + v / 3, (byte) 255).put(o + 15, (byte) (v < 3 ? 160 : 220));
        }
        int vao = glGenVertexArrays(), vbo = glGenBuffers(), ebo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        format.setupBufferState();
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
        glViewport(0, 0, 128, 128);
        glDepthFunc(GL_LEQUAL);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        var order = new TriangleOrder();
        int checks = 0, sensitive = 0;
        try (var stream = new MappedStream(4096); var target = new StreamDraw(format)) {
            stream.upload(vertices, null); // force nonzero vertex and index offsets
            for (String alpha : new String[]{"if (color.a < 0.1) discard;", "color.a *= 0.5;"}) {
                int program = GpuSkinningBenchmark.program(false,
                        GpuSkinningBenchmark.shader(GL_VERTEX_SHADER, """
                            #version 330 core
                            layout(location=0) in vec3 p;
                            layout(location=1) in vec4 tint;
                            out vec4 vertexColor;
                            void main() { gl_Position=vec4(p,1.0); vertexColor=tint; }
                            """),
                        GpuSkinningBenchmark.shader(GL_FRAGMENT_SHADER, """
                            #version 330 core
                            uniform sampler2D skin;
                            in vec4 vertexColor;
                            out vec4 color;
                            void main() { color=vertexColor*texture(skin, vec2(0.5));
                            """ + alpha + "}"));
                glUseProgram(program);
                int tex = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, tex);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
                for (int a : new int[]{255, 128, 0, 26, 255}) {
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, new int[]{a << 24 | 0xffffff});
                    for (int flags = 0; flags < 8; flags++) {
                        if ((flags & 1) != 0) glEnable(GL_BLEND); else glDisable(GL_BLEND);
                        if ((flags & 2) != 0) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
                        boolean write = (flags & 4) != 0;
                        glBindVertexArray(vao);
                        glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices(VertexSorting.DISTANCE_TO_ORIGIN.sort(centers)), GL_STREAM_DRAW);
                        int expected = pixel(write, () -> glDrawElements(GL_TRIANGLES, 9, GL_UNSIGNED_SHORT, 0));
                        if (expected != pixel(write, () -> glDrawArrays(GL_TRIANGLES, 0, 9))) sensitive++;
                        int offset = stream.upload(vertices, indices(order.sort(centers)));
                        if (offset < 0) throw new AssertionError("readback must finish previous draw");
                        target.bind();
                        target.prepare(state, stream.id, offset);
                        if (expected != pixel(write, target::draw)) throw new AssertionError("overlap " + flags + "/" + a);
                        checks++;
                    }
                }
                glDeleteTextures(tex);
                glUseProgram(0);
                glDeleteProgram(program);
            }
        } finally {
            glDeleteVertexArrays(vao);
            glDeleteBuffers(vbo);
            glDeleteBuffers(ebo);
        }
        if (sensitive == 0 || glGetError() != GL_NO_ERROR) throw new AssertionError("invalid overlap control");
        System.out.printf("Matched %d overlap pixels, %d differed with unsorted control%n", checks, sensitive);
    }

    private static ByteBuffer indices(int[] order) {
        var result = ByteBuffer.allocateDirect(18).order(ByteOrder.nativeOrder());
        for (int face : order) for (int i = 0; i < 3; i++) result.putShort((short) (3 * face + i));
        return result.flip();
    }

    private static int pixel(boolean write, Runnable draw) {
        glDepthMask(true);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glDepthMask(write);
        draw.run();
        int[] pixel = new int[1];
        glReadPixels(64, 64, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
        return pixel[0];
    }
}
