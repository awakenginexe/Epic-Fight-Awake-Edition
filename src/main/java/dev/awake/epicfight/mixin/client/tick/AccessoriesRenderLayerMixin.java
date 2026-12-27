// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.tick.AccessoriesFastPath;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips {@code AccessoriesRenderLayer.render} on entities with zero equipped accessories or cosmetics,
 * avoiding unconditional {@code Calendar.getInstance()} allocations and redundant {@code endBatch()} flushes.
 */
@Pseudo
@Mixin(targets = "io.wispforest.accessories.client.AccessoriesRenderLayer", remap = false)
abstract class AccessoriesRenderLayerMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyAccessoriesLayer(PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                                                 LivingEntity entity, float limbSwing, float limbSwingAmount,
                                                 float partialTicks, float ageInTicks, float netHeadYaw,
                                                 float headPitch, CallbackInfo ci) {
        if (AccessoriesFastPath.canSkipEmptyRenderLayer(entity)) {
            ci.cancel();
        }
    }
}
