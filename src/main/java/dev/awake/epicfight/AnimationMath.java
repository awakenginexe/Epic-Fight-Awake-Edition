// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.animation.JointTransform.TransformEntry;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.utils.math.AnimationTransformEntry;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.util.HashMap;
import java.util.Map;

public final class AnimationMath {
    private static final JointTransform MISSING_JOINT = JointTransform.empty();
    private static final OpenMatrix4f IDENTITY = new OpenMatrix4f();
    private static final ThreadLocal<MatrixScratch> MATRIX_SCRATCH = ThreadLocal.withInitial(MatrixScratch::new);
    private static final ThreadLocal<BoundScratch> BOUND_SCRATCH = ThreadLocal.withInitial(BoundScratch::new);

    private static final class StockTransforms {
        static final boolean SUPPORTED = HookChecks.stockHooks(JointTransform.class)
                && HookChecks.stockHooks(AnimationTransformEntry.class);
    }

    private static boolean stockTransformsSupported() {
        return HookChecks.hasLookupOverrideForTest()
                ? HookChecks.stockHooks(JointTransform.class) && HookChecks.stockHooks(AnimationTransformEntry.class)
                : StockTransforms.SUPPORTED;
    }

    public interface EntriesAccess {
        Map<String, TransformEntry> awake$entries();
    }

    private AnimationMath() {}

    public static JointTransform jointOrEmpty(Map<String, JointTransform> transforms, String name) {
        if (transforms.getClass() != HashMap.class) {
            return transforms.getOrDefault(name, JointTransform.empty());
        }
        JointTransform transform = transforms.getOrDefault(name, MISSING_JOINT);
        return transform == MISSING_JOINT ? JointTransform.empty() : transform;
    }

    /** Root entry point for {@code Armature.setPose} avoiding root identity allocation on missing joints. */
    public static void setPose(Joint root, Pose pose, OpenMatrix4f[] matrices) {
        setPose(root, IDENTITY, pose, matrices);
    }

    /** Follow the current hierarchy without an iterator per joint. Results can escape to render layers. */
    public static void setPose(Joint joint, OpenMatrix4f parent, Pose pose, OpenMatrix4f[] matrices) {
        boolean stockPose = pose.getClass() == Pose.class;
        JointTransform transform = stockPose ? pose.get(joint.getName()) : pose.orElseEmpty(joint.getName());
        OpenMatrix4f value;
        if (transform == null) {
            value = new OpenMatrix4f().mulBack(parent).mulBack(joint.getLocalTransform()).mulBack(IDENTITY);
        } else {
            OpenMatrix4f effectiveParent = parent == IDENTITY && hasEntries(transform) ? new OpenMatrix4f() : parent;
            value = transform.getAnimationBoundMatrix(joint, effectiveParent);
        }
        matrices[joint.getId()] = value;
        var children = joint.getSubJoints();
        for (int i = 0; i < children.size(); i++) setPose(children.get(i), value, pose, matrices);
    }

    /** Pure read-only DFS locating the root-to-target path without mutating Armature.pathIndexMap. */
    public static Joint[] findPath(Joint root, Joint target) {
        if (root == null || target == null) return null;
        if (root == target) return new Joint[]{root};
        java.util.ArrayList<Joint> steps = new java.util.ArrayList<>(8);
        if (!collectPath(root, target, steps)) return null;
        return steps.toArray(Joint[]::new);
    }

    private static boolean collectPath(Joint current, Joint target, java.util.ArrayList<Joint> steps) {
        steps.add(current);
        if (current == target) return true;
        var children = current.getSubJoints();
        for (int i = 0; i < children.size(); i++) {
            if (collectPath(children.get(i), target, steps)) return true;
        }
        steps.remove(steps.size() - 1);
        return false;
    }

