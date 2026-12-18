// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.RenderItemKeys;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.bettercombat.logic.WeaponRegistry", remap = false)
abstract class BetterCombatKeyMixin {
    @Redirect(method = "getAttributes(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/DefaultedRegistry;m_7981_(Ljava/lang/Object;)Lnet/minecraft/resources/ResourceLocation;"),
            require = 0)
    private static ResourceLocation awake$itemKey(DefaultedRegistry<Item> registry, Object item) {
        return RenderItemKeys.lookup(registry, (Item) item);
    }
}
