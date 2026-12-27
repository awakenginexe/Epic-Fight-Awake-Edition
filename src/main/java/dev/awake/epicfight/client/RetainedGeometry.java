// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.SkinnedMesh.SkinnedMeshPart;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.client.model.rebake.RebakedPartDefinition;
import yesman.epicfight.api.client.model.transformer.VanillaModelTransformer.VanillaMeshPartDefinition;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

final class RetainedGeometry {
    static final int MAX_CORNERS = 2_048;
    private static final int MAX_SAMPLES = 1_024;
    static final int SLOT_COUNT = 128;
    static final int MAX_JOINTS = 64;
    static final int MAX_INFLUENCES = 8;
    static final int MAX_MESHES = 16;
    private static final Class<?> STATIC_PART_TRACE =
            VanillaMeshPartDefinition.of("body").getModelPartAnimationProvider().getClass();
    private static final Class<?> REBAKED_STATIC_PART_TRACE =
            new RebakedPartDefinition("body", null, null).getModelPartAnimationProvider().getClass();
    private final Entry[] entries = new Entry[SLOT_COUNT];
    private final Reference2ObjectLinkedOpenHashMap<SkinnedMesh, Layout> layouts = new Reference2ObjectLinkedOpenHashMap<>(MAX_MESHES);
    private final Predicate<SkinnedMeshPart> staticPart;

    RetainedGeometry(Predicate<SkinnedMeshPart> staticPart) {
        this.staticPart = staticPart;
    }

    static boolean isStaticTrace(Supplier<OpenMatrix4f> trace) {
        return trace == null || trace.getClass() == STATIC_PART_TRACE || trace.getClass() == REBAKED_STATIC_PART_TRACE;
    }

    Layout layout(SkinnedMesh mesh) {
        Layout layout = layouts.get(mesh);
        if (layout == null) {
            layout = Layout.capture(mesh, staticPart, 0);
            if (layout == null) return null;
            if (layouts.size() == MAX_MESHES) {
                forget(layouts.firstKey());
                if (RenderStats.ENABLED) RenderStats.layoutEvictions++;
            }
            layouts.put(mesh, layout);
            if (RenderStats.ENABLED) RenderStats.layoutCaptures++;
        } else {
            // PrepareModelEvent can change raw arrays and vertex lists between entities in one frame.
            if (mesh.canStartSoftBodySimulation() || !layout.matches(mesh)) {
                if (RenderStats.ENABLED) RenderStats.layoutChanges++;
                return null;
            }
            layouts.getAndMoveToLast(mesh);
            if (RenderStats.ENABLED) RenderStats.layoutHits++;
        }
        if (RenderStats.ENABLED) RenderStats.layoutPeak = Math.max(RenderStats.layoutPeak, layouts.size());
        return layout;
    }

    // Cache one recurring subset per mesh. Other layer combinations still use the complete layout.
    Layout packedLayout(SkinnedMesh mesh, Layout full) {
        int hidden = 0;
        for (int i = 0; i < full.parts.length; i++) {
            if (full.parts[i].part.isHidden()) hidden |= 1 << i;
        }
        if (full.subset != null) return full.hidden == hidden ? full.subset : full;
        if (hidden != 0 && hidden == full.hidden && hidden != (1 << full.parts.length) - 1 && full.matches(mesh)) {
            full.subset = Layout.capture(mesh, staticPart, hidden);
            if (full.subset != null) return full.subset;
        }
        full.hidden = hidden;
        return full;
    }

    void forget(SkinnedMesh mesh) {
        Layout old = layouts.remove(mesh);
        if (old == null) return;
        for (Entry entry : entries) {
            if (entry != null && (entry.layout == old || entry.layout == old.subset)) entry.invalidate();
        }
    }

    Entry entry(int entityId) {
        int index = entityId & (SLOT_COUNT - 1);
        Entry entry = entries[index];
        if (entry == null) entries[index] = entry = new Entry();
        return entry;
    }

