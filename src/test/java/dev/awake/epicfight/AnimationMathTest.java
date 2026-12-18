// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.utils.math.MatrixOperation;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class AnimationMathTest {
    @Test
    void interpolationRedirectNamesTheOverloadWithBothEntryWalks() throws Exception {
        var mixin = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.JointTransformMixin").accept(mixin, 0);
        var hook = mixin.methods.stream()
                .filter(m -> m.name.equals("awake$entries") && m.desc.equals("(Ljava/util/Map;)Ljava/util/Set;"))
                .findFirst().orElseThrow();
        var allAnns = new ArrayList<org.objectweb.asm.tree.AnnotationNode>();
        if (hook.visibleAnnotations != null) allAnns.addAll(hook.visibleAnnotations);
        if (hook.invisibleAnnotations != null) allAnns.addAll(hook.invisibleAnnotations);
        var values = allAnns.stream()
                .filter(a -> "Lorg/spongepowered/asm/mixin/injection/Redirect;".equals(a.desc))
                .findFirst().orElseThrow().values;
        var selectors = (java.util.List<?>) values.get(values.indexOf("method") + 1);
        var target = new ClassNode();
        new ClassReader(JointTransform.class.getName()).accept(target, 0);
        var method = target.methods.stream().filter(m -> selectors.contains(m.name + m.desc)).findFirst().orElseThrow();
        int walks = 0;
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals("java/util/Map")
                    && call.name.equals("entrySet")) walks++;
        }
        assertEquals(2, walks);
    }

    @Test
    void emptyTransformEntriesMatchUpstreamMatrixOrderExactly() {
        Random random = new Random(147);
        for (int i = 0; i < 512; i++) {
            OpenMatrix4f parent = matrix(random);
            Joint joint = new Joint("joint", 0, matrix(random));
            JointTransform transform = randomTransform(random);

            assertArrayEquals(bits(transform.getAnimationBoundMatrix(joint, parent)),
                    bits(AnimationMath.bind(transform, joint, parent)));
        }
    }

    @Test
    void nestedJointEvaluationCannotClobberOuterScratchOrEscapeWithIt() {
        Random random = new Random(13);
        OpenMatrix4f parent = matrix(random), local = matrix(random);
        JointTransform outer = randomTransform(random), inner = randomTransform(random);
        Joint innerJoint = new Joint("inner", 1, matrix(random));
        OpenMatrix4f[] nested = new OpenMatrix4f[1];
        Joint hook = new Joint("outer", 0, local) {
            @Override public OpenMatrix4f getLocalTransform() {
                nested[0] = AnimationMath.bind(inner, innerJoint, parent);
                return super.getLocalTransform();
            }
        };
        var result = AnimationMath.bind(outer, hook, parent);
        assertNotNull(nested[0]);
        AnimationMath.bind(randomTransform(random), innerJoint, parent);
        assertArrayEquals(bits(outer.getAnimationBoundMatrix(new Joint("outer", 0, local), parent)), bits(result));
        assertArrayEquals(bits(inner.getAnimationBoundMatrix(innerJoint, parent)), bits(nested[0]));
    }

    @Test
    void traversesLiveChildrenWithFreshResultsAndModifiedOrMissingJoints() {
        Random random = new Random(11);
        Joint root = new Joint("root", 0, matrix(random));
        Joint arm = new Joint("arm", 1, matrix(random));
        Joint hand = new Joint("hand", 2, matrix(random));
        root.addSubJoints(arm);
        Armature rig = new Armature("test", 3, root, Map.of("root", root, "arm", arm, "hand", hand));
        Pose pose = new Pose();
        pose.putJointData("root", randomTransform(random));
        JointTransform modified = randomTransform(random);
        modified.parent(randomTransform(random), OpenMatrix4f::mul);
        pose.putJointData("hand", modified);
        OpenMatrix4f[] actual = new OpenMatrix4f[3];
        AnimationMath.setPose(root, new OpenMatrix4f(), pose, actual);
        assertNull(actual[2]);
        var old = actual[0];
        arm.addSubJoints(hand);
        pose.get("root").translation().x += 1;
        AnimationMath.setPose(root, new OpenMatrix4f(), pose, actual);
        assertNotSame(old, actual[0]);
        OpenMatrix4f[] expected = rig.getPoseAsTransformMatrix(pose, false);
        for (int i = 0; i < 3; i++) assertArrayEquals(bits(expected[i]), bits(actual[i]));
    }

    @Test
    void poseFallbackIsFreshAndExplicitNullIsPreserved() {
        Map<String, JointTransform> transforms = new HashMap<>();
        JointTransform existing = JointTransform.translation(new Vec3f(2, 3, 4));
        transforms.put("existing", existing);
        transforms.put("null", null);

        assertSame(existing, AnimationMath.jointOrEmpty(transforms, "existing"));
        assertNull(AnimationMath.jointOrEmpty(transforms, "null"));
        JointTransform missing = AnimationMath.jointOrEmpty(transforms, "missing");
        missing.translation().set(10, 10, 10);
        assertEquals(0, AnimationMath.jointOrEmpty(transforms, "missing").translation().x);
        assertFalse(transforms.containsKey("missing"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allBindingPriorityEntryCombinationsAndCustomOperationsMatchUpstreamBitForBit() throws Exception {
        Field entriesField = JointTransform.class.getDeclaredField("entries");
        entriesField.setAccessible(true);
        Random random = new Random(2018);
        MatrixOperation customOp = (left, right, dest) -> {
            OpenMatrix4f out = OpenMatrix4f.mul(left, right, dest);
            out.m30 += 0.25F;
            return out;
        };
        MatrixOperation[] ops = {OpenMatrix4f::mul, OpenMatrix4f::mulAsOrigin, OpenMatrix4f::mulAsOriginInverse, customOp};

        HookChecks.setClassInfoLookupForTest(name -> List.of());
        try {
            for (int mask = 0; mask < 32; mask++) {
                for (MatrixOperation op : ops) {
                    OpenMatrix4f parent = matrix(random);
                    Joint joint = new Joint("j", 0, matrix(random));
                    JointTransform transform = randomTransform(random);
                    if ((mask & 1) != 0) transform.parent(randomTransform(random), op);
                    if ((mask & 2) != 0) transform.jointLocal(randomTransform(random), op);
                    if ((mask & 4) != 0) transform.animationTransform(randomTransform(random), op);
                    if ((mask & 8) != 0) transform.frontResult(randomTransform(random), op);
                    if ((mask & 16) != 0) transform.overwriteRotation(randomTransform(random));

                    Map<String, JointTransform.TransformEntry> entries =
                            (Map<String, JointTransform.TransformEntry>) entriesField.get(transform);
                    OpenMatrix4f expected = transform.getAnimationBoundMatrix(joint, parent);
                    OpenMatrix4f actual = AnimationMath.bindWithEntries(transform, entries, joint, parent);
                    assertNotNull(actual, "mask=" + mask);
                    assertNotSame(expected, actual);
                    assertArrayEquals(bits(expected), bits(actual), "mask=" + mask);
                }
            }

            // Unknown entry key must return null to trigger upstream fallback.
            JointTransform unknown = randomTransform(random);
            Map<String, JointTransform.TransformEntry> unknownEntries =
                    (Map<String, JointTransform.TransformEntry>) entriesField.get(unknown);
            unknownEntries.put("custom_addon_stage", new JointTransform.TransformEntry(OpenMatrix4f::mul, randomTransform(random)));
            assertNull(AnimationMath.bindWithEntries(unknown, unknownEntries, new Joint("j", 0, matrix(random)), matrix(random)));
        } finally {
            HookChecks.setClassInfoLookupForTest(null);
        }
    }

    @Test
    void iterativeBoundTransformMatchesUpstreamIsFreshAndThreadSafeAcrossClientAndServerThreads() throws Exception {
        Random random = new Random(404);
        Joint root = new Joint("root", 0, matrix(random));
        Joint torso = new Joint("torso", 1, matrix(random));
        Joint chest = new Joint("chest", 2, matrix(random));
        Joint arm = new Joint("arm", 3, matrix(random));
        Joint hand = new Joint("hand", 4, matrix(random));
        root.addSubJoints(torso);
        torso.addSubJoints(chest);
        chest.addSubJoints(arm);
        arm.addSubJoints(hand);
        Armature rig = new Armature("biped", 5, root,
                Map.of("root", root, "torso", torso, "chest", chest, "arm", arm, "hand", hand));

        Pose pose = new Pose();
        pose.putJointData("root", randomTransform(random));
        // Deliberately omit "torso" to exercise missing-joint path without JointTransform.empty() allocation.
        JointTransform chestT = randomTransform(random);
        chestT.frontResult(randomTransform(random), OpenMatrix4f::mulAsOrigin);
        pose.putJointData("chest", chestT);
        pose.putJointData("hand", randomTransform(random));

        for (Joint target : List.of(root, torso, chest, arm, hand)) {
            Joint[] path = AnimationMath.findPath(root, target);
            assertNotNull(path);
            assertSame(root, path[0]);
            assertSame(target, path[path.length - 1]);
            OpenMatrix4f expected = rig.getBoundTransformFor(pose, target);
            OpenMatrix4f actual1 = AnimationMath.boundTransform(path, pose);
            OpenMatrix4f actual2 = AnimationMath.boundTransform(path, pose);
            assertNotSame(actual1, actual2);
            assertArrayEquals(bits(expected), bits(actual1));
            actual1.m30 = -12345.0F;
            assertArrayEquals(bits(expected), bits(actual2));
        }

        // Disconnected joint returns null path for clean fallback.
        assertNull(AnimationMath.findPath(root, new Joint("stranger", 9, matrix(random))));

        // Dual-thread stress test (simulating integrated server + client render thread simultaneously).
        Joint[] handPath = AnimationMath.findPath(root, hand);
        int[] expectedBits = bits(rig.getBoundTransformFor(pose, hand));
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                tasks.add(() -> {
                    for (int iter = 0; iter < 500; iter++) {
                        assertArrayEquals(expectedBits, bits(AnimationMath.boundTransform(handPath, pose)));
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) f.get();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void jointTransformClearGuardAndAnimationClipPresizeMixinsTargetExpectedSignatures() throws Exception {
        ClassNode jt = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.JointTransformMixin").accept(jt, 0);
        assertTrue(jt.methods.stream().anyMatch(m -> m.name.equals("awake$clearEntries")));

        ClassNode clip = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.AnimationClipMixin").accept(clip, 0);
        assertTrue(clip.methods.stream().anyMatch(m -> m.name.equals("awake$presizedPose")));
    }

    static JointTransform randomTransform(Random random) {
        return JointTransform.fromPrimitives(random.nextFloat(), -random.nextFloat(), random.nextFloat(),
                random.nextFloat(), -random.nextFloat(), random.nextFloat(), random.nextFloat(),
                random.nextFloat() * 2, random.nextFloat() * 3, random.nextFloat());
    }

    static OpenMatrix4f matrix(Random random) {
        return randomTransform(random).toMatrix();
    }

    static int[] bits(OpenMatrix4f matrix) {
        FloatBuffer buffer = FloatBuffer.allocate(16);
        matrix.store(buffer);
        int[] bits = new int[16];
        for (int i = 0; i < bits.length; i++) {
            bits[i] = Float.floatToIntBits(buffer.get(i));
        }
        return bits;
    }
}
