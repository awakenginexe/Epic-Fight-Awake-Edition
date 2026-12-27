// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.rebake.BodyDeformation;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

@Mixin(value = BodyDeformation.class, remap = false)
abstract class BodyDeformationMixin {
    @Shadow private static SkinnedMesh source;
    @Shadow private static float[] restCorners;
    @Shadow private static int[] influenceStart;
    @Shadow private static IntArrayList influenceJoint;
    @Shadow private static FloatArrayList influenceWeight;
    @Shadow private static int cornerCount;
    @Shadow private static float[] deformed;
    @Shadow private static boolean valid;

    @Unique private static boolean awake$pending;
    @Unique private static Armature awake$pendingArmature;
    @Unique private static OpenMatrix4f[] awake$pendingPoses;
    @Unique private static OpenMatrix4f[] awake$skinning = new OpenMatrix4f[0];

    @Inject(method = "prepare", at = @At("HEAD"))
    private static void awake$clearPendingOnPrepare(SkinnedMesh body, CallbackInfo ci) {
        if (source != body) {
            awake$clearPending();
        }
    }

    @Inject(method = "beginFrame", at = @At("HEAD"), cancellable = true)
    private static void awake$deferBeginFrame(Armature armature, OpenMatrix4f[] poses, CallbackInfo ci) {
        if (source == null || cornerCount == 0 || armature == null || poses == null) {
            awake$clearPending();
            valid = false;
        } else {
            awake$pendingArmature = armature;
            awake$pendingPoses = poses;
            awake$pending = true;
            valid = false;
        }
        ci.cancel();
    }

    @Inject(method = "deformedCorners", at = @At("HEAD"))
    private static void awake$materializeIfNeeded(CallbackInfoReturnable<float[]> cir) {
        if (!awake$pending) return;
        Armature armature = awake$pendingArmature;
        OpenMatrix4f[] poses = awake$pendingPoses;
        awake$clearPending();
        if (source == null || cornerCount == 0 || armature == null || poses == null) {
            valid = false;
            return;
        }
        int poseCount = poses.length;
        if (awake$skinning.length < poseCount) {
            awake$skinning = OpenMatrix4f.allocateMatrixArray(poseCount);
        }
        for (int joint = 0; joint < poseCount; joint++) {
            OpenMatrix4f.mul(poses[joint], armature.searchJointById(joint).getToOrigin(), awake$skinning[joint]);
        }
        for (int corner = 0; corner < cornerCount; corner++) {
            int base = corner * 3;
            float px = restCorners[base];
            float py = restCorners[base + 1];
            float pz = restCorners[base + 2];
            float x = 0.0F, y = 0.0F, z = 0.0F;
            for (int i = influenceStart[corner], end = influenceStart[corner + 1]; i < end; i++) {
                int joint = influenceJoint.getInt(i);
                if (joint < 0 || joint >= poseCount) continue;
                OpenMatrix4f m = awake$skinning[joint];
                float weight = influenceWeight.getFloat(i);
                x += (m.m00 * px + m.m10 * py + m.m20 * pz + m.m30) * weight;
                y += (m.m01 * px + m.m11 * py + m.m21 * pz + m.m31) * weight;
                z += (m.m02 * px + m.m12 * py + m.m22 * pz + m.m32) * weight;
            }
            deformed[base] = x;
            deformed[base + 1] = y;
            deformed[base + 2] = z;
        }
        valid = true;
    }

    @Inject(method = {"endFrame", "invalidateRest"}, at = @At("HEAD"))
    private static void awake$clearOnEnd(CallbackInfo ci) {
        awake$clearPending();
    }

    @Unique
    private static void awake$clearPending() {
        awake$pending = false;
        awake$pendingArmature = null;
        awake$pendingPoses = null;
    }
}
