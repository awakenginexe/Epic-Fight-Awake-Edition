// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import dev.awake.epicfight.BoxProjection;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.collider.OBBCollider;

@Mixin(value = OBBCollider.class, remap = false)
abstract class ObbColliderMixin {
    // The sweep replaces these immutable placeholders before testing the box.
    @Redirect(method = "<init>(Lnet/minecraft/world/phys/AABB;DDDDDD)V",
            slice = @Slice(from = @At(value = "FIELD", ordinal = 1,
                    target = "Lyesman/epicfight/api/collider/OBBCollider;rotatedVertices:[Lnet/minecraft/world/phys/Vec3;")),
            at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private Vec3 awake$emptyVector(double x, double y, double z) {
        return (Double.doubleToRawLongBits(x) | Double.doubleToRawLongBits(y) | Double.doubleToRawLongBits(z)) == 0
                ? Vec3.ZERO : new Vec3(x, y, z);
    }

    @Inject(method = "checkSeparateAxisOverlap", at = @At("HEAD"), cancellable = true)
    private static void awake$project(Vec3 axis, Vec3 offset, OBBCollider left, OBBCollider right,
                                      CallbackInfoReturnable<Boolean> result) {
        Boolean overlaps = BoxProjection.overlaps(axis, offset, ((ObbAccess) left).awake$getRotatedVertices(),
                ((ObbAccess) right).awake$getRotatedVertices());
        if (overlaps != null) result.setReturnValue(overlaps);
    }
}
