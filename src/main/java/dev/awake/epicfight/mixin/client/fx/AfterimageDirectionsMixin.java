// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.fx;

import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.api.utils.EntitySnapshot;

@Mixin(value = EntitySnapshot.class, remap = false)
abstract class AfterimageDirectionsMixin {
    @Unique private static final Direction[] awake$directions = Direction.values();

    @Redirect(method = "renderModelLists", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"))
    private static Direction[] awake$directions() {
        return awake$directions;
    }
}
