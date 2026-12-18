// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.AccessoriesFastPath;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates Accessories' per-call ArrayList/SlotEntryReference/Stream allocations inside
 * {@code EnchantmentHelper.getEnchantmentLevel(Enchantment, LivingEntity)} on the client render thread
 * while delegating every stack check to {@code EnchantmentHelper.getItemEnchantmentLevel}.
 */
@Mixin(value = EnchantmentHelper.class, remap = false)
abstract class AccessoriesEnchantmentMixin {
    @Inject(method = {
            "getEnchantmentLevel(Lnet/minecraft/world/item/enchantment/Enchantment;Lnet/minecraft/world/entity/LivingEntity;)I",
            "m_44836_(Lnet/minecraft/world/item/enchantment/Enchantment;Lnet/minecraft/world/entity/LivingEntity;)I"
    }, at = @At("HEAD"), cancellable = true)
    private static void awake$clientEnchantmentLevel(Enchantment enchantment, LivingEntity entity,
                                                     CallbackInfoReturnable<Integer> ci) {
        int level = AccessoriesFastPath.computeClientEnchantmentLevel(enchantment, entity);
        if (level >= 0) {
            ci.setReturnValue(level);
        }
    }
}
