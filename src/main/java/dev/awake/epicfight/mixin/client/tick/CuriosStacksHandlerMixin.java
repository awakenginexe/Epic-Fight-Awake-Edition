// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Invalidates client wing-cache generation whenever a Curios slot handler syncs, deserializes, or resizes. */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.inventory.CurioStacksHandler", remap = false)
abstract class CuriosStacksHandlerMixin {
    @Inject(method = {
            "applySyncTag(Lnet/minecraft/nbt/CompoundTag;)V",
            "deserializeNBT(Lnet/minecraft/nbt/CompoundTag;)V"
    }, at = @At("TAIL"), require = 0)
    private void awake$invalidateOnSyncOrLoad(CompoundTag tag, CallbackInfo ci) {
        if (TickGuards.isOnRenderThread()) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }

    @Inject(method = {"grow(I)V", "shrink(I)V"}, at = @At("TAIL"), require = 0)
    private void awake$invalidateOnResize(int amount, CallbackInfo ci) {
        if (TickGuards.isOnRenderThread()) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }
}
