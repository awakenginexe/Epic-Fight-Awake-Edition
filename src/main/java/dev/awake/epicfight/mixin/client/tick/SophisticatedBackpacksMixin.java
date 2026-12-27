// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.SophisticatedBackpacksFastPath;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Optional;

/**
 * Skips redundant Accessories/Curios slot scans in Sophisticated Backpacks'
 * {@code PlayerInventoryProvider.getBackpackFromRendered} when all rendered slots are verified empty.
 */
@Pseudo
@Mixin(targets = "net.p3pp3rf1y.sophisticatedbackpacks.util.PlayerInventoryProvider", remap = false)
abstract class SophisticatedBackpacksMixin {
    @Shadow @Final private List<String> renderedHandlers;

    @Inject(method = "getBackpackFromRendered(Lnet/minecraft/world/entity/player/Player;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyRenderedBackpack(Player player, CallbackInfoReturnable<Optional<?>> cir) {
        if (SophisticatedBackpacksFastPath.canReturnEmptyRenderedBackpack(this.renderedHandlers, player)) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
