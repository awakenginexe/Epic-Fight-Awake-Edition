// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.StuckInBodyLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.layer.PatchedStuckInBodyLayer;
import yesman.epicfight.config.ClientConfig;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = PatchedStuckInBodyLayer.class, remap = false)
abstract class StuckInBodyLayerMixin {
    @Shadow protected abstract int numStuck(LivingEntity entity);

    @Inject(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/StuckInBodyLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyStuckProjectiles(LivingEntityPatch<?> patch, LivingEntity entity,
                                                 StuckInBodyLayer<?, ?> layer, PoseStack stack, MultiBufferSource buf,
                                                 int light, OpenMatrix4f[] poses, float bob, float yRot, float xRot,
                                                 float partialTicks, CallbackInfo callback) {
        if (ClientConfig.maxStuckProjectiles <= 0 || numStuck(entity) <= 0) {
            callback.cancel();
        }
    }
}
