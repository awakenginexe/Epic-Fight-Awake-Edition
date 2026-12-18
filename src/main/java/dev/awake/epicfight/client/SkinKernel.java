// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.joml.Matrix3f;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

/**
 * Array-based deformation for one compiled mesh layout. Unique positions and unique weighted normals are stored in
 * structure-of-arrays form and grouped by their single influencing joint. Each group applies one joint matrix over
 * contiguous arrays, which the JIT can compile to wide loads and stores. Vertices with several influences keep the
 * scalar blend. Every float operation runs in the order of Epic Fight's per-vertex loop and of the JOML matrix
 * products that follow it, so results match the previous path bit for bit. The first use checks the view transform
 * against JOML on this runtime and disables the kernel when they differ.
 */
final class SkinKernel {
    private static final int AFFINE = Matrix4fc.PROPERTY_AFFINE;
    private static final boolean AVAILABLE = verifyViewTransform();

    private final int[] positionSlot, normalSlot, normalBytes;
    private final int[][] cornerSlots;
    private final Cloud positions, normals;
    private final int[] joints;
    private final OpenMatrix4f[] saved;
    private boolean ready;

    private SkinKernel(int[] positionSlot, int[] normalSlot, Cloud positions, Cloud normals, int[] joints,
                       RetainedGeometry.Part[] parts) {
        this.positionSlot = positionSlot;
        this.normalSlot = normalSlot;
        this.positions = positions;
        this.normals = normals;
        normalBytes = new int[normals.size()];
        cornerSlots = new int[parts.length][];
        for (int p = 0; p < parts.length; p++) {
            int[] ids = parts[p].sampleIds();
            int[] slots = cornerSlots[p] = new int[ids.length];
            for (int i = 0; i < ids.length; i++) {
                slots[i] = positionSlot[ids[i]] | (normalSlot[ids[i]] << 16);
            }
        }
        this.joints = joints;
        saved = joints == null ? null : OpenMatrix4f.allocateMatrixArray(joints.length);
    }

    String describe() {
        return "positions=" + positions.size() + " (rigid groups " + positions.groupJoint.length + ", blended "
                + (positions.size() - positions.blendedStart) + "), normals=" + normals.size() + " (rigid groups "
                + normals.groupJoint.length + ", blended " + (normals.size() - normals.blendedStart) + "), signatures "
                + positions.signatures() + "/" + normals.signatures();
    }

    static boolean available() {
        return AVAILABLE;
    }

    /**
     * Builds the kernel for the samples of a captured layout.
     *
     * @param samples sample vertices, each naming a mesh position and normal
     * @param positionSources the first sample that uses the same position
     * @param normalSources the first sample with the same normal and influences
     */
    static SkinKernel create(VertexBuilder[] samples, int[] positionSources, int[] normalSources, float[] meshPositions,
                             float[] meshNormals, float[] weights, int[] counts, long[] influences,
                             int[] usedJoints, RetainedGeometry.Part[] parts) {
        int[] offsets = new int[counts.length + 1];
        for (int i = 0; i < counts.length; i++) offsets[i + 1] = offsets[i] + counts[i];
        int[] positionOwner = new int[samples.length], normalOwner = new int[samples.length];
        int uniquePositions = 0, uniqueNormals = 0;
        for (int i = 0; i < samples.length; i++) {
            if (positionSources[i] == i) positionOwner[i] = uniquePositions++;
            if (normalSources[i] == i) normalOwner[i] = uniqueNormals++;
        }
        Entry[] positionEntries = new Entry[uniquePositions], normalEntries = new Entry[uniqueNormals];
        for (int i = 0; i < samples.length; i++) {
            VertexBuilder sample = samples[i];
            int position = sample.position;
            if (positionSources[i] == i) {
                positionEntries[positionOwner[i]] = entry(positionOwner[i], meshPositions, position, position, offsets, influences, weights);
            }
            if (normalSources[i] == i) {
                normalEntries[normalOwner[i]] = entry(normalOwner[i], meshNormals, sample.normal, position, offsets, influences, weights);
            }
        }
        Cloud positionCloud = Cloud.build(positionEntries), normalCloud = Cloud.build(normalEntries);
        int[] positionSlot = new int[samples.length], normalSlot = new int[samples.length];
        for (int i = 0; i < samples.length; i++) {
            positionSlot[i] = positionCloud.slotOf[positionOwner[positionSources[i]]];
            normalSlot[i] = normalCloud.slotOf[normalOwner[normalSources[i]]];
        }
        return new SkinKernel(positionSlot, normalSlot, positionCloud, normalCloud, usedJoints, parts);
    }

