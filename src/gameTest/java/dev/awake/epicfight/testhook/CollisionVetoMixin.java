// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.testhook;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.collider.OBBCollider;

/** Simulate an addon that observes real contacts and changes the entity overload's return value. */
@Mixin(value = OBBCollider.class, remap = false, priority = 900)
abstract class CollisionVetoMixin {
    @Inject(method = "isCollide(Lnet/minecraft/world/entity/Entity;)Z", at = @At("RETURN"), cancellable = true)
    private void testContact(Entity target, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && target.getTags().contains("awake_test_veto")) {
            target.addTag("awake_test_contact");
            result.setReturnValue(false);
        }
    }
}