    static final class Layout {
        final Part[] parts;
        final VertexBuilder[] samples;
        final int[] positionSources;
        final int[] normalSources;
        final int sharedPositions, sharedNormals;
        private final int[] usedJoints;
        private final float[] positions, normals, weights;
        private final int[] counts;
        private final int[] expectedJoints;
        private final int[] expectedWeights;
        private TranslucentGeometry translucent;
        private boolean checkedTranslucent;
        private SkinKernel kernel;
        private Layout subset;
        private int hidden;
        private boolean checkedKernel;

        private Layout(SkinnedMesh mesh, List<Part> parts, List<VertexBuilder> samples, BitSet usedJoints) {
            this.parts = parts.toArray(Part[]::new);
            this.samples = samples.toArray(VertexBuilder[]::new);
            this.usedJoints = usedJoints.stream().toArray();
            positions = mesh.positions().clone();
            normals = mesh.normals().clone();
            weights = mesh.weights().clone();
            counts = mesh.affectingJointCounts().clone();
            int[][] joints = mesh.affectingJointIndices(), weightIndices = mesh.affectingWeightIndices();
            int totalInfluences = 0;
            for (int count : counts) totalInfluences += count;
            expectedJoints = new int[totalInfluences];
            expectedWeights = new int[totalInfluences];
            int cursor = 0;
            for (int i = 0; i < counts.length; i++) {
                for (int k = 0; k < counts[i]; k++) {
                    expectedJoints[cursor] = joints[i][k];
                    expectedWeights[cursor] = weightIndices[i][k];
                    cursor++;
                }
            }
            positionSources = new int[this.samples.length];
            normalSources = new int[this.samples.length];
            int[] firstPosition = new int[counts.length];
            Arrays.fill(firstPosition, -1);
            Map<List<Integer>, Integer> firstNormal = new HashMap<>();
            int reusedPositions = 0;
            for (int i = 0; i < this.samples.length; i++) {
                VertexBuilder vertex = this.samples[i];
                int position = vertex.position;
                if (firstPosition[position] < 0) firstPosition[position] = i;
                else reusedPositions++;
                positionSources[i] = firstPosition[position];
                List<Integer> key = new ArrayList<>(1 + 2 * counts[position]);
                key.add(vertex.normal);
                for (int j = 0; j < counts[position]; j++) {
                    key.add(joints[position][j]);
                    key.add(Float.floatToRawIntBits(weights[weightIndices[position][j]]));
                }
                Integer source = firstNormal.putIfAbsent(key, i);
                normalSources[i] = source == null ? i : source;
            }
            sharedPositions = reusedPositions;
            sharedNormals = this.samples.length - firstNormal.size();
        }

        private static Layout capture(SkinnedMesh mesh, Predicate<SkinnedMeshPart> staticPart, int hidden) {
            if (mesh.canStartSoftBodySimulation()) return rejectDynamic();
            if (mesh.getMaxJointCount() >= MAX_JOINTS
                    || mesh.getAllParts().size() > 24 || mesh.positions().length > MAX_SAMPLES * 3
                    || mesh.normals().length > MAX_SAMPLES * 3 || mesh.weights().length > MAX_SAMPLES * MAX_INFLUENCES) return rejectSize();
            if (!finite(mesh.positions()) || !finite(mesh.normals()) || !finite(mesh.weights())) return rejectData();
            int[] counts = mesh.affectingJointCounts();
            int[][] joints = mesh.affectingJointIndices(), weights = mesh.affectingWeightIndices();
            if (counts.length > MAX_SAMPLES) return rejectSize();
            if (joints.length != counts.length || weights.length != counts.length) return rejectData();
            for (int i = 0; i < counts.length; i++) {
                if (joints[i] == null || weights[i] == null || counts[i] < 0 || counts[i] > MAX_INFLUENCES
                        || joints[i].length != counts[i] || weights[i].length != counts[i]) return rejectData();
            }

            List<Part> parts = new ArrayList<>();
            List<VertexBuilder> samples = new ArrayList<>();
            Map<Long, Integer> indices = new HashMap<>();
            BitSet usedJoints = new BitSet();
            int corners = 0, partIndex = 0;
            for (SkinnedMeshPart part : mesh.getAllParts()) {
                if ((hidden & (1 << partIndex++)) != 0) continue;
                if (part.getClass() != SkinnedMeshPart.class || !staticPart.test(part)) return rejectDynamic();
                if (part.getVertices().size() > MAX_CORNERS - corners) return rejectSize();
                VertexBuilder[] vertices = part.getVertices().toArray(VertexBuilder[]::new);
                int[] sampleIds = new int[vertices.length];
                int[] uvOffsets = new int[vertices.length];
                corners += vertices.length;
                for (int i = 0; i < vertices.length; i++) {
                    VertexBuilder v = vertices[i];
                    if (v == null || v.position < 0 || v.position >= counts.length || v.position >= mesh.positions().length / 3
                            || v.normal < 0 || v.normal >= mesh.normals().length / 3
                            || v.uv < 0 || v.uv >= mesh.uvs().length / 2) return rejectData();
                    long key = ((long) v.position << 32) | v.normal;
                    Integer sample = indices.get(key);
                    if (sample == null) {
                        if (samples.size() == MAX_SAMPLES) return rejectSize();
                        for (int j = 0; j < counts[v.position]; j++) {
                            int joint = joints[v.position][j], weight = weights[v.position][j];
                            if (joint < 0 || joint >= MAX_JOINTS || weight < 0 || weight >= mesh.weights().length) return rejectData();
                            usedJoints.set(joint);
                        }
                        sample = samples.size();
                        indices.put(key, sample);
                        samples.add(v);
                    }
                    sampleIds[i] = sample;
                    uvOffsets[i] = v.uv * 2;
                }
                parts.add(new Part(part, vertices, sampleIds, uvOffsets));
            }
            return new Layout(mesh, parts, samples, usedJoints);
        }

