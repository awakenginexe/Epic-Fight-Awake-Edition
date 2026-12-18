// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.MCreatorTickFastPath;
import net.minecraftforge.event.TickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Early-returns on the client render thread in {@code AsteroidElytraeffectProcedure.onPlayerTick} (server-only effect). */
@Pseudo
@Mixin(targets = "net.mcreator.mofusbetterend.procedures.AsteroidElytraeffectProcedure", remap = false)
abstract class MofuAsteroidTickMixin {
    @Inject(method = "onPlayerTick(Lnet/minecraftforge/event/TickEvent$PlayerTickEvent;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipClientAsteroidTick(TickEvent.PlayerTickEvent event, CallbackInfo ci) {
        if (MCreatorTickFastPath.shouldSkipMofuAsteroidTick(event)) {
            ci.cancel();
        }
    }
}
