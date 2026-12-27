// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.CpuSkinning;
import dev.awake.epicfight.client.IdleRendering;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = PatchedLivingEntityRenderer.class, remap = false)
abstract class RetainedBodyMixin {
    @Redirect(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V", require = 0,
            at = @At(value = "INVOKE", ordinal = 0, target = "Lyesman/epicfight/api/client/model/SkinnedMesh;draw(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;IFFFFILyesman/epicfight/api/model/Armature;[Lyesman/epicfight/api/utils/math/OpenMatrix4f;)V"))
    private void awake$retainBody(SkinnedMesh mesh, PoseStack stack, MultiBufferSource buffers, RenderType type,
                                  int light, float r, float g, float b, float a, int overlay, Armature armature,
                                  OpenMatrix4f[] poses, LivingEntity entity, LivingEntityPatch<?> patch) {
        var renderer = (PatchedLivingEntityRenderer<?, ?, ?, ?, ?>) (Object) this;
        if (IdleRendering.retainsBody(renderer, patch, mesh, armature, poses)) {
            CpuSkinning.drawRetainedBody(mesh, stack, buffers, type, light, r, g, b, a, overlay, armature, poses, entity.getId());
        } else {
            mesh.draw(stack, buffers, type, light, r, g, b, a, overlay, armature, poses);
        }
    }
}
