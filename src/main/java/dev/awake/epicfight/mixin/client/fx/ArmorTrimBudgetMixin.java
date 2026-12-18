// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.fx;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ArmorTrimCache;
import dev.awake.epicfight.client.RenderBudget;
import dev.awake.epicfight.client.RenderStats;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraftforge.registries.ForgeRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

import java.util.Optional;

@Mixin(value = WearableItemLayer.class, remap = false)
abstract class ArmorTrimBudgetMixin {
    @Group(name = "awake_armor_trim", min = 1, max = 1)
    @Redirect(method = "renderLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/armortrim/ArmorTrim;m_266285_(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/item/ItemStack;)Ljava/util/Optional;"))
    private Optional<ArmorTrim> awake$budgetTrimSrg(RegistryAccess registries, ItemStack item, LivingEntityPatch<?> patch,
                                                  LivingEntity entity) {
        return awake$budgetTrim(registries, item, patch, entity);
    }

    @Group(name = "awake_armor_trim", min = 1, max = 1)
    @Redirect(method = "renderLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/armortrim/ArmorTrim;getTrim(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/item/ItemStack;)Ljava/util/Optional;"))
    private Optional<ArmorTrim> awake$budgetTrimNamed(RegistryAccess registries, ItemStack item, LivingEntityPatch<?> patch,
                                                    LivingEntity entity) {
        return awake$budgetTrim(registries, item, patch, entity);
    }

    @Unique
    private static Optional<ArmorTrim> awake$budgetTrim(RegistryAccess registries, ItemStack item,
                                                       LivingEntityPatch<?> patch, LivingEntity entity) {
        var config = AwakeConfig.INSTANCE;
        Optional<ArmorTrim> trim = config.cacheArmorTrims ? ArmorTrimCache.get(registries, item) : ArmorTrim.getTrim(registries, item);
        if (!config.distantArmorTrims || trim.isEmpty()) return trim;
        var id = ForgeRegistries.ITEMS.getKey(item.getItem());
        if (id != null && id.getNamespace().equals("minecraft") && RenderBudget.omitArmorTrim(entity, patch)) {
            if (RenderStats.ENABLED) RenderStats.skippedTrim();
            return Optional.empty();
        }
        return trim;
    }
}
