// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.AnimationMath;
import dev.awake.epicfight.client.StockRenderTypes;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.main.EpicFightSharedConstants;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

@Mixin(value = Armature.class, remap = false)
abstract class ArmatureJointIndexMixin {
    @Shadow @Final private Int2ObjectMap<Joint> jointById;
    @Shadow @Final public Joint rootJoint;
    @Shadow @Final private OpenMatrix4f[] poseMatrices;

    @Unique private Joint[] awake$joints;
    @Unique private AtomicReferenceArray<Joint[]> awake$paths;
    @Unique private static volatile Boolean awake$stockArmature;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void awake$indexRendererJoints(String name, int count, Joint root, Map<String, Joint> joints, CallbackInfo callback) {
        if (count <= 0 || count > EpicFightSharedConstants.MAX_JOINTS) return;
        Class<?> type = getClass();
        if (type != Armature.class && !type.getPackageName().equals("yesman.epicfight.model.armature")) return;
        Joint[] index = new Joint[count];
        for (int i = 0; i < count; i++) index[i] = jointById.get(i);
        awake$joints = index;
        awake$paths = new AtomicReferenceArray<>(count);
    }

    @Inject(method = "setPose", at = @At("HEAD"), cancellable = true)
    private void awake$setPose(Pose pose, CallbackInfo callback) {
        if (awake$joints != null && awake$isStockArmature()) {
            AnimationMath.setPose(rootJoint, pose, poseMatrices);
            callback.cancel();
        }
    }

    @Inject(method = "getBoundTransformFor(Lyesman/epicfight/api/animation/Pose;Lyesman/epicfight/api/animation/Joint;)Lyesman/epicfight/api/utils/math/OpenMatrix4f;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$boundTransform(Pose pose, Joint joint, CallbackInfoReturnable<OpenMatrix4f> callback) {
        Joint[] joints = awake$joints;
        AtomicReferenceArray<Joint[]> paths = awake$paths;
        if (joints == null || paths == null || joint == null || !awake$isStockArmature()) return;
        int id = joint.getId();
        if (id < 0 || id >= joints.length || joints[id] != joint) return;
        Joint[] path = paths.get(id);
        if (path == null) {
            path = AnimationMath.findPath(rootJoint, joint);
            if (path == null) return;
            paths.compareAndSet(id, null, path);
        }
        callback.setReturnValue(AnimationMath.boundTransform(path, pose));
    }

    @Redirect(method = "searchJointById", at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;get(I)Ljava/lang/Object;"))
    private Object awake$lookupJoint(Int2ObjectMap<Joint> table, int id) {
        Joint[] joints = awake$joints;
        return joints != null && id >= 0 && id < joints.length ? joints[id] : table.get(id);
    }

    @Unique private static boolean awake$isStockArmature() {
        Boolean cached = awake$stockArmature;
        if (cached != null) return cached;
        boolean stock = StockRenderTypes.stockHooks(Armature.class);
        awake$stockArmature = stock;
        return stock;
    }
}