        private static Layout rejectDynamic() {
            if (RenderStats.ENABLED) RenderStats.layoutDynamic++;
            return null;
        }

        private static Layout rejectSize() {
            if (RenderStats.ENABLED) RenderStats.layoutOversize++;
            return null;
        }

        private static Layout rejectData() {
            if (RenderStats.ENABLED) RenderStats.layoutInvalid++;
            return null;
        }

        /** Array-based deformation for this layout, or null when the runtime failed the kernel's startup check. */
        SkinKernel kernel() {
            if (!checkedKernel) {
                checkedKernel = true;
                if (SkinKernel.available()) kernel = createKernel(AwakeConfig.INSTANCE.reuseSkinnedGeometry);
            }
            return kernel;
        }

        SkinKernel createKernel(boolean reuse) {
            long[] packed = new long[expectedJoints.length];
            for (int i = 0; i < packed.length; i++) packed[i] = pair(expectedJoints[i], expectedWeights[i]);
            return SkinKernel.create(samples, positionSources, normalSources, positions, normals, weights, counts,
                    packed, reuse ? usedJoints : null, parts);
        }

        int[] usedJointIds() { return usedJoints; }

        TranslucentGeometry translucent() {
            if (!checkedTranslucent) {
                translucent = TranslucentGeometry.create(this);
                checkedTranslucent = true;
            }
            return translucent;
        }

        private boolean matches(SkinnedMesh mesh) {
            var liveParts = mesh.getAllParts();
            if (parts.length != liveParts.size() || !Arrays.equals(positions, mesh.positions())
                    || !Arrays.equals(normals, mesh.normals()) || !Arrays.equals(weights, mesh.weights())
                    || !Arrays.equals(counts, mesh.affectingJointCounts())) return false;
            if (!matchesInfluences(mesh.affectingJointIndices(), mesh.affectingWeightIndices())) return false;
            int index = 0;
            for (SkinnedMeshPart part : liveParts) {
                Part saved = parts[index++];
                if (part != saved.part) return false;
                List<VertexBuilder> vertices = part.getVertices();
                if (vertices.size() != saved.vertices.length) return false;
                if (!sameVertices(vertices, saved.vertices)) return false;
            }
            return true;
        }

