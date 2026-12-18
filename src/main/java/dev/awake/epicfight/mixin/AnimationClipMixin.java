// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import com.google.common.collect.Maps;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.api.animation.AnimationClip;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.TransformSheet;

import java.util.Map;

@Mixin(value = AnimationClip.class, remap = false)
abstract class AnimationClipMixin {
    @Shadow protected Map<String, TransformSheet> jointTransforms;

    @Redirect(method = "getPoseInTime(F)Lyesman/epicfight/api/animation/Pose;",
            at = @At(value = "NEW", target = "()Lyesman/epicfight/api/animation/Pose;"), require = 0)
    private Pose awake$presizedPose() {
        int size = jointTransforms == null ? 0 : jointTransforms.size();
        return size > 0 ? new Pose(Maps.newHashMapWithExpectedSize(size)) : new Pose();
    }
}
