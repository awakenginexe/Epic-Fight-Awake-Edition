// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import net.minecraftforge.event.entity.living.LivingEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Checks {@code horizontalCollision && !onGround && hasEffect(SPIDER_ASPECT)} before TravelOptics 6.3.0
 * scans Curios inventory on client entity ticks.
 */
@Pseudo
@Mixin(targets = "com.gametechbc.traveloptics.events.ForgeServerEvents", remap = false)
abstract class TravelOpticsClimbMixin {
    @Inject(method = "applyClimbOnCurio(Lnet/minecraftforge/event/entity/living/LivingEvent$LivingTickEvent;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$precheckWallClimb(LivingEvent.LivingTickEvent event, CallbackInfo ci) {
        if (event != null && CuriosIcarusFastPath.shouldSkipTravelOpticsClimb(event.getEntity())) {
            ci.cancel();
        }
    }
}