    private static Entry entry(int index, float[] source, int vertex, int position, int[] offsets, long[] influences,
                               float[] weights) {
        int start = offsets[position], count = offsets[position + 1] - start;
        int[] ids = new int[count];
        float[] values = new float[count];
        for (int i = 0; i < count; i++) {
            long pair = influences[start + i];
            ids[i] = (int) (pair >>> 32);
            values[i] = weights[(int) pair];
        }
        return new Entry(index, source[vertex * 3], source[vertex * 3 + 1], source[vertex * 3 + 2], ids, values);
    }

    private boolean skin(OpenMatrix4f[] model) {
        long changed = saved == null ? -1L : changedJoints(model);
        if (changed != 0) {
            ready = false;
            positions.skin(model, true, changed);
            normals.skin(model, false, changed);
            ready = true;
        }
        return changed == 0;
    }

    private boolean transform(OpenMatrix4f[] model, Matrix4f view, Matrix3f normalMatrix) {
        boolean hit = skin(model);
        applyView(view, normalMatrix);
        return hit;
    }

    private void applyView(Matrix4f view, Matrix3f normalMatrix) {
        positions.transformPositions(view);
        normals.transformNormals(normalMatrix);
    }

    private long changedJoints(OpenMatrix4f[] model) {
        long changed = ready ? 0 : -1L;
        for (int i = 0; i < joints.length; i++) {
            int joint = joints[i];
            if (ready && ChangedPoseBuffer.same(saved[i], model[joint])) continue;
            changed |= 1L << joint;
            saved[i].load(model[joint]);
        }
        return changed;
    }

    boolean deformPacked(OpenMatrix4f[] model, Matrix4f view, Matrix3f normalMatrix) {
        boolean hit = transform(model, view, normalMatrix);
        packNormals();
        return hit;
    }

    int packPart(ByteBuffer out, int offset, int part, int[] uvOffsets, float[] uv, int color, int light, int overlay) {
        return BulkVertices.packView(out, offset, cornerSlots[part], uvOffsets, positions.x, positions.y, positions.z,
                normalBytes, uv, color, light, overlay);
    }

    private void packNormals() {
        for (int i = 0; i < normalBytes.length; i++) {
            normalBytes[i] = BulkVertices.packNormal(normals.x[i], normals.y[i], normals.z[i]);
        }
    }

    boolean deform(OpenMatrix4f[] model, Matrix4f view, Matrix3f normalMatrix, float[] vertices, int[] active, int count) {
        boolean hit = transform(model, view, normalMatrix);
        scatter(vertices, active, count, positions.x, positions.y, positions.z, normals.x, normals.y, normals.z);
        return hit;
    }

    int retainedFloats() { return (positions.size() + normals.size()) * 3; }

    void capture(OpenMatrix4f[] model, float[] cache) {
        skin(model);
        positions.save(cache, 0);
        normals.save(cache, positions.size() * 3);
    }

    void renderRetained(float[] cache, Matrix4f view, Matrix3f normalMatrix, float[] vertices) {
        // This actor can differ from the last model associated with the saved joint matrices.
        ready = false;
        positions.restore(cache, 0);
        normals.restore(cache, positions.size() * 3);
        applyView(view, normalMatrix);
        if (vertices == null) packNormals();
        else scatter(vertices, null, positionSlot.length, positions.x, positions.y, positions.z, normals.x, normals.y, normals.z);
    }

