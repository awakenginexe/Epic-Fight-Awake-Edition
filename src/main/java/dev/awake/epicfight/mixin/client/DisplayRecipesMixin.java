// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.DisplayRecipes;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Pseudo
@Mixin(targets = "cn.breezeth.kaleidoscope_grilling.skewer.SkewerRecipes", remap = false)
abstract class DisplayRecipesMixin {
    @Inject(method = "recipes()Ljava/util/List;", at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$lookup(CallbackInfoReturnable<List<?>> ci) {
        if (!RenderSystem.isOnRenderThread()) return;
        List<?> found = DisplayRecipes.lookup();
        if (found != null) ci.setReturnValue(found);
    }

    @Inject(method = "recipes()Ljava/util/List;", at = @At("RETURN"), require = 0)
    private static void awake$store(CallbackInfoReturnable<List<?>> ci) {
        if (RenderSystem.isOnRenderThread()) DisplayRecipes.store(ci.getReturnValue());
    }

    @Inject(method = "usesGeneratedModel(Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$usesGeneratedModel(ItemStack stack, CallbackInfoReturnable<Boolean> ci) {
        if (!RenderSystem.isOnRenderThread()) return;
        Boolean result = DisplayRecipes.usesGeneratedModel(stack);
        if (result != null) ci.setReturnValue(result);
    }
}
