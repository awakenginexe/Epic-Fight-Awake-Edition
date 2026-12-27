// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = PatchedItemInHandLayer.class, remap = false)
abstract class PatchedItemInHandLayerMixin {
    @Redirect(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/RenderLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = @At(value = "INVOKE",
                    target = "Lyesman/epicfight/client/renderer/patched/layer/PatchedItemInHandLayer;isCarriedInOffhand(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;)Z"))
    private boolean awake$skipEmptyOffhandCarry(LivingEntityPatch<?> entitypatch) {
        if (entitypatch.getHoldingItemStack(InteractionHand.OFF_HAND).isEmpty()) {
            return false;
        }
        return entitypatch.getHoldingItemCapability(InteractionHand.OFF_HAND).canLeadFromOffhand()
                && !entitypatch.getHoldingItemCapability(InteractionHand.OFF_HAND).canBePlacedOffhand()
                && entitypatch.getHoldingItemCapability(InteractionHand.MAIN_HAND).canUseOffhand(entitypatch);
    }
}
