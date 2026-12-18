// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeConfig.TransformFeedbackSkinning;
import dev.awake.epicfight.client.BackendSelector.Backend;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.CpuSkinning;
import dev.awake.epicfight.client.FeedbackSkinning;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.shader.compute.ComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;
import yesman.epicfight.config.ClientConfig;
import yesman.epicfight.main.EpicFightSharedConstants;

@Mixin(value = SkinnedMesh.class, remap = false)
abstract class ComputeMeshMixin {
    @Unique private static final String AWAKE_DRAW = "draw(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Lyesman/epicfight/api/client/model/Mesh$DrawingFunction;IFFFFILyesman/epicfight/api/model/Armature;[Lyesman/epicfight/api/utils/math/OpenMatrix4f;)V";
    @Shadow private ComputeShaderSetup computerShaderSetup;
    @Unique private volatile boolean awake$computeDisabled;

    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/shader/compute/loader/ComputeShaderProvider;supportComputeShader()Z"))
    private boolean awake$deferComputeBuffers() {
        return false;
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void awake$stopCreatingBuffers(CallbackInfo callback) {
        awake$computeDisabled = true;
        if (AwakeConfig.INSTANCE.transformFeedbackSkinning != TransformFeedbackSkinning.OFF) {
            FeedbackSkinning.forget((SkinnedMesh) (Object) this);
        }
    }

    @Inject(method = AWAKE_DRAW, at = @At("HEAD"), cancellable = true)
    private void awake$drawFeedback(PoseStack stack, MultiBufferSource buffers, RenderType type, Mesh.DrawingFunction drawing,
                                   int light, float r, float g, float b, float a, int overlay,
                                   Armature armature, OpenMatrix4f[] poses, CallbackInfo callback) {
        if (AwakeConfig.INSTANCE.transformFeedbackSkinning == TransformFeedbackSkinning.OFF || awake$computeDisabled
                || !RenderSystem.isOnRenderThread() || ComputePolicy.backend(ClientConfig.activateComputeShader) != Backend.TRANSFORM_FEEDBACK) return;
        boolean drawn = drawing == Mesh.DrawingFunction.NEW_ENTITY
                && FeedbackSkinning.draw((SkinnedMesh) (Object) this, stack, buffers, type, light, r, g, b, a, overlay, armature, poses);
        if (RenderStats.ENABLED) RenderStats.feedback(drawn);
        if (drawn) {
            ComputePolicy.recordDraw();
            callback.cancel();
        }
    }

    @Redirect(method = AWAKE_DRAW,
            at = @At(value = "FIELD", target = "Lyesman/epicfight/config/ClientConfig;activateComputeShader:Z"))
    private boolean awake$computeReady(PoseStack stack, MultiBufferSource buffers, RenderType type,
                                       Mesh.DrawingFunction drawing, int light, float r, float g, float b, float a,
                                       int overlay, Armature armature, OpenMatrix4f[] poses) {
        if (!RenderSystem.isOnRenderThread()) return false;
        boolean epicFightFlag = ClientConfig.activateComputeShader;
        Backend backend = ComputePolicy.backend(epicFightFlag);
        if (backend != Backend.COMPUTE && !ComputePolicy.comparesBackends()) return false;
        // Neither GPU path emits sorted indices. Count only candidate passes in both calibration arms.
        if (drawing != Mesh.DrawingFunction.NEW_ENTITY || type.format() != DefaultVertexFormat.NEW_ENTITY
                || !StockRenderTypes.cutout(type)) {
            if (RenderStats.ENABLED && backend == Backend.COMPUTE) RenderStats.gpu(false);
            return false;
        }
        if (!epicFightFlag) ComputePolicy.recordDraw();
        if (backend != Backend.COMPUTE) return false;
        if (awake$computeDisabled
                || !ComputeShaderProvider.supportComputeShader() || ComputeShaderProvider.meshComputeVanilla == null
                || (ComputeShaderProvider.irisLoaded() && ComputeShaderProvider.meshComputeIris == null)) {
            if (RenderStats.ENABLED) RenderStats.gpu(false);
            return false;
        }
        SkinnedMesh mesh = (SkinnedMesh) (Object) this;
        if (!CpuSkinning.supportsAccessors(mesh)
                || poses.length + mesh.getAllParts().size() > EpicFightSharedConstants.MAX_JOINTS
                || mesh.getMaxJointCount() >= poses.length) {
            if (RenderStats.ENABLED) RenderStats.gpu(false);
            return false;
        }
        if (computerShaderSetup == null) {
            try {
                computerShaderSetup = ComputeShaderProvider.getComputeShaderSetup(mesh);
            } catch (RuntimeException error) {
                awake$computeDisabled = true;
                dev.awake.epicfight.client.ClientDiagnostics.computeFailure();
                AwakeConfig.LOGGER.warn("Compute skinning setup failed for {}. Using CPU skinning.",
                        mesh.getClass().getSimpleName(), error);
            }
        }
        boolean ready = computerShaderSetup != null;
        if (RenderStats.ENABLED) RenderStats.gpu(ready);
        return ready;
    }
}
