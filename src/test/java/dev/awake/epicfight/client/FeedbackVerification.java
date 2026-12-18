// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.system.MemoryStack;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.VertexBuilder;
import yesman.epicfight.api.client.model.transformer.VanillaModelTransformer.VanillaMeshPartDefinition;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

import static org.lwjgl.opengl.GL33C.*;

final class FeedbackVerification {
    private FeedbackVerification() {}

    static void run() {
        RenderSystem.initRenderThread();
        var a = new VertexBuilder(0, 0, 0);
        var b = new VertexBuilder(1, 1, 1);
        var c = new VertexBuilder(2, 2, 0);
        var d = new VertexBuilder(0, 1, 1);
        var mesh = new SkinnedMesh(Map.of(
                "positions", new Number[]{-0.5F, -0.5F, 0F, 0.5F, -0.5F, 0F, 0F, 0.5F, 0F},
                "normals", new Number[]{0F, 0F, 1.2F, -0.4F, 0.1F, -0.8F},
                "uvs", new Number[]{0F, 0F, 1F, 0.25F, 0.25F, 1F},
                "weights", new Number[]{0.3F, 0.7F, 0.5F, 0.25F},
                "vcounts", new Number[]{2, 3, 0},
                "vindices", new Number[]{0, 0, 1, 1, 0, 2, 1, 3, 2, 3}),
                Map.of(VanillaMeshPartDefinition.of("body"), List.of(a, b, c),
                        VanillaMeshPartDefinition.of("overlay"), List.of(d, b, c)), null, null);
        Joint root = new Joint("root", 0, new OpenMatrix4f());
        Joint child = new Joint("child", 1, OpenMatrix4f.createTranslation(-0.2F, 0, 0));
        Joint third = new Joint("third", 2, OpenMatrix4f.createTranslation(0, 0.1F, 0));
        root.addSubJoints(child, third);
        Armature armature = new Armature("verify", 3, root, Map.of("root", root, "child", child, "third", third));
        armature.bakeOriginMatrices();
        OpenMatrix4f[] poses = {new OpenMatrix4f(), OpenMatrix4f.createTranslation(0.1F, 0.1F, 0), new OpenMatrix4f()};
        poses[1].m01 = 0.625F;
        poses[2].m10 = 0.125F;
        var camera = new PoseStack();
        camera.translate(0.15, 0.25, -0.1);
        camera.scale(0.75F, 0.5F, 1.25F);
        var layout = new RetainedGeometry(part -> true).layout(mesh);
        require(layout != null, "verification mesh was rejected");

        try (var program = new FeedbackProgram(); var geometry = FeedbackMesh.create(mesh, layout, program.output)) {
            require(geometry != null && geometry.vertexCount == 4, "indexed geometry was not shared");
            verifyDraw(program, geometry, mesh, camera, armature, poses, false);
            mesh.getPart("overlay").setHidden(true);
            poses[1].m30 = -0.22F;
            poses[2].m21 = 0.3F;
            verifyDraw(program, geometry, mesh, camera, armature, poses, true);
            mesh.uvs()[0] = 0.5F;
            require(!geometry.matches(mesh.uvs()), "mutated UV reached the cached GPU mesh");
        }
        require(glGetError() == GL_NO_ERROR, "OpenGL error in the production transform-feedback pipeline");
        System.out.println("Verified GPU geometry, indexed visibility and binding isolation on " + glGetString(GL_RENDERER)
                + " (" + glGetString(GL_VERSION) + ") using the OpenGL 3.3 path");
    }

    private static void verifyDraw(FeedbackProgram program, FeedbackMesh geometry, SkinnedMesh mesh, PoseStack camera,
                                   Armature armature, OpenMatrix4f[] poses, boolean hidden) {
        int overlay = 0x000A0003, light = 0x00F000D0;
        float red = 0.23F, green = 0.51F, blue = 0.77F, alpha = 0.65F;

        glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, program.output);
        require(!program.capture(geometry, camera.last(), armature, poses, 0, overlay, light), "foreign capture binding overwritten");
        require(glGetIntegeri(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, 0) == program.output, "foreign capture binding changed");
        glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
        glBindBuffer(GL_TRANSFORM_FEEDBACK_BUFFER, program.output);
        require(program.capture(geometry, camera.last(), armature, poses, BulkVertices.color(red, green, blue, alpha), overlay, light),
                "GPU capture failed");
        require(glGetInteger(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING) == program.output
                        && glGetIntegeri(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, 0) == 0
                        && !glIsEnabled(GL_RASTERIZER_DISCARD), "capture leaked OpenGL state");

        BufferBuilder stock = new BufferBuilder(256);
        stock.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
        CpuSkinningTest.drawReference(mesh, camera, (buffer, x, y, z, nx, ny, nz, l, r, g, b, a, u, v, o) ->
                stock.vertex(x, y, z, red, green, blue, alpha, u, v, overlay, light, nx, ny, nz), armature, poses);
        var expected = stock.end();
        try (var stack = MemoryStack.stackPush()) {
            var gpu = stack.malloc(geometry.vertexCount * BulkVertices.STRIDE).order(ByteOrder.nativeOrder());
            glGetBufferSubData(GL_TRANSFORM_FEEDBACK_BUFFER, 0, gpu);
            glBindVertexArray(geometry.outputVao);
            var indices = stack.mallocShort(6);
            glGetBufferSubData(GL_ELEMENT_ARRAY_BUFFER, 0, indices);
            var cpu = expected.vertexBuffer();
            int corner = 0;
            for (var part : geometry.layout.parts) {
                for (int i = 0; i < part.vertices().length; i++) {
                    if (!part.part().isHidden()) {
                        int from = indices.get(corner) * BulkVertices.STRIDE;
                        int to = cpu.position();
                        for (int j = 0; j < 3; j++) {
                            require(Math.abs(cpu.getFloat(to + j * 4) - gpu.getFloat(from + j * 4)) < 1e-6F, "position differs");
                            require(Math.abs(cpu.get(to + 32 + j) - gpu.get(from + 32 + j)) <= 1, "normal differs");
                        }
                        for (int j = 12; j < 32; j++) require(cpu.get(to + j) == gpu.get(from + j), "draw attribute differs");
                        cpu.position(to + BulkVertices.STRIDE);
                    }
                    corner++;
                }
            }
            require(!cpu.hasRemaining(), "missing visible vertices");
        } finally {
            expected.release();
        }

        int raster = GpuSkinningBenchmark.graphics(false, "void main() { gl_Position = corner; }");
        glUseProgram(raster);
        glEnable(GL_RASTERIZER_DISCARD);
        int query = glGenQueries();
        try {
            glBeginQuery(GL_PRIMITIVES_GENERATED, query);
            geometry.drawVisible();
            glEndQuery(GL_PRIMITIVES_GENERATED);
            require(glGetQueryObjecti(query, GL_QUERY_RESULT) == (hidden ? 1 : 2), "incorrect number of visible triangles");
        } finally {
            glDeleteQueries(query);
            glDisable(GL_RASTERIZER_DISCARD);
            glUseProgram(0);
            glDeleteProgram(raster);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