    private void scatter(float[] vertices, int[] active, int count, float[] px, float[] py, float[] pz,
                         float[] nx, float[] ny, float[] nz) {
        if (active == null) {
            for (int i = 0; i < positionSlot.length; i++) {
                int p = positionSlot[i], n = normalSlot[i], o = i * 6;
                vertices[o] = px[p];
                vertices[o + 1] = py[p];
                vertices[o + 2] = pz[p];
                vertices[o + 3] = nx[n];
                vertices[o + 4] = ny[n];
                vertices[o + 5] = nz[n];
            }
        } else {
            for (int s = 0; s < count; s++) {
                int i = active[s], p = positionSlot[i], n = normalSlot[i], o = i * 6;
                vertices[o] = px[p];
                vertices[o + 1] = py[p];
                vertices[o + 2] = pz[p];
                vertices[o + 3] = nx[n];
                vertices[o + 4] = ny[n];
                vertices[o + 5] = nz[n];
            }
        }
    }

    private record Entry(int index, float x, float y, float z, int[] joints, float[] weights) {}

    /** Bind-pose vectors in group order with their skinned results. Single-influence groups come first. */
    private static final class Cloud {
        final int[] slotOf;
        final float[] bindX, bindY, bindZ;
        final float[] x, y, z, modelX, modelY, modelZ;
        private final int[] groupJoint, groupStart;
        private final float[] groupWeight;
        private final int blendedStart;
        private final int[] influenceStart, influenceJoint;
        private final float[] influenceWeight;
        private final long[] blendJoints;

        private Cloud(int[] slotOf, float[] bindX, float[] bindY, float[] bindZ, int[] groupJoint, int[] groupStart,
                      float[] groupWeight, int blendedStart, int[] influenceStart, int[] influenceJoint, float[] influenceWeight) {
            this.slotOf = slotOf;
            this.bindX = bindX;
            this.bindY = bindY;
            this.bindZ = bindZ;
            modelX = new float[bindX.length];
            modelY = new float[bindX.length];
            modelZ = new float[bindX.length];
            x = new float[bindX.length];
            y = new float[bindX.length];
            z = new float[bindX.length];
            this.groupJoint = groupJoint;
            this.groupStart = groupStart;
            this.groupWeight = groupWeight;
            this.blendedStart = blendedStart;
            this.influenceStart = influenceStart;
            this.influenceJoint = influenceJoint;
            this.influenceWeight = influenceWeight;
            // The layout validates every joint ID against the 64-joint limit.
            blendJoints = new long[influenceStart.length - 1];
            for (int b = 0; b < blendJoints.length; b++) {
                for (int i = influenceStart[b]; i < influenceStart[b + 1]; i++) blendJoints[b] |= 1L << influenceJoint[i];
            }
        }

        void save(float[] cache, int offset) {
            System.arraycopy(modelX, 0, cache, offset, size());
            System.arraycopy(modelY, 0, cache, offset + size(), size());
            System.arraycopy(modelZ, 0, cache, offset + size() * 2, size());
        }

        void restore(float[] cache, int offset) {
            System.arraycopy(cache, offset, modelX, 0, size());
            System.arraycopy(cache, offset + size(), modelY, 0, size());
            System.arraycopy(cache, offset + size() * 2, modelZ, 0, size());
        }

        int size() { return bindX.length; }

        int signatures() {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int b = 0; b < bindX.length - blendedStart; b++) {
                StringBuilder key = new StringBuilder();
                for (int i = influenceStart[b]; i < influenceStart[b + 1]; i++) {
                    key.append(influenceJoint[i]).append(':').append(Float.floatToRawIntBits(influenceWeight[i])).append(',');
                }
                seen.add(key.toString());
            }
            return seen.size();
        }

