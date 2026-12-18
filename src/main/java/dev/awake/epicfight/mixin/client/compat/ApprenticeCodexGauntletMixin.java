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
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Pseudo
@Mixin(targets = "jp.aquafactory.apprenticecodex.compat.epicfight.EpicFightScrollcasterGauntletOffhandBridge", remap = false)
abstract class ApprenticeCodexGauntletMixin {
    @Inject(method = "getExtraRenderedOffhandStack(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$skipNonGauntlet(LivingEntityPatch<?> entitypatch, CallbackInfoReturnable<ItemStack> ci) {
        if (RenderSystem.isOnRenderThread() && ApprenticeCodexGuards.skipGauntletOffhand(entitypatch)) {
            ci.setReturnValue(ItemStack.EMPTY);
        }
    }
}
