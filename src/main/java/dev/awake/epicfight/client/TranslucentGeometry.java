// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Cached topology for the current visible parts of a compiled mesh. */
final class TranslucentGeometry {
    private final RetainedGeometry.Layout layout;
    private final Piece[] pieces;
    private final boolean[] needed;
    final int[] visibleSamples;
    final int[] sampleIds, uvOffsets, corners;
    private final int[] edgeSamples, triangleEdges;
    private final float[] edgeLengths;
    private final int[] edgeDepths, triangleDepths;
    private int visibility = -1;
    int sampleCount, vertexCount, cornerCount, edgeCount;

    static TranslucentGeometry create(RetainedGeometry.Layout layout) {
        for (RetainedGeometry.Part part : layout.parts) {
            if (part.sampleIds().length % 3 != 0) return null;
        }
        return new TranslucentGeometry(layout);
    }

    private TranslucentGeometry(RetainedGeometry.Layout layout) {
        this.layout = layout;
        pieces = new Piece[layout.parts.length];
        int vertices = 0, inputs = 0, edges = 0;
        for (int i = 0; i < pieces.length; i++) {
            Piece piece = pieces[i] = compile(layout.parts[i], layout.positionSources);
            vertices += piece.samples.length;
            inputs += piece.corners.length;
            edges += piece.edges.length / 2;
        }
        needed = new boolean[layout.samples.length];
        visibleSamples = new int[needed.length];
        sampleIds = new int[vertices];
        uvOffsets = new int[vertices];
        corners = new int[inputs];
        edgeSamples = new int[edges * 2];
        triangleEdges = new int[inputs];
        edgeLengths = new float[edges];
        edgeDepths = new int[edges];
        triangleDepths = new int[inputs / 3];
    }

    void selectVisibleParts() {
        int visible = 0;
        for (int i = 0; i < pieces.length; i++) {
            if (!layout.parts[i].part().isHidden()) visible |= 1 << i;
        }
        if (visible == visibility) return;
        visibility = visible;
        vertexCount = cornerCount = edgeCount = sampleCount = 0;
        Arrays.fill(needed, false);
        for (int i = 0; i < pieces.length; i++) {
            if ((visible & (1 << i)) == 0) continue;
            Piece piece = pieces[i];
            System.arraycopy(piece.samples, 0, sampleIds, vertexCount, piece.samples.length);
            System.arraycopy(piece.uv, 0, uvOffsets, vertexCount, piece.samples.length);
            System.arraycopy(piece.edges, 0, edgeSamples, edgeCount * 2, piece.edges.length);
            for (int j = 0; j < piece.corners.length; j++) {
                corners[cornerCount + j] = vertexCount + piece.corners[j];
                triangleEdges[cornerCount + j] = edgeCount + piece.triangleEdges[j];
            }
            for (int sample : piece.samples) needed[sample] = true;
            vertexCount += piece.samples.length;
            cornerCount += piece.corners.length;
            edgeCount += piece.edges.length / 2;
        }

        // Position and normal representatives can belong to hidden parts. They always precede their readers.
        for (int i = needed.length - 1; i >= 0; i--) {
            if (!needed[i]) continue;
            needed[layout.positionSources[i]] = true;
            needed[layout.normalSources[i]] = true;
        }
        for (int i = 0; i < needed.length; i++) {
            if (needed[i]) visibleSamples[sampleCount++] = i;
        }
    }

    int[] depths(float[] vertices) {
        for (int i = 0; i < edgeCount; i++) {
            int a = edgeSamples[i * 2] * 6;
            int b = edgeSamples[i * 2 + 1] * 6;
            edgeLengths[i] = TriangleCenter.length(vertices[b] - vertices[a], vertices[b + 1] - vertices[a + 1],
                    vertices[b + 2] - vertices[a + 2]);
            edgeDepths[i] = Integer.MIN_VALUE;
        }
        for (int corner = 0; corner < cornerCount; corner += 3) {
            int first = triangleEdges[corner], second = triangleEdges[corner + 1], last = triangleEdges[corner + 2];
            int selected = TriangleCenter.longest(edgeLengths[first], edgeLengths[second], edgeLengths[last]);
            int edge = triangleEdges[corner + selected];
            int depth = edgeDepths[edge];
            if (depth == Integer.MIN_VALUE) {
                int a = edgeSamples[edge * 2] * 6;
                int b = edgeSamples[edge * 2 + 1] * 6;
                depth = TranslucentBatch.depthBits((vertices[a] + vertices[b]) * 0.5F,
                        (vertices[a + 1] + vertices[b + 1]) * 0.5F, (vertices[a + 2] + vertices[b + 2]) * 0.5F);
                edgeDepths[edge] = depth;
            }
            triangleDepths[corner / 3] = depth;
        }
        return triangleDepths;
    }

    private static Piece compile(RetainedGeometry.Part part, int[] positionSources) {
        int count = part.sampleIds().length;
        int[] samples = new int[count], uvs = new int[count], corners = new int[count];
        Map<Long, Integer> vertices = new HashMap<>();
        for (int i = 0; i < count; i++) {
            int sample = part.sampleIds()[i], uv = part.uvOffsets()[i];
            long key = ((long) sample << 32) | (uv & 0xFFFFFFFFL);
            int next = vertices.size();
            Integer vertex = vertices.putIfAbsent(key, next);
            if (vertex == null) {
                samples[next] = sample;
                uvs[next] = uv;
                vertex = next;
            }
            corners[i] = vertex;
        }

        Map<Long, Integer> byPair = new HashMap<>();
        int[] triangleEdges = new int[count], edges = new int[count * 2];
        for (int i = 0; i < count; i += 3) {
            for (int j = 0; j < 3; j++) {
                int a = positionSources[part.sampleIds()[i + j]];
                int b = positionSources[part.sampleIds()[i + (j + 1) % 3]];
                int low = Math.min(a, b), high = Math.max(a, b);
                long key = ((long) low << 32) | high;
                int next = byPair.size();
                Integer edge = byPair.putIfAbsent(key, next);
                if (edge == null) {
                    edges[next * 2] = low;
                    edges[next * 2 + 1] = high;
                    edge = next;
                }
                triangleEdges[i + j] = edge;
            }
        }
        return new Piece(Arrays.copyOf(samples, vertices.size()), Arrays.copyOf(uvs, vertices.size()),
                corners, Arrays.copyOf(edges, byPair.size() * 2), triangleEdges);
    }

    private record Piece(int[] samples, int[] uv, int[] corners, int[] edges, int[] triangleEdges) {}
}
