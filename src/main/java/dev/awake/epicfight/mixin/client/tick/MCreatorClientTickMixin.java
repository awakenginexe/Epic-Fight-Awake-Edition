// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.MCreatorTickFastPath;
import net.minecraftforge.event.TickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips redundant hand-stack copies in {@code theinkarena.init.ItemAnimationFactory.animatedItems} on client ticks
 * when phase != START or neither hand holds a {@code GeoItem} with a non-empty {@code geckoAnim} tag.
 */
@Pseudo
@Mixin(targets = "net.mcreator.theinkarena.init.ItemAnimationFactory", remap = false)
abstract class MCreatorClientTickMixin {
    @Inject(method = "animatedItems(Lnet/minecraftforge/event/TickEvent$PlayerTickEvent;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipInkArenaAnimatedItems(TickEvent.PlayerTickEvent event, CallbackInfo ci) {
        if (MCreatorTickFastPath.shouldSkipInkArenaAnimatedItems(event)) {
            ci.cancel();
        }
    }
}