    /** Iterative root-to-target bound transform using thread-local scratch; always returns a fresh OpenMatrix4f. */
    public static OpenMatrix4f boundTransform(Joint[] path, Pose pose) {
        boolean stockPose = pose.getClass() == Pose.class;
        int len = path.length;
        if (len == 1) {
            Joint joint = path[0];
            JointTransform transform = stockPose ? pose.get(joint.getName()) : pose.orElseEmpty(joint.getName());
            if (transform == null) {
                return new OpenMatrix4f().mulBack(IDENTITY).mulBack(joint.getLocalTransform()).mulBack(IDENTITY);
            }
            return transform.getAnimationBoundMatrix(joint, hasEntries(transform) ? new OpenMatrix4f() : IDENTITY);
        }
        BoundScratch scratch = BOUND_SCRATCH.get();
        if (scratch.active) {
            OpenMatrix4f cur = new OpenMatrix4f();
            for (int i = 0; i < len; i++) {
                Joint joint = path[i];
                JointTransform transform = stockPose ? pose.get(joint.getName()) : pose.orElseEmpty(joint.getName());
                cur = transform == null
                        ? new OpenMatrix4f().mulBack(cur).mulBack(joint.getLocalTransform()).mulBack(IDENTITY)
                        : transform.getAnimationBoundMatrix(joint, cur);
            }
            return cur;
        }
        scratch.active = true;
        try {
            OpenMatrix4f parent = IDENTITY;
            for (int i = 0; i < len - 1; i++) {
                Joint joint = path[i];
                JointTransform transform = stockPose ? pose.get(joint.getName()) : pose.orElseEmpty(joint.getName());
                OpenMatrix4f out = parent == scratch.a ? scratch.b : scratch.a;
                if (transform == null) {
                    out.setIdentity().mulBack(parent).mulBack(joint.getLocalTransform()).mulBack(IDENTITY);
                    parent = out;
                } else if (transform instanceof EntriesAccess access && stockTransformsSupported()) {
                    OpenMatrix4f bound = bindInto(transform, access.awake$entries(), joint, parent, out);
                    if (bound != null) {
                        parent = bound;
                    } else {
                        OpenMatrix4f effectiveParent = parent == IDENTITY ? new OpenMatrix4f() : parent;
                        parent = transform.getAnimationBoundMatrix(joint, effectiveParent);
                    }
                } else {
                    OpenMatrix4f effectiveParent = parent == IDENTITY && hasEntries(transform) ? new OpenMatrix4f() : parent;
                    parent = transform.getAnimationBoundMatrix(joint, effectiveParent);
                }
            }
            Joint target = path[len - 1];
            JointTransform lastTransform = stockPose ? pose.get(target.getName()) : pose.orElseEmpty(target.getName());
            if (lastTransform == null) {
                return new OpenMatrix4f().mulBack(parent).mulBack(target.getLocalTransform()).mulBack(IDENTITY);
            }
            OpenMatrix4f effectiveParent = parent == IDENTITY && hasEntries(lastTransform) ? new OpenMatrix4f() : parent;
            return lastTransform.getAnimationBoundMatrix(target, effectiveParent);
        } finally {
            scratch.active = false;
        }
    }

    public static OpenMatrix4f bind(JointTransform transform, Joint joint, OpenMatrix4f parent) {
        MatrixScratch scratch = MATRIX_SCRATCH.get();
        if (transform.getClass() != JointTransform.class || scratch.active) {
            OpenMatrix4f animation = transform.toMatrix();
            return new OpenMatrix4f().mulBack(parent).mulBack(joint.getLocalTransform()).mulBack(animation);
        }
        // Retain the identity multiply and evaluation order from AnimationTransformEntry.
        scratch.active = true;
        try {
            toMatrix(transform, scratch.rotation, scratch.animation);
            return new OpenMatrix4f().mulBack(parent).mulBack(joint.getLocalTransform()).mulBack(scratch.animation);
        } finally {
            scratch.active = false;
        }
    }

    /**
     * Evaluates {@code JointTransform.getAnimationBoundMatrix} without allocating {@link AnimationTransformEntry}
     * when all keys in {@code entries} are a subset of the 5 {@code BINDING_PRIORITY} constants.
     * Returns {@code null} when an unknown key, custom transform subclass, or foreign hook requires upstream fallback.
     */
    public static OpenMatrix4f bindWithEntries(JointTransform transform, Map<String, TransformEntry> entries,
                                               Joint joint, OpenMatrix4f parent) {
        if (!stockTransformsSupported()) return null;
        if (entries.isEmpty()) return bind(transform, joint, parent);
        return bindInto(transform, entries, joint, parent, new OpenMatrix4f());
    }

