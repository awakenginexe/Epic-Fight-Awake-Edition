// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fml.ModList;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Reorders Not Enough Animations 1.12.7's {@code FreezingAnimation.isValid} on the render thread
 * so the cheap deflated bounding-box block scan runs before {@code LivingEntity.canFreeze()}
 * (which queries four armor slots and Curios inventory).
 */
public final class FreezingAnimationOrder {
    private static final String NEA_MOD_ID = "notenoughanimations";
    private static final String NEA_VERSION = "1.12.7";
    private static final String CURIOS_MOD_ID = "curios";
    private static final String CURIOS_VERSION = "5.14.1";
    static final String CURIOS_LIVING_MIXIN = "top.theillusivec4.curios.mixin.core.MixinLivingEntity";
    private static final String ANIMATION_CLASS =
            "dev.tr7zw.notenoughanimations.animations.fullbody.FreezingAnimation";
    private static final String GENERAL_UTIL_CLASS =
            "dev.tr7zw.transition.mc.GeneralUtil";
    static final Set<String> CAN_FREEZE_NAMES = Set.of("canFreeze", "m_142079_");
    static final double DEFLATE_EPSILON = 1.0E-6D;

    private static boolean checked;
    private static State state;

    private FreezingAnimationOrder() {}

    @FunctionalInterface
    interface ChunkLoadedCheck {
        boolean hasChunksAt(int minX, int minY, int minZ, int maxX, int maxY, int maxZ);
    }

    @FunctionalInterface
    interface FreezingBlockAt {
        boolean isFreezingBlock(int x, int y, int z);
    }

    /**
     * Returns {@code Boolean.TRUE}/{@code Boolean.FALSE} when verified, or {@code null} to fall through
     * to Not Enough Animations' original {@code isValid}.
     */
    public static Boolean isValid(AbstractClientPlayer entity) {
        if (!checked) {
            checked = true;
            state = verify();
        }
        State current = state;
        if (current == null || entity == null) return null;
        Level level;
        try {
            level = (Level) current.getWorld.invokeExact();
        } catch (RuntimeException | Error propagate) {
            throw propagate;
        } catch (Throwable unavailable) {
            state = null;
            AwakeConfig.LOGGER.warn("Disabling FreezingAnimation order guard after unexpected failure", unavailable);
            return null;
        }
        if (level == null) return Boolean.FALSE;
        AABB bb = entity.getBoundingBox();
        if (bb == null) return null;
        if (!hasFreezingBlock(level, bb, current.cursor)) return Boolean.FALSE;
        return Boolean.valueOf(entity.canFreeze());
    }

