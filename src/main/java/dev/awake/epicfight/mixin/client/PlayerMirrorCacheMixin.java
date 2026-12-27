// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.RenderEntityScope;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.world.capabilities.entitypatch.player.PlayerPatch;

@Mixin(value = PlayerPatch.class, remap = false)
abstract class PlayerMirrorCacheMixin {
    @Shadow private boolean mirrorMode;
    @Shadow private boolean handItemsSwapped;
    @Shadow private boolean mirrorModeInitialized;
    @Shadow private boolean mirrorModeDelayed;
    @Shadow private boolean evaluatingMirrorMode;
    @Shadow private ItemStack checkedMainHandItem;
    @Shadow private ItemStack checkedOffHandItem;

    @Inject(method = "updateMirrorMode", at = @At("HEAD"), cancellable = true)
    private void awake$skipUnchangedEmptyOffhandMirrorCheck(CallbackInfo ci) {
        if (evaluatingMirrorMode || !mirrorModeInitialized || mirrorModeDelayed || mirrorMode) {
            return;
        }
        Player player = ((PlayerPatch<?>) (Object) this).getOriginal();
        if (player == null) {
            return;
        }
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        if (main == checkedMainHandItem && off == checkedOffHandItem && off.isEmpty()) {
            ci.cancel();
        }
    }

    @Inject(method = "isMirrorMode", at = @At("HEAD"), cancellable = true)
    private void awake$reuseMirrorStateInRenderScope(CallbackInfoReturnable<Boolean> cir) {
        if (!handItemsSwapped && RenderSystem.isOnRenderThread()
                && RenderEntityScope.isMirrorChecked((LivingEntityPatch<?>) (Object) this)) {
            cir.setReturnValue(mirrorMode);
        }
    }

    @Inject(method = "isMirrorMode", at = @At("RETURN"))
    private void awake$recordMirrorStateInRenderScope(CallbackInfoReturnable<Boolean> cir) {
        if (!handItemsSwapped && RenderSystem.isOnRenderThread()) {
            RenderEntityScope.markMirrorChecked((LivingEntityPatch<?>) (Object) this);
        }
    }
}