        static Cloud build(Entry[] entries) {
            Integer[] order = new Integer[entries.length];
            for (int i = 0; i < order.length; i++) order[i] = i;
            // Single-influence entries sort by joint then weight bits. Blended entries follow in discovery order.
            Arrays.sort(order, (a, b) -> {
                int c = Long.compare(key(entries[a]), key(entries[b]));
                return c != 0 ? c : Integer.compare(a, b);
            });
            int rigid = 0;
            while (rigid < order.length && entries[order[rigid]].joints.length == 1) rigid++;
            int[] slotOf = new int[entries.length];
            float[] bx = new float[entries.length], by = new float[entries.length], bz = new float[entries.length];
            int groups = 0;
            int[] groupJoint = new int[rigid], groupStart = new int[rigid + 1];
            float[] groupWeight = new float[rigid];
            long previous = Long.MIN_VALUE;
            for (int slot = 0; slot < order.length; slot++) {
                Entry entry = entries[order[slot]];
                slotOf[entry.index] = slot;
                bx[slot] = entry.x;
                by[slot] = entry.y;
                bz[slot] = entry.z;
                if (slot < rigid && (groups == 0 || key(entry) != previous)) {
                    groupJoint[groups] = entry.joints[0];
                    groupWeight[groups] = entry.weights[0];
                    groupStart[groups++] = slot;
                    previous = key(entry);
                }
            }
            groupStart[groups] = rigid;
            int blended = order.length - rigid, influences = 0;
            int[] influenceStart = new int[blended + 1];
            for (int i = 0; i < blended; i++) {
                influenceStart[i] = influences;
                influences += entries[order[rigid + i]].joints.length;
            }
            influenceStart[blended] = influences;
            int[] influenceJoint = new int[influences];
            float[] influenceWeight = new float[influences];
            for (int i = 0; i < blended; i++) {
                Entry entry = entries[order[rigid + i]];
                System.arraycopy(entry.joints, 0, influenceJoint, influenceStart[i], entry.joints.length);
                System.arraycopy(entry.weights, 0, influenceWeight, influenceStart[i], entry.joints.length);
            }
            return new Cloud(slotOf, bx, by, bz, Arrays.copyOf(groupJoint, groups), Arrays.copyOf(groupStart, groups + 1),
                    Arrays.copyOf(groupWeight, groups), rigid, influenceStart, influenceJoint, influenceWeight);
        }

        private static long key(Entry entry) {
            return entry.joints.length == 1
                    ? ((long) entry.joints[0] << 32) | (Float.floatToRawIntBits(entry.weights[0]) & 0xFFFFFFFFL)
                    : Long.MAX_VALUE;
        }

        /** Normals add the 0.0F that Epic Fight uses in place of the joint translation. */
        void skin(OpenMatrix4f[] model, boolean translate, long changed) {
            final float[] bindX = this.bindX, bindY = this.bindY, bindZ = this.bindZ;
            final float[] x = modelX, y = modelY, z = modelZ;
            for (int g = 0; g < groupJoint.length; g++) {
                if ((changed & (1L << groupJoint[g])) == 0) continue;
                OpenMatrix4f m = model[groupJoint[g]];
                float m00 = m.m00, m10 = m.m10, m20 = m.m20, m30 = translate ? m.m30 : 0.0F;
                float m01 = m.m01, m11 = m.m11, m21 = m.m21, m31 = translate ? m.m31 : 0.0F;
                float m02 = m.m02, m12 = m.m12, m22 = m.m22, m32 = translate ? m.m32 : 0.0F;
                float w = groupWeight[g];
                for (int k = groupStart[g], end = groupStart[g + 1]; k < end; k++) {
                    float vx = bindX[k], vy = bindY[k], vz = bindZ[k];
                    x[k] = (m00 * vx + m10 * vy + m20 * vz + m30) * w + 0.0F;
                    y[k] = (m01 * vx + m11 * vy + m21 * vz + m31) * w + 0.0F;
                    z[k] = (m02 * vx + m12 * vy + m22 * vz + m32) * w + 0.0F;
                }
            }
            for (int k = blendedStart; k < bindX.length; k++) {
                float vx = bindX[k], vy = bindY[k], vz = bindZ[k];
                float ox = 0.0F, oy = 0.0F, oz = 0.0F;
                int blended = k - blendedStart;
                if (changed != -1L && (blendJoints[blended] & changed) == 0) continue;
                for (int i = influenceStart[blended], end = influenceStart[blended + 1]; i < end; i++) {
                    OpenMatrix4f m = model[influenceJoint[i]];
                    float w = influenceWeight[i];
                    float t0 = translate ? m.m30 : 0.0F, t1 = translate ? m.m31 : 0.0F, t2 = translate ? m.m32 : 0.0F;
                    ox = (m.m00 * vx + m.m10 * vy + m.m20 * vz + t0) * w + ox;
                    oy = (m.m01 * vx + m.m11 * vy + m.m21 * vz + t1) * w + oy;
                    oz = (m.m02 * vx + m.m12 * vy + m.m22 * vz + t2) * w + oz;
                }
                x[k] = ox;
                y[k] = oy;
                z[k] = oz;
            }
        }

