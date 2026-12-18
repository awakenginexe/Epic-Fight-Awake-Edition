// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import dev.awake.epicfight.AnimationMath;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

@Mixin(value = JointTransform.class, remap = false)
abstract class JointTransformMixin implements AnimationMath.EntriesAccess {
    @Shadow @Final private Map<String, JointTransform.TransformEntry> entries;

    @Override public Map<String, JointTransform.TransformEntry> awake$entries() {
        return entries;
    }

    // Empty endpoints otherwise allocate two entry sets and two iterators per sampled joint.
    @Redirect(method = "interpolate(Lyesman/epicfight/api/animation/JointTransform;Lyesman/epicfight/api/animation/JointTransform;"
            + "FLyesman/epicfight/api/animation/JointTransform;)Lyesman/epicfight/api/animation/JointTransform;",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;"), require = 0)
    private static Set<?> awake$entries(Map<?, ?> map) {
        return map.isEmpty() ? Collections.emptySet() : map.entrySet();
    }

    @Redirect(method = "interpolate(Lyesman/epicfight/api/animation/JointTransform;Lyesman/epicfight/api/animation/JointTransform;"
            + "FLyesman/epicfight/api/animation/JointTransform;)Lyesman/epicfight/api/animation/JointTransform;",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;clear()V"), require = 0)
    private static void awake$clearEntries(Map<?, ?> map) {
        if (!map.isEmpty()) map.clear();
    }

    @Inject(method = "getAnimationBoundMatrix", at = @At("HEAD"), cancellable = true)
    private void awake$bindPlainTransform(Joint joint, OpenMatrix4f parent,
                                           CallbackInfoReturnable<OpenMatrix4f> result) {
        OpenMatrix4f bound = AnimationMath.bindWithEntries((JointTransform) (Object) this, entries, joint, parent);
        if (bound != null) result.setReturnValue(bound);
    }
}
