// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.RenderEntityScope;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.rebake.TemplateRig;

@Mixin(value = TemplateRig.class, remap = false)
abstract class TemplateRigSlimMixin {
    @Inject(method = "isSlim", at = @At("HEAD"), cancellable = true)
    private static void awake$reuseSlimInRenderScope(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && RenderSystem.isOnRenderThread()) {
            int cached = RenderEntityScope.cachedSlim(entity);
            if (cached >= 0) {
                cir.setReturnValue(cached == 1);
            }
        }
    }

    @Inject(method = "isSlim", at = @At("RETURN"))
    private static void awake$cacheSlimInRenderScope(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && RenderSystem.isOnRenderThread()) {
            RenderEntityScope.cacheSlim(entity, cir.getReturnValueZ());
        }
    }
}