    static boolean hasFreezingBlock(Level level, AABB bb, BlockPos.MutableBlockPos cursor) {
        double d0 = bb.minX + DEFLATE_EPSILON;
        double d1 = bb.minY + DEFLATE_EPSILON;
        double d2 = bb.minZ + DEFLATE_EPSILON;
        double d3 = bb.maxX - DEFLATE_EPSILON;
        double d4 = bb.maxY - DEFLATE_EPSILON;
        double d5 = bb.maxZ - DEFLATE_EPSILON;
        int minX = Mth.floor(Math.min(d0, d3));
        int minY = Mth.floor(Math.min(d1, d4));
        int minZ = Mth.floor(Math.min(d2, d5));
        int maxX = Mth.floor(Math.max(d0, d3));
        int maxY = Mth.floor(Math.max(d1, d4));
        int maxZ = Mth.floor(Math.max(d2, d5));
        if (!level.hasChunksAt(minX, minY, minZ, maxX, maxY, maxZ)) return false;
        for (int z = minZ; z <= maxZ; z++) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    cursor.set(x, y, z);
                    BlockState blockState = level.getBlockState(cursor);
                    if (blockState.is(Blocks.POWDER_SNOW) || blockState.is(Blocks.POWDER_SNOW_CAULDRON)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static boolean evaluate(AABB bb, boolean worldPresent, ChunkLoadedCheck chunksLoaded,
                            FreezingBlockAt freezingBlock, BooleanSupplier canFreeze) {
        if (!worldPresent || bb == null) return false;
        double d0 = bb.minX + DEFLATE_EPSILON;
        double d1 = bb.minY + DEFLATE_EPSILON;
        double d2 = bb.minZ + DEFLATE_EPSILON;
        double d3 = bb.maxX - DEFLATE_EPSILON;
        double d4 = bb.maxY - DEFLATE_EPSILON;
        double d5 = bb.maxZ - DEFLATE_EPSILON;
        int minX = Mth.floor(Math.min(d0, d3));
        int minY = Mth.floor(Math.min(d1, d4));
        int minZ = Mth.floor(Math.min(d2, d5));
        int maxX = Mth.floor(Math.max(d0, d3));
        int maxY = Mth.floor(Math.max(d1, d4));
        int maxZ = Mth.floor(Math.max(d2, d5));
        if (!chunksLoaded.hasChunksAt(minX, minY, minZ, maxX, maxY, maxZ)) return false;
        for (int z = minZ; z <= maxZ; z++) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    if (freezingBlock.isFreezingBlock(x, y, z)) {
                        return canFreeze.getAsBoolean();
                    }
                }
            }
        }
        return false;
    }

    private static State verify() {
        try {
            ModList mods = ModList.get();
            if (!CompatGuards.version(mods, NEA_MOD_ID, NEA_VERSION)) return null;
            ClassLoader loader = FreezingAnimationOrder.class.getClassLoader();
            Class<?> animation = Class.forName(ANIMATION_CLASS, false, loader);
            Class<?> generalUtil = Class.forName(GENERAL_UTIL_CLASS, false, loader);
            if (!StockRenderTypes.stockHooks(animation) || !StockRenderTypes.stockHooks(generalUtil)) {
                return null;
            }
            if (findCanFreeze(AbstractClientPlayer.class, false).getDeclaringClass() != LivingEntity.class) {
                return null;
            }
            if (findCanFreeze(LivingEntity.class, true).getDeclaredAnnotation(MixinMerged.class) != null
                    || findCanFreeze(Entity.class, true).getDeclaredAnnotation(MixinMerged.class) != null) {
                return null;
            }
            boolean curios5141 = CompatGuards.version(mods, CURIOS_MOD_ID, CURIOS_VERSION);
            ClassLoader entityLoader = LivingEntity.class.getClassLoader();
            if (!verifyCanFreezeHooks(
                    StockRenderTypes.foreignHooks(LivingEntity.class),
                    StockRenderTypes.foreignHooks(Entity.class),
                    curios5141,
                    hook -> CompatGuards.mixinTargetsMethod(entityLoader, hook, CAN_FREEZE_NAMES))) {
                return null;
            }
            MethodHandle getWorld = MethodHandles.publicLookup()
                    .findStatic(generalUtil, "getWorld", MethodType.methodType(Level.class));
            AwakeConfig.LOGGER.info("Verified Not Enough Animations freeze check ordering");
            return new State(getWorld, new BlockPos.MutableBlockPos());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    static boolean verifyCanFreezeHooks(Set<String> livingHooks, Set<String> entityHooks,
                                        boolean curios5141, Function<String, Boolean> targetsCanFreeze) {
        if (livingHooks == null || entityHooks == null) return false;
        for (String hook : livingHooks) {
            if (CURIOS_LIVING_MIXIN.equals(hook)) {
                if (!curios5141) return false;
                continue;
            }
            Boolean hits = targetsCanFreeze.apply(hook);
            if (hits == null || hits) return false;
        }
        for (String hook : entityHooks) {
            Boolean hits = targetsCanFreeze.apply(hook);
            if (hits == null || hits) return false;
        }
        return true;
    }

    private static Method findCanFreeze(Class<?> owner, boolean declared) throws NoSuchMethodException {
        try {
            return declared ? owner.getDeclaredMethod("canFreeze") : owner.getMethod("canFreeze");
        } catch (NoSuchMethodException srg) {
            return declared ? owner.getDeclaredMethod("m_142079_") : owner.getMethod("m_142079_");
        }
    }

    private record State(MethodHandle getWorld, BlockPos.MutableBlockPos cursor) {}
}
