// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.BossesUnleashedFastPath;
import net.minecraft.core.Direction;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.LazyOptional;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Avoids per-query LazyOptional allocation on non-DASH capability lookups on the client render thread. */
@Pseudo
@Mixin(targets = "com.min01.unleashed.capabilities.DashCapabilityImpl", remap = false)
abstract class BossesUnleashedDashCapMixin {
    @Inject(method = "getCapability(Lnet/minecraftforge/common/capabilities/Capability;Lnet/minecraft/core/Direction;)Lnet/minecraftforge/common/util/LazyOptional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private <T> void awake$rejectNonDashCapability(Capability<T> cap, Direction side,
                                                   CallbackInfoReturnable<LazyOptional<T>> ci) {
        if (BossesUnleashedFastPath.shouldReturnEmpty(cap)) {
            ci.setReturnValue(LazyOptional.empty());
        }
    }
}
