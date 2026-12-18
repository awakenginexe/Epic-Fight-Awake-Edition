// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.PehkuiClientCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Avoids empty pre/post tick {@code Collection.forEach} lambda allocations in {@code ScaleUtils.tickScale}
 * on the client render thread when the {@code ScaleData} is already in verified steady state with no tick callbacks.
 */
@Pseudo
@Mixin(targets = "virtuoel.pehkui.util.ScaleUtils", remap = false)
abstract class PehkuiScaleUtilsMixin {
    @Inject(method = "tickScale(Lvirtuoel/pehkui/api/ScaleData;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipSteadyTickScale(@Coerce Object scaleData, CallbackInfo ci) {
        if (PehkuiClientCache.canSkipClientTickScale(scaleData)) {
            ci.cancel();
        }
    }
}
