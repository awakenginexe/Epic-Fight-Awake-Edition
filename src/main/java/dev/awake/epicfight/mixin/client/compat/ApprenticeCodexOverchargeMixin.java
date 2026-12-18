// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.compat.ApprenticeCodexGuards;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "jp.aquafactory.apprenticecodex.item.spellchargedgreatsword.SpellchargedGreatsword", remap = false)
abstract class ApprenticeCodexOverchargeMixin {
    @Inject(method = "isOverchargeActive(Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipPlainStacks(ItemStack stack, CallbackInfoReturnable<Boolean> ci) {
        if (RenderSystem.isOnRenderThread() && ApprenticeCodexGuards.skipOverchargeActive(stack)) {
            ci.setReturnValue(Boolean.FALSE);
        }
    }
}
