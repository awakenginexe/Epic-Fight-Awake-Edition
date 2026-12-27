// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.google.common.collect.ImmutableList;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.ToIntFunction;

/**
 * Caches {@code ArmorRebaker.shapeOf} results only for structurally immutable vanilla
 * {@link HumanoidModel} instances whose parts have empty child maps and immutable cube lists.
 */
public final class ArmorShapeCache {
    private static final WeakHashMap<Model, Integer> CACHE = new WeakHashMap<>();
    private static final MethodHandle CUBES_GETTER = bindPartField("cubes", "f_104212_");
    private static final MethodHandle CHILDREN_GETTER = bindPartField("children", "f_104213_");

    static {
        ClientLifecycle.onDisconnectOrUnload(ArmorShapeCache::clear);
    }

    private ArmorShapeCache() {}

    public static void clear() {
        CACHE.clear();
    }

    public static boolean isCacheableStaticHumanoid(Model armorModel) {
        if (CUBES_GETTER == null || CHILDREN_GETTER == null
                || armorModel == null || armorModel.getClass() != HumanoidModel.class) {
            return false;
        }
        HumanoidModel<?> humanoid = (HumanoidModel<?>) armorModel;
        return isStaticPart(humanoid.head)
                && isStaticPart(humanoid.hat)
                && isStaticPart(humanoid.body)
                && isStaticPart(humanoid.rightArm)
                && isStaticPart(humanoid.leftArm)
                && isStaticPart(humanoid.rightLeg)
                && isStaticPart(humanoid.leftLeg);
    }

    public static Integer getCached(Model armorModel) {
        return isCacheableStaticHumanoid(armorModel) ? CACHE.get(armorModel) : null;
    }

    public static void putCached(Model armorModel, int shape) {
        if (isCacheableStaticHumanoid(armorModel)) {
            CACHE.put(armorModel, shape);
        }
    }

    public static int shapeOf(Model armorModel, ToIntFunction<Model> compute) {
        if (!(armorModel instanceof HumanoidModel<?>)) {
            return 0;
        }
        if (isCacheableStaticHumanoid(armorModel)) {
            Integer cached = CACHE.get(armorModel);
            if (cached != null) {
                return cached;
            }
            int computed = compute.applyAsInt(armorModel);
            if (isCacheableStaticHumanoid(armorModel)) {
                CACHE.put(armorModel, computed);
            }
            return computed;
        }
        return compute.applyAsInt(armorModel);
    }

    private static boolean isStaticPart(ModelPart part) {
        if (part == null) {
            return true;
        }
        try {
            Object rawChildren = CHILDREN_GETTER.invokeExact(part);
            if (!(rawChildren instanceof Map<?, ?> children) || !children.isEmpty()) {
                return false;
            }
            Object rawCubes = CUBES_GETTER.invokeExact(part);
            if (!(rawCubes instanceof List<?> cubes)) {
                return false;
            }
            return cubes == Collections.emptyList()
                    || cubes instanceof ImmutableList<?>
                    || cubes.getClass().getName().startsWith("java.util.ImmutableCollections$");
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private static MethodHandle bindPartField(String name, String srgName) {
        Field field = TickGuards.findField(ModelPart.class, name, srgName);
        return TickGuards.unreflectGetterExact(field, MethodType.methodType(Object.class, ModelPart.class));
    }
}
