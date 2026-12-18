// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraftforge.items.ItemStackHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Invalidates client Curios wing cache on slot writes or loads performed on a Curios {@code DynamicStackHandler}
 * (which inherits {@code setStackInSlot}, {@code insertItem}, {@code extractItem}, and {@code deserializeNBT}
 * from {@link ItemStackHandler}).
 */
@Mixin(value = ItemStackHandler.class, remap = false)
abstract class CuriosItemHandlerHookMixin {
    @Inject(method = "onContentsChanged(I)V", at = @At("TAIL"))
    private void awake$invalidateOnCuriosSlotWrite(int slot, CallbackInfo ci) {
        if (TickGuards.isOnRenderThread() && CuriosIcarusFastPath.isDynamicStackHandler(this)) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }

    @Inject(method = "onLoad()V", at = @At("TAIL"))
    private void awake$invalidateOnCuriosLoad(CallbackInfo ci) {
        if (TickGuards.isOnRenderThread() && CuriosIcarusFastPath.isDynamicStackHandler(this)) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }
}
