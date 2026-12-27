// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.MeshPartDefinition;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.client.model.transformer.VanillaModelTransformer.VanillaMeshPartDefinition;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class CpuSkinningTest {
    @Test
    void customVertexAccessorsKeepUpstreamDrawAndChangeSubmittedAttributes() {
        verifyAccessors(false);
    }

    static void verifyAccessors(boolean withGl) {
        Map<String, Number[]> data = Map.of(
                "positions", new Number[]{1F, 2F, 3F}, "normals", new Number[]{0F, 1F, 0F},
                "uvs", new Number[]{0F, 1F}, "weights", new Number[]{1F},
                "vcounts", new Number[]{1}, "vindices", new Number[]{0, 0});
        var vertex = new VertexBuilder(0, 0, 0);
        var mesh = new SkinnedMesh(data, Map.of(new Part("body", null), List.of(vertex, vertex, vertex)), null, null) {
            int positionsRead, normalsRead;

            @Override public void getVertexPosition(int id, Vector4f out, OpenMatrix4f[] poses) {
                super.getVertexPosition(id, out, poses);
                out.x += ++positionsRead;
            }

            @Override public void getVertexNormal(int id, int normal, Vector3f out, OpenMatrix4f[] poses) {
                super.getVertexNormal(id, normal, out, poses);
                out.z -= ++normalsRead;
            }
        };
        PoseStack stack = new PoseStack();
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Armature armature = new Armature("body", 1, root, Map.of("root", root));
        armature.bakeOriginMatrices();
        OpenMatrix4f[] poses = {new OpenMatrix4f()};
        List<List<Number>> output = new ArrayList<>();
        var draw = capture(output);
        assertFalse(CpuSkinning.draw(mesh, stack, null, draw, 42, 1, 1, 1, 1, 7, armature, poses));
        assertTrue(output.isEmpty());
        // The upstream static initializer allocates an SSBO even for CPU draws.
        if (withGl) mesh.drawPosed(stack, null, draw, 42, 1, 1, 1, 1, 7, armature, poses);
        else drawReference(mesh, stack, draw, armature, poses);
        assertEquals(3, mesh.positionsRead);
        assertEquals(3, mesh.normalsRead);
        assertEquals(List.of(2F, 3F, 4F), output.stream().map(v -> v.get(0)).toList());
        assertEquals(List.of(-1F, -2F, -3F), output.stream().map(v -> v.get(5)).toList());
    }

    @Test
    void indigoOnlyAcceptsTheKnownSpriteTracker() {
        String tracker = "me.jellysquid.mods.sodium.mixin.modcompat.fabric_renderer_indigo.ItemRenderContextMixin";
        assertTrue(IndigoQuads.knownHooks(java.util.Set.of()));
        assertTrue(IndigoQuads.knownHooks(java.util.Set.of(tracker)));
        assertFalse(IndigoQuads.knownHooks(java.util.Set.of(tracker, "addon.ChangesQuads")));
        assertFalse(IndigoQuads.knownHooks(java.util.Set.of("unknown")));
        assertTrue(IndigoQuads.allowsOculusState(false, false, false));
        assertTrue(IndigoQuads.allowsOculusState(true, true, true));
        assertFalse(IndigoQuads.allowsOculusState(true, true, false));
        assertFalse(IndigoQuads.allowsOculusState(true, false, true));
    }

    @Test
    void armorPassUsesWeakOwnerClearsOnExceptionAndLifecycleUnloadDropsCache() throws ReflectiveOperationException {
        VertexBuilder a = new VertexBuilder(0, 0, 0);
        SkinnedMesh mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{1F, 2F, 3F}, "normals", new Number[]{0F, 1F, 0F},
                "uvs", new Number[]{0F, 0F}, "weights", new Number[]{1F},
                "vcounts", new Number[]{1}, "vindices", new Number[]{0, 0}),
                Map.of(new Part("base", null), List.of(a, a, a)), null, null);
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Armature armature = new Armature("armor", 1, root, Map.of("root", root));
        armature.bakeOriginMatrices();
        OpenMatrix4f[] poses = {new OpenMatrix4f()};
        RetainedGeometry layouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        CpuSkinning.ArmorPass pass = new CpuSkinning.ArmorPass(layouts);
        pass.begin(mesh);
        pass.setOwner(armature);
        assertTrue(pass.matchesOwner(armature));
        assertSame(mesh, pass.currentMesh());

        Mesh.DrawingFunction failing = (buf, x, y, z, nx, ny, nz, light, r, g, b, al, u, v, overlay) -> {
            throw new IllegalStateException("simulated armor draw failure");
        };
        assertThrows(IllegalStateException.class, () ->
                CpuSkinning.drawArmor(mesh, new PoseStack(), null, failing, 42, 1, 1, 1, 1, 0, armature, poses, pass));
        assertNull(pass.currentMesh());
        assertFalse(pass.matchesOwner(armature));

        // Verify ClientLifecycle unload clears CpuSkinning retained layouts.
        var field = CpuSkinning.class.getDeclaredField("SCRATCH");
        field.setAccessible(true);
        Object scratch = ((ThreadLocal<?>) field.get(null)).get();
        var layoutsMethod = CpuSkinning.class.getDeclaredMethod("layouts");
        layoutsMethod.setAccessible(true);
        try {
            Object before = layoutsMethod.invoke(scratch);
            ClientLifecycle.clearNowForTest();
            assertNotSame(before, layoutsMethod.invoke(scratch));
        } finally {
            CpuSkinning.clearRetainedGeometry();
        }
    }

    @Test
    void layoutValidationSupportsBothArrayListAndNonArrayListVertexLists() {
        VertexBuilder a = new VertexBuilder(0, 0, 0), b = new VertexBuilder(1, 0, 0);
        List<VertexBuilder> linked = new java.util.LinkedList<>(List.of(a, b, a, b, a));
        Map<String, Number[]> data = Map.of(
                "positions", new Number[]{0F, 0F, 0F, 1F, 0F, 0F}, "normals", new Number[]{1F, 0F, 0F},
                "uvs", new Number[]{0F, 1F}, "weights", new Number[]{1F}, "vcounts", new Number[]{1, 1},
                "vindices", new Number[]{0, 0, 0, 0});
        SkinnedMesh mesh = new SkinnedMesh(data, Map.of(new Part("body", null), linked), null, null);
        RetainedGeometry cache = new RetainedGeometry(part -> true);
        var layout = cache.layout(mesh);
        assertNotNull(layout);
        assertSame(layout, cache.layout(mesh));
        linked.set(4, new VertexBuilder(0, 0, 0));
        assertNull(cache.layout(mesh));
        linked.set(4, a);
        assertSame(layout, cache.layout(mesh));
    }

    @Test
    void indexedSkinningPreservesDrawOrderAndVertexAttributesAcrossPartsAndDraws() {
        List<VertexBuilder> vertices = VertexBuilder.create(new int[]{0, 0, 0, 1, 0, 1, 0, 1, 0, 0, 1, 1, 1, 0, 1});
        Map<String, Number[]> data = Map.of(
                "positions", new Number[]{1F, 2F, 3F, -2F, -3F, 4F},
                "normals", new Number[]{0F, 1F, 0F, 0F, 0F, -1F},
                "uvs", new Number[]{0.1F, 0.2F, 0.7F, 0.8F},
                "weights", new Number[]{0.1F, 0.9F, 1F},
                "vcounts", new Number[]{2, 1},
                "vindices", new Number[]{0, 0, 1, 1, 0, 2});
        SkinnedMesh mesh = new SkinnedMesh(data, Map.of(new Part("body", null), vertices,
                new Part("armor", () -> OpenMatrix4f.createTranslation(0, 7, 3)), vertices,
                new Part("hidden", null), vertices), null, null);
        mesh.getPart("hidden").setHidden(true);
        Joint root = new Joint("root", 0, OpenMatrix4f.createTranslation(1, -1, 1));
        Joint child = new Joint("child", 1, new OpenMatrix4f());
        root.addSubJoints(child);
        Armature armature = new Armature("test", 2, root, Map.of("root", root, "child", child));
        armature.bakeOriginMatrices();
        PoseStack stack = new PoseStack();
        stack.translate(-5, 1, 3);
        stack.scale(1.5F, 2, 0.25F);

        for (int draw = 0; draw < 3; draw++) {
            OpenMatrix4f[] matrices = {new OpenMatrix4f(), OpenMatrix4f.createTranslation(draw, 1, 2)};
            List<List<Number>> upstream = new ArrayList<>();
            List<List<Number>> optimized = new ArrayList<>();
            drawReference(mesh, stack, capture(upstream), armature, matrices);
            assertTrue(CpuSkinning.draw(mesh, stack, null, capture(optimized), 42, 0.25F, 0.75F, 0.1F, 0.5F,
                    7, armature, matrices, null, 0));
            assertEquals(2 * vertices.size(), upstream.size());
            assertEquals(upstream, optimized);
        }
    }

    @Test
    void bulkSubmissionWritesTheSameBytesAsStockVertexSubmission() {
        VertexBuilder a = new VertexBuilder(0, 0, 0);
        VertexBuilder b = new VertexBuilder(0, 1, 0);
        VertexBuilder c = new VertexBuilder(1, 0, 1);
        VertexBuilder d = new VertexBuilder(2, 1, 0);
        SkinnedMesh mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{1F, 2F, 3F, -1F, -2F, 2F, 4F, 1F, 2F},
                "normals", new Number[]{1F, 0F, 0F, 0F, -0.6F, 0.8F},
                "uvs", new Number[]{0F, 0F, 0.5F, 0.7F},
                "weights", new Number[]{0.3F, 0.7F},
                "vcounts", new Number[]{2, 2, 2},
                "vindices", new Number[]{0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 1, 1}),
                Map.of(new Part("body", null), new ArrayList<>(List.of(a, b, c, a, c, b)),
                        new Part("overlay", null), List.of(d, c, b)), null, null);
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Joint child = new Joint("child", 1, OpenMatrix4f.createTranslation(-1, 0, 0));
        root.addSubJoints(child);
        Armature armature = new Armature("body", 2, root, Map.of("root", root, "child", child));
        armature.bakeOriginMatrices();
        RetainedGeometry layouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        PoseStack stack = new PoseStack();
        stack.translate(3, -2, 5);
        stack.scale(0.5F, 1.5F, 2);
        CpuSkinning.ArmorPass pass = new CpuSkinning.ArmorPass(layouts);

        for (int draw = 0; draw < 7; draw++) {
            boolean hideOverlay = draw == 1 || draw == 2 || draw == 3 || draw == 6;
            mesh.getPart("overlay").setHidden(hideOverlay);
            mesh.getPart("body").setHidden(draw == 5);
            OpenMatrix4f[] matrices = {new OpenMatrix4f(), OpenMatrix4f.createTranslation(draw, 1, 2)};
            matrices[1].m00 = 0.5F;
            BufferBuilder stock = new BufferBuilder(4096);
            BufferBuilder actual = new BufferBuilder(4096);
            stock.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            actual.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            assertTrue(BulkVertices.enabled());
            assertTrue(BulkVertices.accepts(actual));
            drawReference(mesh, stack, (buffer, x, y, z, nx, ny, nz, light, r, g, bl, al, u, v, overlay) ->
                    Mesh.DrawingFunction.NEW_ENTITY.draw(stock, x, y, z, nx, ny, nz, 0xF000F0, r, g, bl, al, u, v, 0x000A0003), armature, matrices);
            assertTrue(CpuSkinning.drawCompiled(mesh, stack, actual, Mesh.DrawingFunction.NEW_ENTITY, 0xF000F0, 0.25F, 0.75F,
                    0.1F, 0.5F, 0x000A0003, armature, matrices, layouts));
            if (draw == 2) {
                var full = layouts.layout(mesh);
                assertTrue(layouts.packedLayout(mesh, full).samples.length < full.samples.length);
            }
            pass.begin(mesh);
            for (int layer = 0; layer < 3; layer++) {
                if (layer == 2 && draw != 4) matrices[1].m01 = 0.8F;
                // Simulate addon edits after the packed subset and first armor pass have warmed.
                if (draw == 3 && layer == 1) mesh.positions()[0] = -8F;
                if (draw == 3 && layer == 2) mesh.positions()[0] = 1F;
                mesh.uvs()[0] = layer * 0.25F;
                int brightness = 0xF000F0 - layer;
                drawReference(mesh, stack, (buffer, x, y, z, nx, ny, nz, light, r, g, bl, al, u, v, overlay) ->
                        Mesh.DrawingFunction.NEW_ENTITY.draw(stock, x, y, z, nx, ny, nz, brightness, r, g, bl, al, u, v, 3), armature, matrices);
                // Switch to a callback and back without changing the pose. Neither representation can read stale scratch.
                Mesh.DrawingFunction route = draw == 4 && layer == 1
                        ? (dst, x, y, z, nx, ny, nz, light, r, g, bl, al, u, v, overlay) ->
                            Mesh.DrawingFunction.NEW_ENTITY.draw(dst, x, y, z, nx, ny, nz, light, r, g, bl, al, u, v, overlay)
                        : Mesh.DrawingFunction.NEW_ENTITY;
                assertTrue(CpuSkinning.drawArmor(mesh, stack, actual, route, brightness,
                        0.25F, 0.75F, 0.1F, 0.5F, 3, armature, matrices, pass));
            }
            BufferBuilder.RenderedBuffer expected = stock.end(), produced = actual.end();
            try {
                ByteBuffer left = expected.vertexBuffer(), right = produced.vertexBuffer();
                assertEquals(expected.drawState().vertexCount(), produced.drawState().vertexCount());
                assertEquals(4 * (hideOverlay ? 6 : draw == 5 ? 3 : 9), produced.drawState().vertexCount());
                assertEquals(left.remaining(), right.remaining());
                for (int i = 0; i < left.remaining(); i++) {
                    if (i % BulkVertices.STRIDE != BulkVertices.STRIDE - 1) {
                        assertEquals(left.get(left.position() + i), right.get(right.position() + i), "byte " + i);
                    }
                }
            } finally {
                expected.release();
                produced.release();
            }
        }
    }

    @Test
    void retainedBodyReappliesViewAndDrawAttributesAndRefreshesChangedInputs() {
        VertexBuilder a = new VertexBuilder(0, 0, 0);
        VertexBuilder b = new VertexBuilder(0, 1, 0);
        VertexBuilder c = new VertexBuilder(1, 0, 1);
        VertexBuilder d = new VertexBuilder(2, 1, 0);
        SkinnedMesh mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{1F, 2F, 3F, -1F, -2F, 2F, 4F, 1F, 2F},
                "normals", new Number[]{1F, 0F, 0F, 0F, 0F, 1F},
                "uvs", new Number[]{0F, 0F, 0.5F, 0.7F},
                "weights", new Number[]{0.3F, 0.7F},
                "vcounts", new Number[]{2, 2, 2},
                "vindices", new Number[]{0, 0, 1, 1, 1, 0, 0, 1, 0, 0, 1, 1}),
                Map.of(new Part("body", null), new ArrayList<>(List.of(a, b, c, a, c, b)),
                        new Part("overlay", null), List.of(d, c, b)), null, null);
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Joint child = new Joint("child", 1, OpenMatrix4f.createTranslation(-1, 0, 0));
        root.addSubJoints(child);
        Armature armature = new Armature("body", 2, root, Map.of("root", root, "child", child));
        armature.bakeOriginMatrices();
        OpenMatrix4f[] poses = {new OpenMatrix4f(), OpenMatrix4f.createTranslation(2, 3, 4)};
        poses[1].m00 = 0.5F;
        poses[1].m01 = 0.75F;
        RetainedGeometry cache = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        var layout = cache.layout(mesh);
        assertNotNull(layout);
        assertEquals(3, layout.samples.length);
        assertEquals(2, java.util.Arrays.stream(layout.normalSources).distinct().count());
        PoseStack camera = new PoseStack();

        compareWithRetained(mesh, armature, poses, camera, cache, 5, 42);
        assertTrue(cache.entry(5).matches(layout, armature, poses));
        Armature other = armature.deepCopy();
        assertTrue(cache.entry(5 + RetainedGeometry.SLOT_COUNT).hasOtherOwner(other));
        assertFalse(cache.entry(5 + RetainedGeometry.SLOT_COUNT).matches(layout, other, poses));
        camera.translate(7, -3, 2);
        camera.scale(0.5F, 2, 3);
        mesh.uvs()[1] = 0.9F;
        mesh.getPart("overlay").setHidden(true);
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 255);
        assertTrue(cache.entry(5).matches(layout, armature, poses));

        poses[1].m30 += 3;
        assertFalse(cache.entry(5).matches(layout, armature, poses));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 37);
        child.getToOrigin().m31 = 2;
        assertFalse(cache.entry(5).matches(layout, armature, poses));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 87);
        mesh.normals()[0] = -1;
        assertNull(cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 71);
        mesh.normals()[0] = 1;
        mesh.affectingJointIndices()[0][0] = 1;
        assertNull(cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 72);
        mesh.affectingJointIndices()[0][0] = 0;
        mesh.affectingWeightIndices()[0][0] = 1;
        assertNull(cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 73);
        mesh.affectingWeightIndices()[0][0] = 0;
        mesh.affectingJointCounts()[0] = 1;
        assertNull(cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 74);
        mesh.affectingJointCounts()[0] = 2;
        mesh.weights()[0] = 0.1F;
        assertNull(cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 75);
        mesh.weights()[0] = 0.3F;
        assertSame(layout, cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 76);
        mesh.positions()[0] = -7;
        compareWithRetained(mesh, other, poses, camera, cache, 6, 77);
        assertNull(cache.layout(mesh));
        mesh.positions()[0] = 1;
        assertSame(layout, cache.layout(mesh));
        compareWithRetained(mesh, armature, poses, camera, cache, 5, 78);
        cache.forget(mesh);
        assertFalse(cache.entry(5).matches(layout, armature, poses));
        assertNotSame(layout, cache.layout(mesh));
        compareWithRetained(mesh, other, poses, camera, cache, 6, 79);
    }

    @Test
    void resourceReloadDropsTheRenderThreadsEntireLayoutCache() throws ReflectiveOperationException {
        var field = CpuSkinning.class.getDeclaredField("SCRATCH");
        field.setAccessible(true);
        Object scratch = ((ThreadLocal<?>) field.get(null)).get();
        var layouts = CpuSkinning.class.getDeclaredMethod("layouts");
        layouts.setAccessible(true);
        try {
            Object before = layouts.invoke(scratch);
            assertSame(before, layouts.invoke(scratch));
            CpuSkinning.clearRetainedGeometry();
            assertNotSame(before, layouts.invoke(scratch));
        } finally {
            CpuSkinning.clearRetainedGeometry();
        }
    }

    @Test
    void layoutComparesEveryLiveIndexAndTopologyAfterArrayReplacement() {
        VertexBuilder a = new VertexBuilder(0, 0, 0), b = new VertexBuilder(1, 0, 0);
        List<VertexBuilder> corners = new ArrayList<>(List.of(a, b, a));
        Map<String, Number[]> data = Map.of(
                "positions", new Number[]{0F, 0F, 0F, 1F, 0F, 0F}, "normals", new Number[]{1F, 0F, 0F},
                "uvs", new Number[]{0F, 1F}, "weights", new Number[]{1F, 0F}, "vcounts", new Number[]{1, 3},
                "vindices", new Number[]{0, 0, 0, 0, 1, 1, 2, 1});
        var mesh = new SkinnedMesh(data, Map.of(new Part("body", null), corners), null, null) {
            int[][] ids = super.affectingJointIndices(), indices = super.affectingWeightIndices();
            @Override public int[][] affectingJointIndices() { return ids; }
            @Override public int[][] affectingWeightIndices() { return indices; }
        };
        var cache = new RetainedGeometry(part -> true);
        var layout = cache.layout(mesh);
        assertNotNull(layout);
        mesh.ids = new int[][]{{0}, {0, 1, 2}};
        mesh.indices = new int[][]{{0}, {0, 1, 1}};
        assertSame(layout, cache.layout(mesh));
        for (var rows : List.of(mesh.ids, mesh.indices)) {
            for (int i = 0; i < rows.length; i++) {
                int[] saved = rows[i];
                for (int k = 0; k < saved.length; k++) {
                    saved[k] ^= Integer.MIN_VALUE;
                    assertNull(cache.layout(mesh));
                    saved[k] ^= Integer.MIN_VALUE;
                }
                rows[i] = new int[saved.length + 1];
                assertNull(cache.layout(mesh));
                rows[i] = null;
                assertNull(cache.layout(mesh));
                rows[i] = saved.clone();
                assertSame(layout, cache.layout(mesh));
            }
        }
        corners.add(b);
        assertNull(cache.layout(mesh));
        corners.remove(3);
        java.util.Collections.swap(corners, 0, 1);
        assertNull(cache.layout(mesh));
        java.util.Collections.swap(corners, 0, 1);
        corners.set(2, new VertexBuilder(0, 0, 0));
        assertNull(cache.layout(mesh));
        corners.set(2, a);
        assertSame(layout, cache.layout(mesh));
        mesh.getPartEntry().clear();
        assertNull(cache.layout(mesh));
    }

    @Test
    void retainedLayoutRejectsChangingPartsAndBoundsTheEntitySlots() {
        assertTrue(RetainedGeometry.isStaticTrace(VanillaMeshPartDefinition.of("torso").getModelPartAnimationProvider()));
        assertFalse(RetainedGeometry.isStaticTrace(OpenMatrix4f::new));
        Map<String, Number[]> data = Map.of(
                "positions", new Number[]{0F, 0F, 0F}, "normals", new Number[]{0F, 0F, 1F},
                "uvs", new Number[]{0F, 0F}, "weights", new Number[]{1F}, "vcounts", new Number[]{1},
                "vindices", new Number[]{0, 0});
        VertexBuilder a = new VertexBuilder(0, 0, 0);
        List<VertexBuilder> vertices = new ArrayList<>(List.of(a, a, a));
        SkinnedMesh mesh = new SkinnedMesh(data, Map.of(new Part("body", null), vertices), null, null);
        RetainedGeometry cache = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        assertNotNull(cache.layout(mesh));
        vertices.set(1, new VertexBuilder(0, 0, 0));
        assertNull(cache.layout(mesh));

        SkinnedMesh transformed = new SkinnedMesh(data, Map.of(new Part("body", OpenMatrix4f::new), vertices), null, null);
        for (int i = 0; i < RetainedGeometry.MAX_MESHES + 2; i++) {
            assertNull(cache.layout(new SkinnedMesh(null, null, transformed, null)));
        }
        vertices.set(1, a);
        var hot = cache.layout(mesh);
        var coldMesh = new SkinnedMesh(null, null, mesh, null);
        var cold = cache.layout(coldMesh);
        assertNotNull(cold);
        for (int i = 2; i <= RetainedGeometry.MAX_MESHES; i++) {
            assertSame(hot, cache.layout(mesh));
            assertNotNull(cache.layout(new SkinnedMesh(null, null, mesh, null)));
        }
        assertSame(hot, cache.layout(mesh));
        assertNotSame(cold, cache.layout(coldMesh));
        cache.forget(mesh);
        assertNotSame(hot, cache.layout(mesh));
        assertSame(cache.entry(5), cache.entry(5 + RetainedGeometry.SLOT_COUNT));
        assertNotSame(cache.entry(5), cache.entry(6));
    }

    @Test
    void armorPassesPreserveDrawAttributesAndObserveViewPoseAndMeshChanges() {
        VertexBuilder a = new VertexBuilder(0, 0, 0);
        VertexBuilder b = new VertexBuilder(1, 1, 1);
        SkinnedMesh mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{0F, 2F, 3F, -1F, -2F, 2F},
                "normals", new Number[]{1F, 0F, 0F, 0F, 0F, -1F},
                "uvs", new Number[]{0.2F, 0.3F, 0.5F, 0.7F},
                "weights", new Number[]{1F}, "vcounts", new Number[]{1, 1}, "vindices", new Number[]{0, 0, 0, 0}),
                Map.of(new Part("base", null), List.of(a, b, a), new Part("layer", null), List.of(b, a, b)), null, null);
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Armature armature = new Armature("armor", 1, root, Map.of("root", root));
        armature.bakeOriginMatrices();
        OpenMatrix4f[] poses = {OpenMatrix4f.createTranslation(1, 0, -1)};
        PoseStack camera = new PoseStack();
        camera.translate(0.25, -3, 1);
        RetainedGeometry layouts = new RetainedGeometry(part -> part.getVanillaPartTransform() == null);
        assertNotNull(layouts.layout(mesh));
        CpuSkinning.ArmorPass pass = new CpuSkinning.ArmorPass(layouts);

        // Baseline draws also share the skinning scratch space.
        for (int change = 0; change < 4; change++) {
            if (change == 1) {
                mesh.getPart("layer").setHidden(true);
                mesh.uvs()[1] = 0.9F;
            }
            if (change == 2) {
                camera.translate(2, 1, 4);
                poses[0].m31 = -2;
                root.getToOrigin().m32 = 4;
            }
            if (change == 3) {
                mesh.positions()[0] += 1;
            }
            List<List<Number>> expected = new ArrayList<>();
            List<List<Number>> actual = new ArrayList<>();
            for (int light : new int[]{3, 0xF000F0}) {
                assertTrue(CpuSkinning.draw(mesh, camera, null, capture(expected), light, 0.2F, 0.8F, 0.7F,
                        1, light & 15, armature, poses, null, 0));
            }
            pass.begin(mesh);
            for (int light : new int[]{3, 0xF000F0}) {
                assertTrue(CpuSkinning.drawArmor(mesh, camera, null, capture(actual), light, 0.2F, 0.8F, 0.7F,
                        1, light & 15, armature, poses, pass));
            }
            assertEquals(expected, actual);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void rebakedMeshStaticPartDefinitionIsAcceptedAndDynamicOrTintedIsHandled() throws Exception {
        var staticDef = new yesman.epicfight.api.client.model.rebake.RebakedPartDefinition("body", null, null);
        var dynamicDef = new yesman.epicfight.api.client.model.rebake.RebakedPartDefinition("flap", null, OpenMatrix4f::new);
        assertTrue(RetainedGeometry.isStaticTrace(staticDef.getModelPartAnimationProvider()));
        assertFalse(RetainedGeometry.isStaticTrace(dynamicDef.getModelPartAnimationProvider()));

        VertexBuilder a = new VertexBuilder(0, 0, 0);
        VertexBuilder b = new VertexBuilder(1, 1, 1);
        Map<String, Number[]> arrays = Map.of(
                "positions", new Number[]{0F, 1F, 0F, 1F, 0F, 0F},
                "normals", new Number[]{0F, 1F, 0F, 0F, 0F, 1F},
                "uvs", new Number[]{0F, 0F, 1F, 1F},
                "weights", new Number[]{1F},
                "vcounts", new Number[]{1, 1},
                "vindices", new Number[]{0, 0, 0, 0}
        );
        yesman.epicfight.api.client.model.rebake.RebakedMesh staticRebaked =
                new yesman.epicfight.api.client.model.rebake.RebakedMesh(arrays, Map.of(staticDef, List.of(a, b, a)), null, null);
        yesman.epicfight.api.client.model.rebake.RebakedMesh dynamicRebaked =
                new yesman.epicfight.api.client.model.rebake.RebakedMesh(arrays, Map.of(dynamicDef, List.of(a, b, a)), null, null);
        var tracer = yesman.epicfight.api.client.model.MeshPart.class.getDeclaredField("vanillaPartTracer");
        tracer.setAccessible(true);
        RetainedGeometry layouts = new RetainedGeometry(part -> {
            try {
                return RetainedGeometry.isStaticTrace((java.util.function.Supplier<OpenMatrix4f>) tracer.get(part));
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
        assertNotNull(layouts.layout(staticRebaked));
        assertNull(layouts.layout(dynamicRebaked));
    }

    private static void compareWithRetained(SkinnedMesh mesh, Armature armature, OpenMatrix4f[] poses,
                                             PoseStack camera, RetainedGeometry cache, int entity, int light) {
        List<List<Number>> original = new ArrayList<>();
        List<List<Number>> retained = new ArrayList<>();
        assertTrue(CpuSkinning.draw(mesh, camera, null, capture(original), light, 0.125F, 0.75F, 0.4F, 0.375F,
                light + 9, armature, poses, null, 0));
        assertTrue(CpuSkinning.draw(mesh, camera, null, capture(retained), light, 0.125F, 0.75F, 0.4F, 0.375F,
                light + 9, armature, poses, cache, entity));
        assertEquals(original, retained);
        List<List<Number>> compiled = new ArrayList<>();
        assertTrue(CpuSkinning.drawCompiled(mesh, camera, null, capture(compiled), light, 0.125F, 0.75F, 0.4F, 0.375F,
                light + 9, armature, poses, cache));
        assertEquals(original, compiled);
    }

    // Reference loop from Epic Fight 20.15.5, with headless scratch arrays in place of its GL buffer owner's fields.
    static void drawReference(SkinnedMesh mesh, PoseStack stack, Mesh.DrawingFunction draw,
                              Armature armature, OpenMatrix4f[] poses) {
        OpenMatrix4f[] bound = OpenMatrix4f.allocateMatrixArray(poses.length);
        OpenMatrix4f[] normals = new OpenMatrix4f[poses.length];
        Vector4f position = new Vector4f();
        Vector3f normal = new Vector3f();
        for (var part : mesh.getAllParts()) {
            if (part.isHidden()) continue;
            OpenMatrix4f transform = part.getVanillaPartTransform();
            for (int i = 0; i < poses.length; i++) {
                bound[i].load(poses[i]).mulBack(armature.searchJointById(i).getToOrigin());
                if (transform != null) bound[i].mulBack(transform);
                normals[i] = bound[i].removeTranslation();
            }
            for (VertexBuilder vertex : part.getVertices()) {
                mesh.getVertexPosition(vertex.position, position, bound);
                mesh.getVertexNormal(vertex.position, vertex.normal, normal, normals);
                position.mul(stack.last().pose());
                normal.mul(stack.last().normal());
                draw.draw(null, position.x, position.y, position.z, normal.x, normal.y, normal.z,
                        42, 0.25F, 0.75F, 0.1F, 0.5F, mesh.uvs()[vertex.uv * 2], mesh.uvs()[vertex.uv * 2 + 1], 7);
            }
        }
    }

    private static Mesh.DrawingFunction capture(List<List<Number>> output) {
        return (buf, x, y, z, nx, ny, nz, light, r, g, b, a, u, v, overlay) ->
                output.add(List.of(x, y, z, nx, ny, nz, light, r, g, b, a, u, v, overlay));
    }

    private record Part(String partName, Supplier<OpenMatrix4f> getModelPartAnimationProvider)
            implements MeshPartDefinition {
        @Override public Mesh.RenderProperties renderProperties() { return null; }
    }
}