        void transformPositions(Matrix4f view) {
            final float[] x = this.x, y = this.y, z = this.z;
            if ((view.properties() & AFFINE) != 0) {
                float m00 = view.m00(), m10 = view.m10(), m20 = view.m20(), m30 = view.m30();
                float m01 = view.m01(), m11 = view.m11(), m21 = view.m21(), m31 = view.m31();
                float m02 = view.m02(), m12 = view.m12(), m22 = view.m22(), m32 = view.m32();
                for (int k = 0; k < x.length; k++) {
                    float vx = modelX[k], vy = modelY[k], vz = modelZ[k];
                    x[k] = org.joml.Math.fma(m00, vx, org.joml.Math.fma(m10, vy, org.joml.Math.fma(m20, vz, m30 * 1.0F)));
                    y[k] = org.joml.Math.fma(m01, vx, org.joml.Math.fma(m11, vy, org.joml.Math.fma(m21, vz, m31 * 1.0F)));
                    z[k] = org.joml.Math.fma(m02, vx, org.joml.Math.fma(m12, vy, org.joml.Math.fma(m22, vz, m32 * 1.0F)));
                }
                return;
            }
            Vector4f point = new Vector4f();
            for (int k = 0; k < x.length; k++) {
                point.set(modelX[k], modelY[k], modelZ[k], 1.0F).mul(view);
                x[k] = point.x;
                y[k] = point.y;
                z[k] = point.z;
            }
        }

        void transformNormals(Matrix3f matrix) {
            final float[] x = this.x, y = this.y, z = this.z;
            float m00 = matrix.m00(), m10 = matrix.m10(), m20 = matrix.m20();
            float m01 = matrix.m01(), m11 = matrix.m11(), m21 = matrix.m21();
            float m02 = matrix.m02(), m12 = matrix.m12(), m22 = matrix.m22();
            for (int k = 0; k < x.length; k++) {
                float vx = modelX[k], vy = modelY[k], vz = modelZ[k];
                x[k] = org.joml.Math.fma(m00, vx, org.joml.Math.fma(m10, vy, m20 * vz));
                y[k] = org.joml.Math.fma(m01, vx, org.joml.Math.fma(m11, vy, m21 * vz));
                z[k] = org.joml.Math.fma(m02, vx, org.joml.Math.fma(m12, vy, m22 * vz));
            }
        }
    }

    // Compares the fused view loops with JOML's own products on this runtime. Any difference disables the kernel.
    private static boolean verifyViewTransform() {
        try {
            Random random = new Random(0x5EED);
            for (int round = 0; round < 24; round++) {
                Matrix4f view = new Matrix4f().translate(random.nextFloat() * 8 - 4, random.nextFloat() * 8 - 4, random.nextFloat() * 8 - 4)
                        .rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6)
                        .scale(0.5F + random.nextFloat(), 0.5F + random.nextFloat(), 0.5F + random.nextFloat());
                Matrix3f normal = new Matrix3f(view);
                Cloud cloud = Cloud.build(new Entry[] {new Entry(0, random.nextFloat() * 4 - 2, random.nextFloat() * 4 - 2,
                        random.nextFloat() * 4 - 2, new int[0], new float[0])});
                float x = cloud.modelX[0] = random.nextFloat() * 4 - 2, y = cloud.modelY[0] = random.nextFloat() * 4 - 2,
                        z = cloud.modelZ[0] = random.nextFloat() * 4 - 2;
                Vector4f point = new Vector4f(x, y, z, 1.0F).mul(view);
                Vector3f direction = new Vector3f(x, y, z).mul((Matrix3fc) normal);
                cloud.transformPositions(view);
                if (!same(point.x, cloud.x[0]) || !same(point.y, cloud.y[0]) || !same(point.z, cloud.z[0])) return false;
                cloud.transformNormals(normal);
                if (!same(direction.x, cloud.x[0]) || !same(direction.y, cloud.y[0]) || !same(direction.z, cloud.z[0])) return false;
            }
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean same(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }
}
