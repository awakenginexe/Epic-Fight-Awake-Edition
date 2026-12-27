// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.client.model.rebake.VanillaPartCapture;
import yesman.epicfight.api.client.model.rebake.VanillaPoseSync;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.util.Map;
import java.util.WeakHashMap;

/** Zero-allocation implementation of Epic Fight 20.15.5's {@code VanillaPoseSync.apply}. */
public final class VanillaPoseSyncFastPath {
    private static final String[] JOINT_NAMES = {"Head", "Chest", "Arm_R", "Arm_L", "Thigh_R", "Thigh_L"};
    private static final OpenMatrix4f MODEL_TO_PART = buildBridge();
    private static final Map<Armature, Joint[]> JOINT_CACHE = new WeakHashMap<>();
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final class Support {
        static final boolean STOCK = StockRenderTypes.stockHooks(VanillaPoseSync.class);
    }

    static {
        ClientLifecycle.onDisconnectOrUnload(VanillaPoseSyncFastPath::clear);
    }

    private VanillaPoseSyncFastPath() {}

    public static void clear() {
        synchronized (JOINT_CACHE) {
            JOINT_CACHE.clear();
        }
    }

    public static boolean supported() {
        return Support.STOCK;
    }

    public static void apply(HumanoidModel<?> model, Armature armature, OpenMatrix4f[] poses) {
        if (model == null || armature == null || poses == null) return;
        Joint[] joints = lookupJoints(armature);
        Scratch scratch = SCRATCH.get();
        applyOne(model.head, joints[0], poses, scratch);
        applyOne(model.body, joints[1], poses, scratch);
        applyOne(model.rightArm, joints[2], poses, scratch);
        applyOne(model.leftArm, joints[3], poses, scratch);
        applyOne(model.rightLeg, joints[4], poses, scratch);
        applyOne(model.leftLeg, joints[5], poses, scratch);
        copyPose(model.head, model.hat);
    }

    private static Joint[] lookupJoints(Armature armature) {
        synchronized (JOINT_CACHE) {
            Joint[] cached = JOINT_CACHE.get(armature);
            if (cached != null) return cached;
            Joint[] resolved = new Joint[JOINT_NAMES.length];
            for (int i = 0; i < JOINT_NAMES.length; i++) {
                String name = JOINT_NAMES[i];
                resolved[i] = armature.hasJoint(name) ? armature.searchJointByName(name) : null;
            }
            JOINT_CACHE.put(armature, resolved);
            return resolved;
        }
    }

    private static void applyOne(ModelPart part, Joint joint, OpenMatrix4f[] poses, Scratch scratch) {
        if (part == null || joint == null) return;
        int id = joint.getId();
        if (id < 0 || id >= poses.length || poses[id] == null) return;

        OpenMatrix4f.mul(MODEL_TO_PART, poses[id], scratch.a);
        OpenMatrix4f.mul(scratch.a, joint.getToOrigin(), scratch.b);
        OpenMatrix4f.mul(scratch.b, MODEL_TO_PART, scratch.a);
        writeBindMatrix(part.getInitialPose(), scratch.c);
        OpenMatrix4f.mul(scratch.a, scratch.c, scratch.b);
        decomposeInto(scratch.b, part);
    }

    private static void writeBindMatrix(PartPose bind, OpenMatrix4f matrix) {
        float sa = Mth.sin(bind.xRot), ca = Mth.cos(bind.xRot);
        float sb = Mth.sin(bind.yRot), cb = Mth.cos(bind.yRot);
        float sc = Mth.sin(bind.zRot), cc = Mth.cos(bind.zRot);
        matrix.m00 = cb * cc;
        matrix.m01 = cb * sc;
        matrix.m02 = -sb;
        matrix.m03 = 0.0F;
        matrix.m10 = cc * sb * sa - sc * ca;
        matrix.m11 = sc * sb * sa + cc * ca;
        matrix.m12 = cb * sa;
        matrix.m13 = 0.0F;
        matrix.m20 = cc * sb * ca + sc * sa;
        matrix.m21 = sc * sb * ca - cc * sa;
        matrix.m22 = cb * ca;
        matrix.m23 = 0.0F;
        matrix.m30 = bind.x / 16.0F;
        matrix.m31 = bind.y / 16.0F;
        matrix.m32 = bind.z / 16.0F;
        matrix.m33 = 1.0F;
    }

    private static void decomposeInto(OpenMatrix4f matrix, ModelPart part) {
        float scaleX = length(matrix.m00, matrix.m01, matrix.m02);
        float scaleY = length(matrix.m10, matrix.m11, matrix.m12);
        float scaleZ = length(matrix.m20, matrix.m21, matrix.m22);
        if (scaleX < 1.0E-5F || scaleY < 1.0E-5F || scaleZ < 1.0E-5F) return;

        float m00 = matrix.m00 / scaleX, m01 = matrix.m01 / scaleX, m02 = matrix.m02 / scaleX;
        float m11 = matrix.m11 / scaleY, m12 = matrix.m12 / scaleY;
        float m21 = matrix.m21 / scaleZ, m22 = matrix.m22 / scaleZ;

        float yRot = (float) Math.asin(-Mth.clamp(m02, -1.0F, 1.0F));
        float xRot;
        float zRot;
        if (Math.abs(m02) < 0.9999F) {
            xRot = (float) Math.atan2(m12, m22);
            zRot = (float) Math.atan2(m01, m00);
        } else {
            xRot = (float) Math.atan2(-m21, m11);
            zRot = 0.0F;
        }

        part.x = matrix.m30 * 16.0F;
        part.y = matrix.m31 * 16.0F;
        part.z = matrix.m32 * 16.0F;
        part.xRot = xRot;
        part.yRot = yRot;
        part.zRot = zRot;
        part.xScale = scaleX;
        part.yScale = scaleY;
        part.zScale = scaleZ;
    }

    private static float length(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static void copyPose(ModelPart from, ModelPart to) {
        if (from == null || to == null) return;
        to.x = from.x;
        to.y = from.y;
        to.z = from.z;
        to.xRot = from.xRot;
        to.yRot = from.yRot;
        to.zRot = from.zRot;
        to.xScale = from.xScale;
        to.yScale = from.yScale;
        to.zScale = from.zScale;
    }

    private static OpenMatrix4f buildBridge() {
        OpenMatrix4f matrix = new OpenMatrix4f();
        matrix.m00 = -1.0F;
        matrix.m11 = -1.0F;
        matrix.m22 = 1.0F;
        matrix.m31 = VanillaPartCapture.MODEL_Y_OFFSET;
        return matrix;
    }

    private static final class Scratch {
        final OpenMatrix4f a = new OpenMatrix4f();
        final OpenMatrix4f b = new OpenMatrix4f();
        final OpenMatrix4f c = new OpenMatrix4f();
    }
}