    static OpenMatrix4f bindInto(JointTransform transform, Map<String, TransformEntry> entries,
                                 Joint joint, OpenMatrix4f parent, OpenMatrix4f dest) {
        if (transform.getClass() != JointTransform.class) return null;
        MatrixScratch scratch = MATRIX_SCRATCH.get();
        if (scratch.active) return null;
        if (entries.isEmpty()) {
            scratch.active = true;
            try {
                OpenMatrix4f local = joint.getLocalTransform();
                toMatrix(transform, scratch.rotation, scratch.animation);
                return dest.setIdentity().mulBack(parent).mulBack(local).mulBack(scratch.animation);
            } finally {
                scratch.active = false;
            }
        }
        int matched = 0;
        TransformEntry eParent = entries.get(JointTransform.PARENT);
        if (eParent != null) {
            if (!plainEntry(eParent)) return null;
            matched++;
        }
        TransformEntry eLocal = entries.get(JointTransform.JOINT_LOCAL_TRANSFORM);
        if (eLocal != null) {
            if (!plainEntry(eLocal)) return null;
            matched++;
        }
        TransformEntry eAnim = entries.get(JointTransform.ANIMATION_TRANSFORM);
        if (eAnim != null) {
            if (!plainEntry(eAnim)) return null;
            matched++;
        }
        TransformEntry eFront = entries.get(JointTransform.RESULT1);
        if (eFront != null) {
            if (!plainEntry(eFront)) return null;
            matched++;
        }
        TransformEntry eOverwrite = entries.get(JointTransform.RESULT2);
        if (eOverwrite != null) {
            if (!plainEntry(eOverwrite)) return null;
            matched++;
        }
        if (matched != entries.size()) return null;

        scratch.active = true;
        try {
            OpenMatrix4f local = joint.getLocalTransform();
            dest.setIdentity();

            if (eParent == null) {
                dest.mulBack(parent);
            } else {
                toMatrix(eParent.transform, scratch.rotation, scratch.entry);
                scratch.combined.setIdentity();
                OpenMatrix4f combined = eParent.multiplyFunction.mul(scratch.entry, parent, scratch.combined);
                dest.mulBack(combined);
            }

            if (eLocal == null) {
                dest.mulBack(local);
            } else {
                toMatrix(eLocal.transform, scratch.rotation, scratch.entry);
                scratch.combined.setIdentity();
                OpenMatrix4f combined = eLocal.multiplyFunction.mul(scratch.entry, local, scratch.combined);
                dest.mulBack(combined);
            }

            toMatrix(transform, scratch.rotation, scratch.animation);
            if (eAnim == null) {
                dest.mulBack(scratch.animation);
            } else {
                toMatrix(eAnim.transform, scratch.rotation, scratch.entry);
                scratch.combined.setIdentity();
                OpenMatrix4f combined = eAnim.multiplyFunction.mul(scratch.entry, scratch.animation, scratch.combined);
                dest.mulBack(combined);
            }

            if (eFront != null) {
                toMatrix(eFront.transform, scratch.rotation, scratch.entry);
                eFront.multiplyFunction.mul(dest, scratch.entry, dest);
            }

            if (eOverwrite != null) {
                toMatrix(eOverwrite.transform, scratch.rotation, scratch.entry);
                eOverwrite.multiplyFunction.mul(dest, scratch.entry, dest);
            }
            return dest;
        } finally {
            scratch.active = false;
        }
    }

    private static boolean plainEntry(TransformEntry entry) {
        return entry.transform != null && entry.transform.getClass() == JointTransform.class
                && entry.multiplyFunction != null;
    }

    private static boolean hasEntries(JointTransform transform) {
        return !(transform instanceof EntriesAccess access) || !access.awake$entries().isEmpty();
    }

    private static void toMatrix(JointTransform transform, OpenMatrix4f rotationScratch, OpenMatrix4f out) {
        OpenMatrix4f.fromQuaternion(transform.rotation(), rotationScratch.setIdentity());
        out.setIdentity().translate(transform.translation()).mulBack(rotationScratch).scale(transform.scale());
    }

    private static final class MatrixScratch {
        final OpenMatrix4f rotation = new OpenMatrix4f();
        final OpenMatrix4f animation = new OpenMatrix4f();
        final OpenMatrix4f entry = new OpenMatrix4f();
        final OpenMatrix4f combined = new OpenMatrix4f();
        boolean active;
    }

    private static final class BoundScratch {
        final OpenMatrix4f a = new OpenMatrix4f();
        final OpenMatrix4f b = new OpenMatrix4f();
        boolean active;
    }
}
