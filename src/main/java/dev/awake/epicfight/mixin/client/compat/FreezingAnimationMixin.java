// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.compat.FreezingAnimationOrder;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "dev.tr7zw.notenoughanimations.animations.fullbody.FreezingAnimation", remap = false)
abstract class FreezingAnimationMixin {
    @Inject(method = "isValid(Lnet/minecraft/client/player/AbstractClientPlayer;Ldev/tr7zw/notenoughanimations/access/PlayerData;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$isValid(AbstractClientPlayer entity, @Coerce Object data, CallbackInfoReturnable<Boolean> ci) {
        if (!RenderSystem.isOnRenderThread()) return;
        Boolean result = FreezingAnimationOrder.isValid(entity);
        if (result != null) ci.setReturnValue(result);
    }
}
