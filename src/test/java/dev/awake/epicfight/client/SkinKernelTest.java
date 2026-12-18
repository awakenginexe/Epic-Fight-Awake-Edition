// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.asset.JsonAssetLoader;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.io.IOException;
import java.util.Objects;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SkinKernelTest {
    private static final String[] MODELS = {"entity/biped", "entity/biped_old_texture", "armor/chestplate"};

    @Test
    void passesTheViewTransformCheck() {
        assertTrue(SkinKernel.available());
    }

    @Test
    void matchesPerVertexDeformationBitForBit() throws IOException {
        Random random = new Random(20_14_17);
        for (String name : MODELS) {
            SkinnedMesh mesh = mesh(name);
            RetainedGeometry.Layout layout = new RetainedGeometry(part -> part.getVanillaPartTransform() == null).layout(mesh);
            assertNotNull(layout, name);
            SkinKernel kernel = layout.kernel();
            assertNotNull(kernel, name);
            for (int round = 0; round < 16; round++) {
                OpenMatrix4f[] model = OpenMatrix4f.allocateMatrixArray(64);
                for (OpenMatrix4f matrix : model) matrix.load(matrix(random));
                Matrix4f view = round % 4 == 3 ? perspective(random) : affine(random);
                Matrix3f normalMatrix = new Matrix3f(view).invert().transpose();
                float[] actual = new float[layout.samples.length * 6];
                kernel.deform(model, view, normalMatrix, actual, null, layout.samples.length);
                float[] expected = reference(mesh, layout, model, view, normalMatrix);
                for (int i = 0; i < expected.length; i++) {
                    assertEquals(Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(actual[i]),
                            name + " round " + round + " component " + i);
                }
            }
        }
    }

    @Test
    void reuseDependsOnJointValuesAndReappliesTheCurrentView() throws IOException {
        SkinnedMesh mesh = mesh("entity/biped");
        var layout = new RetainedGeometry(part -> true).layout(mesh);
        var kernel = layout.createKernel(true);
        OpenMatrix4f[] model = OpenMatrix4f.allocateMatrixArray(64);
        var actual = new float[layout.samples.length * 6];
        for (int frame = 0; frame < 5; frame++) {
            if (frame == 3) model[layout.usedJointIds()[0]].m31 = 0.25F;
            Matrix4f view = new Matrix4f().translate(frame, 0, 1).rotateY(frame);
            Matrix3f normal = new Matrix3f(view);
            boolean hit = kernel.deform(model, view, normal, actual, null, layout.samples.length);
            assertEquals(frame != 0 && frame != 3, hit);
            org.junit.jupiter.api.Assertions.assertArrayEquals(reference(mesh, layout, model, view, normal), actual);
        }
    }

    @Test
    void everySingleJointEditAlsoUpdatesBlendedSamples() throws IOException {
        var random = new Random(11);
        for (String name : MODELS) {
            var mesh = mesh(name);
            var layout = new RetainedGeometry(part -> true).layout(mesh);
            var kernel = layout.createKernel(true);
            var model = OpenMatrix4f.allocateMatrixArray(64);
            var actual = new float[layout.samples.length * 6];
            var view = new Matrix4f().rotateX(0.7f);
            var normal = new Matrix3f(view);
            var reference = new BulkVertices();
            var direct = new BulkVertices();
            for (int joint : layout.usedJointIds()) {
                model[joint].m10 = random.nextFloat();
                model[joint].m32 = random.nextFloat();
                kernel.deform(model, view, normal, actual, null, layout.samples.length);
                org.junit.jupiter.api.Assertions.assertArrayEquals(reference(mesh, layout, model, view, normal), actual);
                kernel.deformPacked(model, view, normal);
                assertPacked(mesh, layout, kernel, actual, joint, reference, direct);
            }
        }
    }

    private static void assertPacked(SkinnedMesh mesh, RetainedGeometry.Layout layout, SkinKernel kernel,
                                     float[] actual, int overlay, BulkVertices reference, BulkVertices direct) {
        int[] packed = new int[layout.samples.length];
        for (int i = 0; i < packed.length; i++) packed[i] = BulkVertices.packNormal(actual, i * 6);
        var expected = reference.begin(RetainedGeometry.MAX_CORNERS);
        var gathered = direct.begin(RetainedGeometry.MAX_CORNERS);
        int end = 0;
        for (int p = 0; p < layout.parts.length; p++) {
            var part = layout.parts[p];
            int next = BulkVertices.pack(expected, end, part.sampleIds(), part.uvOffsets(), actual, packed,
                    mesh.uvs(), -1, 0xf000f0, overlay);
            assertEquals(next, kernel.packPart(gathered, end, p, part.uvOffsets(), mesh.uvs(), -1, 0xf000f0, overlay));
            end = next;
        }
        assertEquals(-1, expected.limit(end).mismatch(gathered.limit(end)));
    }

    @Test
    void retainedActorDoesNotPoisonIncrementalGeometry() throws IOException {
        var mesh = mesh("entity/biped");
        var layout = new RetainedGeometry(part -> true).layout(mesh);
        var kernel = layout.createKernel(true);
        var actor = OpenMatrix4f.allocateMatrixArray(64);
        float[] cache = new float[kernel.retainedFloats()];
        float[] actual = new float[layout.samples.length * 6];
        assertTrue(cache.length < actual.length);
        var view = new Matrix4f().translate(2, -1, 4).rotateY(0.8f);
        var normal = new Matrix3f(view);
        kernel.capture(actor, cache);
        var expected = reference(mesh, layout, actor, view, normal);
        actor[layout.usedJointIds()[0]].m31 = 2.0F;
        kernel.deform(actor, view, normal, actual, null, layout.samples.length);
        kernel.renderRetained(cache, view, normal, actual);
        org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual);
        kernel.renderRetained(cache, view, normal, null);
        assertPacked(mesh, layout, kernel, expected, 0, new BulkVertices(), new BulkVertices());
        kernel.deform(actor, view, normal, actual, null, layout.samples.length);
        org.junit.jupiter.api.Assertions.assertArrayEquals(reference(mesh, layout, actor, view, normal), actual);
    }

    @Test
    void writesOnlyTheRequestedSamples() throws IOException {
        Random random = new Random(7);
        SkinnedMesh mesh = mesh("entity/biped");
        RetainedGeometry.Layout layout = new RetainedGeometry(part -> part.getVanillaPartTransform() == null).layout(mesh);
        OpenMatrix4f[] model = OpenMatrix4f.allocateMatrixArray(64);
        for (OpenMatrix4f matrix : model) matrix.load(matrix(random));
        Matrix4f view = affine(random);
        Matrix3f normalMatrix = new Matrix3f(view);
        float[] expected = reference(mesh, layout, model, view, normalMatrix);
        float[] actual = new float[expected.length];
        java.util.Arrays.fill(actual, 12345.0F);
        int[] active = {5, 3, 40, 41, 300};
        layout.kernel().deform(model, view, normalMatrix, actual, active, active.length);
        for (int i = 0; i < layout.samples.length; i++) {
            final int sample = i;
            boolean written = java.util.Arrays.stream(active).anyMatch(a -> a == sample);
            for (int c = 0; c < 6; c++) {
                float value = actual[i * 6 + c];
                if (written) assertEquals(Float.floatToRawIntBits(expected[i * 6 + c]), Float.floatToRawIntBits(value));
                else assertEquals(12345.0F, value);
            }
        }
    }

    private static OpenMatrix4f matrix(Random random) {
        return JointTransform.fromPrimitives(random.nextFloat(), -random.nextFloat(), random.nextFloat(),
                random.nextFloat(), -random.nextFloat(), random.nextFloat(), random.nextFloat(),
                random.nextFloat() * 2, random.nextFloat() * 3, random.nextFloat()).toMatrix();
    }

    private static Matrix4f affine(Random random) {
        return new Matrix4f().translate(random.nextFloat() * 6 - 3, random.nextFloat() * 6 - 3, random.nextFloat() * 6 - 3)
                .rotateXYZ(random.nextFloat() * 6, random.nextFloat() * 6, random.nextFloat() * 6)
                .scale(0.7F + random.nextFloat() * 0.5F, 1.0F, 0.8F + random.nextFloat() * 0.4F);
    }

    private static Matrix4f perspective(Random random) {
        return new Matrix4f().perspective(1.2F + random.nextFloat() * 0.3F, 1.6F, 0.05F, 128.0F)
                .translate(random.nextFloat(), random.nextFloat(), random.nextFloat() - 3);
    }

    // The per-vertex formulas of CpuSkinning.deform followed by the JOML products of the previous deformView.
    private static float[] reference(SkinnedMesh mesh, RetainedGeometry.Layout layout, OpenMatrix4f[] model, Matrix4f view,
                                    Matrix3f normalMatrix) {
        float[] out = new float[layout.samples.length * 6];
        Vector4f position = new Vector4f();
        Vector3f normal = new Vector3f();
        for (int i = 0; i < layout.samples.length; i++) {
            VertexBuilder vertex = layout.samples[i];
            int positionSource = layout.positionSources[i], source = layout.normalSources[i];
            if (positionSource == i || source == i) {
                int p = vertex.position * 3, n = vertex.normal * 3;
                float x = mesh.positions()[p], y = mesh.positions()[p + 1], z = mesh.positions()[p + 2];
                float nx = mesh.normals()[n], ny = mesh.normals()[n + 1], nz = mesh.normals()[n + 2];
                float px = 0, py = 0, pz = 0, ox = 0, oy = 0, oz = 0;
                int influences = mesh.affectingJointCounts()[vertex.position];
                for (int j = 0; j < influences; j++) {
                    OpenMatrix4f m = model[mesh.affectingJointIndices()[vertex.position][j]];
                    float weight = mesh.weights()[mesh.affectingWeightIndices()[vertex.position][j]];
                    px = (m.m00 * x + m.m10 * y + m.m20 * z + m.m30) * weight + px;
                    py = (m.m01 * x + m.m11 * y + m.m21 * z + m.m31) * weight + py;
                    pz = (m.m02 * x + m.m12 * y + m.m22 * z + m.m32) * weight + pz;
                    ox = (m.m00 * nx + m.m10 * ny + m.m20 * nz + 0.0F) * weight + ox;
                    oy = (m.m01 * nx + m.m11 * ny + m.m21 * nz + 0.0F) * weight + oy;
                    oz = (m.m02 * nx + m.m12 * ny + m.m22 * nz + 0.0F) * weight + oz;
                }
                if (positionSource == i) {
                    position.set(px, py, pz, 1.0F).mul(view);
                    out[i * 6] = position.x;
                    out[i * 6 + 1] = position.y;
                    out[i * 6 + 2] = position.z;
                }
                if (source == i) {
                    normal.set(ox, oy, oz).mul(normalMatrix);
                    out[i * 6 + 3] = normal.x;
                    out[i * 6 + 4] = normal.y;
                    out[i * 6 + 5] = normal.z;
                }
            }
            if (positionSource != i) System.arraycopy(out, positionSource * 6, out, i * 6, 3);
            if (source != i) System.arraycopy(out, source * 6 + 3, out, i * 6 + 3, 3);
        }
        return out;
    }

    private static SkinnedMesh mesh(String model) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath("epicfight", "animmodels/" + model + ".json");
        try (var input = Objects.requireNonNull(SkinKernelTest.class.getResourceAsStream(
                "/assets/" + id.getNamespace() + "/" + id.getPath()), model)) {
            return new JsonAssetLoader(input, id).loadSkinnedMesh(SkinnedMesh::new);
        }
    }
}
