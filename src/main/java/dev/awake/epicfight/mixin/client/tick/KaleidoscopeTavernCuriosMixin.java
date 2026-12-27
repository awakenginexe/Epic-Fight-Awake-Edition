// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Skips {@code IntStream} pipeline allocations in Kaleidoscope Tavern's {@code CuriosCompatInner.findStringLights}
 * when an entity's client Curios inventory (both equipped and cosmetic stacks) is verified empty.
 */
@Pseudo
@Mixin(targets = "com.github.ysbbbbbb.kaleidoscopetavern.compat.curios.CuriosCompatInner", remap = false)
abstract class KaleidoscopeTavernCuriosMixin {
    @Inject(method = "findStringLights(Lnet/minecraft/world/entity/LivingEntity;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipEmptyCuriosStringLights(LivingEntity entity,
                                                          CallbackInfoReturnable<Optional<ItemStack>> cir) {
        if (CuriosIcarusFastPath.isClientCuriosAllEmptyForStringLights(entity)) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
