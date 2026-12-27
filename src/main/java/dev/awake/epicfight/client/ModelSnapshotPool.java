// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import yesman.epicfight.api.client.model.rebake.ModelSnapshot;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Map;

/** Render-thread pool storing {@code ModelSnapshot} state in flat primitive arrays. */
public final class ModelSnapshotPool {
    private static final int MAX_POOLED = 16;
    private static final ModelSnapshot[] POOL = new ModelSnapshot[MAX_POOLED];
    private static int poolSize;

    public interface Access {
        Data awake$data();
        void awake$setData(Data data);
        boolean awake$isInPool();
        void awake$setInPool(boolean inPool);
    }

    static {
        ClientLifecycle.onDisconnectOrUnload(ModelSnapshotPool::clear);
    }

    private static final MethodHandle PART_CHILDREN = bindChildrenGetter();

    private static final class Support {
        static final boolean STOCK = PART_CHILDREN != null && StockRenderTypes.stockHooks(ModelSnapshot.class);
    }

    private static MethodHandle bindChildrenGetter() {
        Field field = null;
        try {
            field = ModelPart.class.getDeclaredField("children");
            if (!field.trySetAccessible()) field = null;
        } catch (NoSuchFieldException | RuntimeException ignored) {
            try {
                field = ObfuscationReflectionHelper.findField(ModelPart.class, "f_104213_");
            } catch (RuntimeException unavailable) {
                return null;
            }
        }
        if (field == null) return null;
        try {
            return MethodHandles.lookup().unreflectGetter(field)
                    .asType(MethodType.methodType(Map.class, ModelPart.class));
        } catch (IllegalAccessException unavailable) {
            return null;
        }
    }

    private ModelSnapshotPool() {}

    public static boolean supported() {
        return Support.STOCK;
    }

    public static void clear() {
        Arrays.fill(POOL, null);
        poolSize = 0;
    }

    public static ModelSnapshot acquire() {
        if (poolSize == 0) return null;
        ModelSnapshot snapshot = POOL[--poolSize];
        POOL[poolSize] = null;
        if ((Object) snapshot instanceof Access access) {
            access.awake$setInPool(false);
        }
        return snapshot;
    }

    public static void release(ModelSnapshot snapshot) {
        if (!((Object) snapshot instanceof Access access) || access.awake$isInPool()) return;
        Data data = access.awake$data();
        if (data == null) return;
        data.clear();
        if (poolSize < MAX_POOLED) {
            access.awake$setInPool(true);
            POOL[poolSize++] = snapshot;
        }
    }

    public static Data ensureData(Access access) {
        Data data = access.awake$data();
        if (data == null) {
            data = new Data();
            access.awake$setData(data);
        }
        return data;
    }

    public static final class Data {
        private static final int INITIAL_PARTS = 16;
        private ModelPart[] parts = new ModelPart[INITIAL_PARTS];
        private float[] transforms = new float[INITIAL_PARTS * 9];
        private boolean[] flags = new boolean[INITIAL_PARTS * 2];
        private int count;
        private boolean active;

        private HumanoidModel<?> humanoid;
        private boolean young;
        private boolean crouching;
        private boolean riding;
        private float attackTime;
        private HumanoidModel.ArmPose leftArmPose;
        private HumanoidModel.ArmPose rightArmPose;

        public boolean isActive() {
            return active;
        }

        public boolean capture(HumanoidModel<?> model) {
            count = 0;
            humanoid = model;
            young = model.young;
            crouching = model.crouching;
            riding = model.riding;
            attackTime = model.attackTime;
            leftArmPose = model.leftArmPose;
            rightArmPose = model.rightArmPose;

            record(model.head);
            record(model.hat);
            record(model.body);
            record(model.rightArm);
            record(model.leftArm);
            record(model.rightLeg);
            record(model.leftLeg);

            if (count == 0) {
                clear();
                return false;
            }
            active = true;
            return true;
        }

        private void record(ModelPart part) {
            if (part == null) return;
            ensureCapacity(count + 1);
            int idx = count++;
            parts[idx] = part;
            int t = idx * 9;
            transforms[t] = part.x;
            transforms[t + 1] = part.y;
            transforms[t + 2] = part.z;
            transforms[t + 3] = part.xRot;
            transforms[t + 4] = part.yRot;
            transforms[t + 5] = part.zRot;
            transforms[t + 6] = part.xScale;
            transforms[t + 7] = part.yScale;
            transforms[t + 8] = part.zScale;
            int f = idx * 2;
            flags[f] = part.visible;
            flags[f + 1] = part.skipDraw;

            if (PART_CHILDREN != null) {
                try {
                    @SuppressWarnings("unchecked")
                    Map<String, ModelPart> children = (Map<String, ModelPart>) PART_CHILDREN.invokeExact(part);
                    if (children != null && !children.isEmpty()) {
                        for (ModelPart child : children.values()) {
                            record(child);
                        }
                    }
                } catch (Throwable unavailable) {
                    throw new IllegalStateException("Failed to read ModelPart.children", unavailable);
                }
            }
        }

        public void restore() {
            if (humanoid != null) {
                humanoid.young = young;
                humanoid.crouching = crouching;
                humanoid.riding = riding;
                humanoid.attackTime = attackTime;
                humanoid.leftArmPose = leftArmPose;
                humanoid.rightArmPose = rightArmPose;
            }
            for (int i = 0; i < count; i++) {
                ModelPart part = parts[i];
                int t = i * 9;
                part.x = transforms[t];
                part.y = transforms[t + 1];
                part.z = transforms[t + 2];
                part.xRot = transforms[t + 3];
                part.yRot = transforms[t + 4];
                part.zRot = transforms[t + 5];
                part.xScale = transforms[t + 6];
                part.yScale = transforms[t + 7];
                part.zScale = transforms[t + 8];
                int f = i * 2;
                part.visible = flags[f];
                part.skipDraw = flags[f + 1];
            }
        }

        public void clear() {
            if (count > 0) {
                Arrays.fill(parts, 0, count, null);
                count = 0;
            }
            humanoid = null;
            leftArmPose = null;
            rightArmPose = null;
            active = false;
        }

        private void ensureCapacity(int needed) {
            if (needed <= parts.length) return;
            int cap = Math.max(needed, parts.length * 2);
            parts = Arrays.copyOf(parts, cap);
            transforms = Arrays.copyOf(transforms, cap * 9);
            flags = Arrays.copyOf(flags, cap * 2);
        }
    }
}
