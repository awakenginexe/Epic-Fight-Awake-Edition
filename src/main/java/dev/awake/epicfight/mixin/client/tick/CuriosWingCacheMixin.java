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

/**
 * Caches client Curios wing lookups inside Icarus 2.14.1's {@code getEquippedWings} and {@code hasWings}
 * lambdas, preserving Icarae's {@code IcarusHelperMixin} {@code @WrapOperation} precedence for Origins wings.
 */
@Pseudo
@Mixin(targets = "dev.cammiescorner.icarus.forge.entrypoints.Main", remap = false)
abstract class CuriosWingCacheMixin {
    @Inject(method = "lambda$new$1(Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$cachedGetEquippedWings(LivingEntity entity, CallbackInfoReturnable<ItemStack> ci) {
        ItemStack cached = CuriosIcarusFastPath.getClientEquippedWings(entity);
        if (cached != null) {
            ci.setReturnValue(cached);
        }
    }

    @Inject(method = "lambda$new$3(Lnet/minecraft/world/entity/LivingEntity;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$cachedHasWings(LivingEntity entity, CallbackInfoReturnable<Boolean> ci) {
        ItemStack cached = CuriosIcarusFastPath.getClientEquippedWings(entity);
        if (cached != null) {
            ci.setReturnValue(!cached.isEmpty());
        }
    }
}
