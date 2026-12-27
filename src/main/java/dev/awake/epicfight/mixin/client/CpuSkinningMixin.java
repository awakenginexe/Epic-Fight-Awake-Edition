// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.awake.epicfight.client.CpuSkinning;
import dev.awake.epicfight.client.RenderStats;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.Mesh;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.rebake.RebakedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

@Mixin(value = SkinnedMesh.class, remap = false)
abstract class CpuSkinningMixin {
    @Inject(method = "drawPosed", at = @At("HEAD"), cancellable = true)
    private void awake$drawIndexed(PoseStack stack, VertexConsumer consumer, Mesh.DrawingFunction drawing,
                                   int light, float r, float g, float b, float a, int overlay,
                                   Armature armature, OpenMatrix4f[] poses, CallbackInfo callback) {
        Class<?> meshType = getClass();
        if (drawing == Mesh.DrawingFunction.NEW_ENTITY && RenderSystem.isOnRenderThread()
                && (meshType == SkinnedMesh.class || meshType == RebakedMesh.class
                        || meshType.getPackageName().equals("yesman.epicfight.client.mesh"))
                && CpuSkinning.draw((SkinnedMesh) (Object) this, stack, consumer, drawing, light, r, g, b, a,
                        overlay, armature, poses)) {
            callback.cancel();
        } else if (RenderStats.ENABLED && RenderSystem.isOnRenderThread()) {
            RenderStats.cpuBypass();
        }
    }
}
