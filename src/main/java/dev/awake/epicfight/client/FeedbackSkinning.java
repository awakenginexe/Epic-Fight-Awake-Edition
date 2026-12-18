// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.AwakeConfig;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraftforge.fml.ModList;
import org.lwjgl.opengl.GL;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.EpicFightRenderTypes;
import yesman.epicfight.client.renderer.shader.compute.ComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

import java.nio.ByteOrder;

import static org.lwjgl.opengl.GL33C.*;

/** Render-thread backend for stock, unsorted entity passes. */
public final class FeedbackSkinning {
    private static final Reference2ObjectLinkedOpenHashMap<SkinnedMesh, FeedbackMesh> MESHES = new Reference2ObjectLinkedOpenHashMap<>();
    private static FeedbackProgram program;
    private static boolean failed;

    private FeedbackSkinning() {}

    static boolean available() {
        if (failed || ComputeShaderProvider.irisLoaded() || ModList.get().isLoaded("iris") || ModList.get().isLoaded("oculus")
                || ModList.get().isLoaded("optifine") || ModList.get().isLoaded("vulkanmod")
                || FeedbackSkinning.class.getClassLoader().getResource("net/optifine/Config.class") != null) return false;
        return GL.getCapabilities().OpenGL33 && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN
                && DefaultVertexFormat.NEW_ENTITY.getVertexSize() == BulkVertices.STRIDE;
    }

    public static boolean draw(SkinnedMesh mesh, PoseStack stack, MultiBufferSource buffers, RenderType original,
                               int light, float r, float g, float b, float a, int overlay,
                               Armature armature, OpenMatrix4f[] poses) {
        if (failed || buffers.getClass() != MultiBufferSource.BufferSource.class
                || (mesh.getClass() != SkinnedMesh.class && !mesh.getClass().getPackageName().equals("yesman.epicfight.client.mesh"))
                || poses.length > RetainedGeometry.MAX_JOINTS || mesh.getMaxJointCount() >= poses.length) return false;
        Minecraft minecraft = Minecraft.getInstance();
        if (buffers != minecraft.renderBuffers().bufferSource()) return false;
        RenderType type = EpicFightRenderTypes.getTriangulated(original);
        if (type.mode() != VertexFormat.Mode.TRIANGLES || type.format() != DefaultVertexFormat.NEW_ENTITY
                || !StockRenderTypes.cutout(type)) return false;
        var source = (MultiBufferSource.BufferSource) buffers;
        source.endLastBatch();
        source.endBatch(type);
        RetainedGeometry.Layout layout = CpuSkinning.staticLayout(mesh);
        if (layout == null) return false;
        int previousVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int previousVbo = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        int previousProgram = glGetInteger(GL_CURRENT_PROGRAM);
        try {
            FeedbackMesh geometry;
            try {
                if (program == null) {
                    program = new FeedbackProgram();
                    AwakeConfig.LOGGER.info("Transform-feedback skinning initialized (GLSL 3.30)");
                }
                geometry = MESHES.getAndMoveToLast(mesh);
                if (geometry == null || geometry.layout != layout) {
                    if (geometry != null) MESHES.remove(mesh).close();
                    geometry = FeedbackMesh.create(mesh, layout, program.output);
                    if (geometry == null) return false;
                    if (MESHES.size() == RetainedGeometry.MAX_MESHES) MESHES.removeFirst().close();
                    MESHES.put(mesh, geometry);
                }
                if (!geometry.matches(mesh.uvs())) return false;
                if (!program.capture(geometry, stack.last(), armature, poses, BulkVertices.color(r, g, b, a), overlay, light)) return false;
            } catch (RuntimeException error) {
                failed = true;
                close();
                ComputePolicy.reset();
                ClientDiagnostics.feedbackFailure();
                AwakeConfig.LOGGER.warn("Transform-feedback skinning failed; returning to the ordinary backend selection", error);
                return false;
            }

            type.setupRenderState();
            try {
                var shader = RenderSystem.getShader();
                if (shader == null || shader.getVertexFormat() != DefaultVertexFormat.NEW_ENTITY) return false;
                ComputeShaderSetup.setShaderDefaultUniforms(RenderSystem.getModelViewMatrix(), shader, type.mode(), minecraft.getWindow());
                shader.apply();
                try {
                    glUseProgram(shader.getId());
                    geometry.drawVisible();
                } finally {
                    shader.clear();
                }
            } finally {
                type.clearRenderState();
            }
            return true;
        } finally {
            glUseProgram(previousProgram);
            glBindVertexArray(previousVao);
            glBindBuffer(GL_ARRAY_BUFFER, previousVbo);
        }
    }

    public static void forget(SkinnedMesh mesh) {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(() -> forget(mesh));
            return;
        }
        FeedbackMesh geometry = MESHES.remove(mesh);
        if (geometry != null) geometry.close();
        CpuSkinning.forgetLayout(mesh);
    }

    public static void close() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(FeedbackSkinning::close);
            return;
        }
        for (FeedbackMesh mesh : MESHES.values()) if (mesh != null) mesh.close();
        MESHES.clear();
        if (program != null) program.close();
        program = null;
    }
}
