// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.AccessoriesFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.world.Container;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates unconditional dead error-string concatenation on every valid slot access in
 * {@code ExpandedSimpleContainer.validIndex(int)}. Out-of-bounds indices fall through to original logging.
 */
@Pseudo
@Mixin(targets = "io.wispforest.accessories.impl.ExpandedSimpleContainer", remap = false)
abstract class AccessoriesContainerMixin {
    @Inject(method = "validIndex(I)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastValidIndex(int slot, CallbackInfoReturnable<Boolean> ci) {
        if (!TickGuards.isOnRenderThread() || !AccessoriesFastPath.containerFastPathReady()) return;
        if (slot >= 0 && slot < ((Container) (Object) this).getContainerSize()) {
            ci.setReturnValue(Boolean.TRUE);
        }
    }
}
