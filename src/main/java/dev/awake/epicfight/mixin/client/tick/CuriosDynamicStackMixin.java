// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Invalidates client wing-cache generation when {@code DynamicStackHandler.grow/shrink} is called directly. */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.inventory.DynamicStackHandler", remap = false)
abstract class CuriosDynamicStackMixin {
    @Inject(method = {"grow(I)V", "shrink(I)V"}, at = @At("TAIL"), require = 0)
    private void awake$invalidateOnDynamicResize(int amount, CallbackInfo ci) {
        if (TickGuards.isOnRenderThread()) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }
}