        private static boolean sameVertices(List<VertexBuilder> live, VertexBuilder[] expected) {
            if (live.getClass() == ArrayList.class) {
                ArrayList<VertexBuilder> array = (ArrayList<VertexBuilder>) live;
                int i = 0;
                for (; i <= expected.length - 4; i += 4) {
                    if (array.get(i) != expected[i] || array.get(i + 1) != expected[i + 1]
                            || array.get(i + 2) != expected[i + 2] || array.get(i + 3) != expected[i + 3]) return false;
                }
                for (; i < expected.length; i++) if (array.get(i) != expected[i]) return false;
                return true;
            }
            int i = 0;
            for (; i <= expected.length - 4; i += 4) {
                if (live.get(i) != expected[i] || live.get(i + 1) != expected[i + 1]
                        || live.get(i + 2) != expected[i + 2] || live.get(i + 3) != expected[i + 3]) return false;
            }
            for (; i < expected.length; i++) if (live.get(i) != expected[i]) return false;
            return true;
        }

        private boolean matchesInfluences(int[][] liveJoints, int[][] liveWeights) {
            if (liveJoints.length != counts.length || liveWeights.length != counts.length) return false;
            int cursor = 0;
            for (int i = 0; i < counts.length; i++) {
                int[] j = liveJoints[i], w = liveWeights[i];
                int n = counts[i];
                if (j == null || w == null || j.length != n || w.length != n) return false;
                if (n == 1) {
                    if (j[0] != expectedJoints[cursor] || w[0] != expectedWeights[cursor]) return false;
                    cursor++;
                } else if (n == 2) {
                    if (j[0] != expectedJoints[cursor] || w[0] != expectedWeights[cursor]
                            || j[1] != expectedJoints[cursor + 1] || w[1] != expectedWeights[cursor + 1]) return false;
                    cursor += 2;
                } else {
                    for (int k = 0; k < n; k++, cursor++) {
                        if (j[k] != expectedJoints[cursor] || w[k] != expectedWeights[cursor]) return false;
                    }
                }
            }
            return true;
        }

        // Preserve all bits so invalid live indices cannot alias an admitted pair.
        private static long pair(int joint, int weight) {
            return ((long) joint << 32) | (weight & 0xffff_ffffL);
        }

        private static boolean finite(float[] values) {
            for (float value : values) {
                if (!Float.isFinite(value)) return false;
            }
            return true;
        }
    }

    record Part(SkinnedMeshPart part, VertexBuilder[] vertices, int[] sampleIds, int[] uvOffsets) {}

    static final class Entry {
        private Layout layout;
        private WeakReference<Armature> armature;
        private OpenMatrix4f[] pose = {}, origin = {};
        float[] model = {};

        boolean matches(Layout candidate, Armature owner, OpenMatrix4f[] matrices) {
            return armature != null && owner == armature.get() && matchesPose(candidate, owner, matrices);
        }

        boolean matchesPose(Layout candidate, Armature owner, OpenMatrix4f[] matrices) {
            if (candidate != layout) return false;
            for (int i = 0; i < layout.usedJoints.length; i++) {
                int joint = layout.usedJoints[i];
                var bone = owner.searchJointById(joint);
                if (joint >= matrices.length || !ChangedPoseBuffer.same(matrices[joint], pose[i])
                        || bone == null || !ChangedPoseBuffer.same(bone.getToOrigin(), origin[i])) return false;
            }
            return true;
        }

        boolean capture(Layout candidate, Armature owner, OpenMatrix4f[] matrices) {
            if (!capturePose(candidate, owner, matrices)) return false;
            if (armature == null || armature.get() != owner) armature = new WeakReference<>(owner);
            return true;
        }

        boolean capturePose(Layout candidate, Armature owner, OpenMatrix4f[] matrices) {
            layout = null;
            int joints = candidate.usedJoints.length;
            if (pose.length < joints) {
                pose = OpenMatrix4f.allocateMatrixArray(joints);
                origin = OpenMatrix4f.allocateMatrixArray(joints);
            }
            for (int i = 0; i < joints; i++) {
                int joint = candidate.usedJoints[i];
                var bone = owner.searchJointById(joint);
                if (joint >= matrices.length || matrices[joint] == null || bone == null || bone.getToOrigin() == null) return false;
                pose[i].load(matrices[joint]);
                origin[i].load(bone.getToOrigin());
            }
            return true;
        }

        void invalidate() { layout = null; }

        boolean hasOtherOwner(Armature candidate) {
            Armature owner = armature == null ? null : armature.get();
            return layout != null && owner != null && owner != candidate;
        }

        void ready(Layout candidate) {
            layout = candidate;
        }
    }
}
