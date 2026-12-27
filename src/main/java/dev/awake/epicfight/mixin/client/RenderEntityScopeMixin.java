// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.RenderEntityScope;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = RenderEngine.class, remap = false)
abstract class RenderEntityScopeMixin {
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "renderEntityArmatureModel", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/entity/PatchedEntityRenderer;render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/EntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V"))
    private void awake$scopeEntityRender(PatchedEntityRenderer patched, LivingEntity entity,
                                         LivingEntityPatch entitypatch, EntityRenderer renderer,
                                         MultiBufferSource buffer, PoseStack poseStack,
                                         int packedLight, float partialTicks) {
        if (!RenderSystem.isOnRenderThread()) {
            patched.render(entity, entitypatch, renderer, buffer, poseStack, packedLight, partialTicks);
            return;
        }
        RenderEntityScope.Frame prev = RenderEntityScope.enter(entity, entitypatch);
        try {
            patched.render(entity, entitypatch, renderer, buffer, poseStack, packedLight, partialTicks);
        } finally {
            RenderEntityScope.exit(prev);
        }
    }
}
