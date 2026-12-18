// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;

import java.util.Arrays;
import java.util.HashMap;

import static org.lwjgl.opengl.GL33C.*;

/** Immutable mesh input and indices. The capture buffer is shared by the render thread. */
final class FeedbackMesh implements AutoCloseable {
    final RetainedGeometry.Layout layout;
    final int inputVao, outputVao, influenceTexture, vertexCount;
    private final int vertices, influences, indices;
    private final int[] partOffsets;
    private final float[] uv;

    static FeedbackMesh create(SkinnedMesh mesh, RetainedGeometry.Layout layout, int output) {
        float[] uv = mesh.uvs();
        if (uv.length > RetainedGeometry.MAX_CORNERS * 2) return null;
        int[] partOffsets = new int[layout.parts.length + 1];
        for (int i = 0; i < layout.parts.length; i++) {
            int corners = layout.parts[i].vertices().length;
            if (corners % 3 != 0) return null;
            partOffsets[i + 1] = partOffsets[i] + corners;
        }
        int count = partOffsets[layout.parts.length];
        if (count == 0) return null;

        var unique = new HashMap<VertexBuilder, Integer>();
        short[] indices = new short[count];
        int[] vertices = new int[count * 10];
        int[] weights = new int[mesh.affectingJointCounts().length * RetainedGeometry.MAX_INFLUENCES * 2];
        int[] influenceStarts = new int[mesh.affectingJointCounts().length];
        Arrays.fill(influenceStarts, -1);
        int influenceWords = 0, corner = 0;
        for (var part : layout.parts) {
            for (VertexBuilder vertex : part.vertices()) {
                if (vertex.getClass() != VertexBuilder.class) return null;
                Integer id = unique.get(vertex);
                if (id == null) {
                    if (vertex.uv < 0 || vertex.uv >= uv.length / 2 || !Float.isFinite(uv[vertex.uv * 2])
                            || !Float.isFinite(uv[vertex.uv * 2 + 1])) return null;
                    int p = vertex.position;
                    int amount = mesh.affectingJointCounts()[p];
                    if (influenceStarts[p] < 0) {
                        influenceStarts[p] = influenceWords / 2;
                        for (int i = 0; i < amount; i++) {
                            weights[influenceWords++] = mesh.affectingJointIndices()[p][i];
                            weights[influenceWords++] = Float.floatToRawIntBits(mesh.weights()[mesh.affectingWeightIndices()[p][i]]);
                        }
                    }
                    id = unique.size();
                    unique.put(vertex, id);
                    int offset = id * 10;
                    put(vertices, offset, mesh.positions(), p * 3, 3);
                    put(vertices, offset + 3, mesh.normals(), vertex.normal * 3, 3);
                    put(vertices, offset + 6, uv, vertex.uv * 2, 2);
                    vertices[offset + 8] = influenceStarts[p];
                    vertices[offset + 9] = influenceStarts[p] + amount;
                }
                indices[corner++] = id.shortValue();
            }
        }
        if (influenceWords / 2 > glGetInteger(GL_MAX_TEXTURE_BUFFER_SIZE)) return null;
        return new FeedbackMesh(layout, output, uv.clone(), partOffsets, indices,
                Arrays.copyOf(vertices, unique.size() * 10), Arrays.copyOf(weights, Math.max(2, influenceWords)));
    }

    private static void put(int[] target, int offset, float[] values, int start, int count) {
        for (int i = 0; i < count; i++) target[offset + i] = Float.floatToRawIntBits(values[start + i]);
    }

    private FeedbackMesh(RetainedGeometry.Layout layout, int output, float[] uv, int[] partOffsets,
                         short[] indices, int[] vertices, int[] weights) {
        this.layout = layout;
        this.uv = uv;
        this.partOffsets = partOffsets;
        vertexCount = vertices.length / 10;
        this.vertices = glGenBuffers();
        influences = glGenBuffers();
        this.indices = glGenBuffers();
        inputVao = glGenVertexArrays();
        outputVao = glGenVertexArrays();
        influenceTexture = glGenTextures();
        int previousTexture = glGetInteger(GL_TEXTURE_BINDING_BUFFER);
        try {
            glBindVertexArray(inputVao);
            glBindBuffer(GL_ARRAY_BUFFER, this.vertices);
            glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
            checkAllocation(GL_ARRAY_BUFFER, vertices.length * Integer.BYTES);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 40, 0L);
            glVertexAttribPointer(1, 3, GL_FLOAT, false, 40, 12L);
            glVertexAttribPointer(2, 2, GL_FLOAT, false, 40, 24L);
            glVertexAttribIPointer(3, 2, GL_INT, 40, 32L);
            for (int i = 0; i < 4; i++) glEnableVertexAttribArray(i);

            glBindBuffer(GL_ARRAY_BUFFER, influences);
            glBufferData(GL_ARRAY_BUFFER, weights, GL_STATIC_DRAW);
            checkAllocation(GL_ARRAY_BUFFER, weights.length * Integer.BYTES);
            glBindTexture(GL_TEXTURE_BUFFER, influenceTexture);
            glTexBuffer(GL_TEXTURE_BUFFER, GL_RG32UI, influences);

            glBindVertexArray(outputVao);
            glBindBuffer(GL_ARRAY_BUFFER, output);
            DefaultVertexFormat.NEW_ENTITY.setupBufferState();
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, this.indices);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);
            checkAllocation(GL_ELEMENT_ARRAY_BUFFER, indices.length * Short.BYTES);
        } catch (RuntimeException error) {
            close();
            throw error;
        } finally {
            glBindTexture(GL_TEXTURE_BUFFER, previousTexture);
        }
    }

    static void checkAllocation(int target, int bytes) {
        if (glGetBufferParameteri(target, GL_BUFFER_SIZE) != bytes) {
            throw new IllegalStateException("Unable to allocate " + bytes + " bytes for transform feedback");
        }
    }

    boolean matches(float[] coordinates) {
        return Arrays.equals(uv, coordinates);
    }

    void drawVisible() {
        glBindVertexArray(outputVao);
        int first = 0;
        for (int i = 0; i < layout.parts.length; i++) {
            if (!layout.parts[i].part().isHidden()) continue;
            drawRange(first, partOffsets[i]);
            first = partOffsets[i + 1];
        }
        drawRange(first, partOffsets[layout.parts.length]);
    }

    private static void drawRange(int first, int end) {
        if (first < end) glDrawElements(GL_TRIANGLES, end - first, GL_UNSIGNED_SHORT, (long) first * Short.BYTES);
    }

    @Override public void close() {
        glDeleteVertexArrays(inputVao);
        glDeleteVertexArrays(outputVao);
        glDeleteTextures(influenceTexture);
        glDeleteBuffers(vertices);
        glDeleteBuffers(influences);
        glDeleteBuffers(indices);
    }
}
