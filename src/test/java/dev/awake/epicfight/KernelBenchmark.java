// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import com.sun.management.ThreadMXBean;
import dev.awake.epicfight.client.RetainedGeometryBenchmark;
import dev.awake.epicfight.client.SpriteUvBenchmark;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.collider.OBBCollider;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;

public final class KernelBenchmark {
    private static final int OPERATIONS = 65_536;
    private static final int SAMPLES = 7;
    private static volatile double result;

    private KernelBenchmark() {}

    public static void main(String[] args) throws Throwable {
        Locale.setDefault(Locale.ROOT);
        ThreadMXBean allocation = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!allocation.isThreadAllocatedMemorySupported()) throw new IllegalStateException("Need JVM allocation counters");
        allocation.setThreadAllocatedMemoryEnabled(true);

        Random random = new Random(20_14_17);
        JointTransform[] transforms = new JointTransform[256];
        OpenMatrix4f[] parents = new OpenMatrix4f[transforms.length];
        Joint[] joints = new Joint[transforms.length];
        AxisCase[] collision = new AxisCase[transforms.length];
        for (int i = 0; i < transforms.length; i++) {
            transforms[i] = AnimationMathTest.randomTransform(random);
            parents[i] = AnimationMathTest.matrix(random);
            joints[i] = new Joint("test", 0, AnimationMathTest.matrix(random));
            Box weapon = new Box();
            weapon.transform(AnimationMathTest.matrix(random));
            double x = random.nextDouble() * 5 - 2.5;
            AABB bounds = new AABB(x, -1, -2, x + 1, 1, 1);
            Box target = new Box(bounds);
            collision[i] = new AxisCase(weapon.axis(i % 3), target.center().subtract(weapon.center()), weapon, target,
                    weapon.vertices(), target.vertices(), bounds);
        }
        MethodHandle originalSat = MethodHandles.privateLookupIn(OBBCollider.class, MethodHandles.lookup())
                .findStatic(OBBCollider.class, "checkSeparateAxisOverlap", MethodType.methodType(boolean.class,
                        Vec3.class, Vec3.class, OBBCollider.class, OBBCollider.class));

        System.out.println("kernel,variant,median_ns_per_op,median_bytes_per_op");
        compare("joint_binding", "epic_fight", allocation,
                i -> transforms[i].getAnimationBoundMatrix(joints[i], parents[i]).m30,
                i -> AnimationMath.bind(transforms[i], joints[i], parents[i]).m30);
        compare("obb_projection", "epic_fight", allocation, i -> {
            AxisCase input = collision[i];
            return (boolean) originalSat.invokeExact(input.axis, input.offset, (OBBCollider) input.weapon, (OBBCollider) input.target) ? 1 : 0;
        }, i -> {
            AxisCase input = collision[i];
            return BoxProjection.overlaps(input.axis, input.offset, input.vertices, input.opponentVertices) ? 1 : 0;
        });
        compare("box_candidate", "awake_02_cached_box", allocation, i -> {
            AxisCase input = collision[i];
            return input.weapon.overlaps(input.target) ? 1 : 0;
        }, i -> {
            AxisCase input = collision[i];
            return BoxProjection.intersectsCandidate(input.weapon.center(), input.weapon.rotatedAxes(), input.vertices, input.bounds) ? 1 : 0;
        });
        RetainedGeometryBenchmark.run(allocation);
        SpriteUvBenchmark.run(allocation);
    }

    private static void compare(String name, String baseline, ThreadMXBean allocation, Operation before, Operation after) throws Throwable {
        compare(name, baseline, allocation, OPERATIONS, before, after);
    }

    public static void compare(String name, String baseline, ThreadMXBean allocation, int operations,
                               Operation before, Operation after) throws Throwable {
        for (int i = 0; i < 256; i++) {
            if (Double.doubleToLongBits(before.apply(i)) != Double.doubleToLongBits(after.apply(i))) {
                throw new IllegalStateException(name + " output differs on case " + i);
            }
        }
        for (int i = 0; i < 12; i++) {
            run(before, operations);
            run(after, operations);
        }
        Sample[] upstream = new Sample[SAMPLES];
        Sample[] awake = new Sample[SAMPLES];
        for (int i = 0; i < SAMPLES; i++) {
            if ((i & 1) == 0) {
                upstream[i] = measure(before, allocation, operations);
                awake[i] = measure(after, allocation, operations);
            } else {
                awake[i] = measure(after, allocation, operations);
                upstream[i] = measure(before, allocation, operations);
            }
        }
        print(name, baseline, upstream);
        print(name, "awake", awake);
    }

    private static Sample measure(Operation operation, ThreadMXBean allocation, int operations) throws Throwable {
        long thread = Thread.currentThread().getId();
        long bytes = allocation.getThreadAllocatedBytes(thread);
        long time = System.nanoTime();
        run(operation, operations);
        return new Sample((System.nanoTime() - time) / (double) operations,
                (allocation.getThreadAllocatedBytes(thread) - bytes) / (double) operations);
    }

    private static void run(Operation operation, int operations) throws Throwable {
        double checksum = 0;
        for (int i = 0; i < operations; i++) checksum += operation.apply(i & 255);
        result = checksum;
    }

    private static void print(String name, String variant, Sample[] samples) {
        double time = Arrays.stream(samples).mapToDouble(Sample::ns).sorted().toArray()[SAMPLES / 2];
        double bytes = Arrays.stream(samples).mapToDouble(Sample::bytes).sorted().toArray()[SAMPLES / 2];
        System.out.printf("%s,%s,%.2f,%.2f%n", name, variant, time, bytes);
    }

    public interface Operation { double apply(int i) throws Throwable; }
    private record Sample(double ns, double bytes) {}
    private record AxisCase(Vec3 axis, Vec3 offset, Box weapon, Box target,
                            Vec3[] vertices, Vec3[] opponentVertices, AABB bounds) {}

    private static final class Box extends OBBCollider {
        Box() { super(0.8, 2, 0.4, 0, 0, 0); }
        Box(AABB bounds) { super(bounds); }
        Vec3 center() { return worldCenter; }
        Vec3 axis(int i) { return rotatedNormals[i]; }
        Vec3[] rotatedAxes() { return rotatedNormals; }
        Vec3[] vertices() { return rotatedVertices; }

        boolean overlaps(Box target) {
            Vec3 offset = target.worldCenter.subtract(worldCenter);
            for (Vec3 axis : rotatedNormals) if (!BoxProjection.overlaps(axis, offset, rotatedVertices, target.rotatedVertices)) return false;
            for (Vec3 axis : target.rotatedNormals) if (!BoxProjection.overlaps(axis, offset, rotatedVertices, target.rotatedVertices)) return false;
            return true;
        }
    }
}
