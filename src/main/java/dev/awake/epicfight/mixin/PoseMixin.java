// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import dev.awake.epicfight.AnimationMath;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.Pose;

import java.util.Map;

@Mixin(value = Pose.class, remap = false)
abstract class PoseMixin {
    @Shadow @Final protected Map<String, JointTransform> jointTransformData;

    @Inject(method = "orElseEmpty", at = @At("HEAD"), cancellable = true)
    private void awake$resolveJoint(String name, CallbackInfoReturnable<JointTransform> result) {
        result.setReturnValue(AnimationMath.jointOrEmpty(jointTransformData, name));
    }
}
