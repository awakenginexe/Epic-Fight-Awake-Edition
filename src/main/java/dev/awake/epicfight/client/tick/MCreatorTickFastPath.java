// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModList;

import java.util.function.Predicate;

/**
 * Client-only fast paths for MCreator GeckoLib {@code ItemAnimationFactory.animatedItems}
 * (The Ink Arena 1.3.1 & Mofu's Broken Constellation / mofus_better_end_ 1.0.0) and
 * {@code AsteroidElytraeffectProcedure.onPlayerTick}.
 * Never calls {@link ItemStack#getOrCreateTag()} on live stacks: tagless stacks stay tagless.
 */
public final class MCreatorTickFastPath {
    private static volatile int inkArenaVersionState;
    private static volatile int mofuVersionState;
    private static volatile int geoState;
    private static volatile Class<?> geoItemClass;

    private MCreatorTickFastPath() {}

    public static boolean isInkArenaCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("theinkarena", "1.3.1");
        }
        int state = inkArenaVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("theinkarena", "1.3.1");
        if (ModList.get() != null) inkArenaVersionState = ok ? 1 : -1;
        return ok;
    }

    public static boolean isMofuCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("mofus_better_end_", "1.0.0", "0.9.0");
        }
        int state = mofuVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("mofus_better_end_", "1.0.0", "0.9.0");
        if (ModList.get() != null) mofuVersionState = ok ? 1 : -1;
        return ok;
    }

    private static Class<?> resolveGeoItemClass() {
        int state = geoState;
        if (state == -1) return null;
        if (state == 1) return geoItemClass;
        Class<?> cls = TickGuards.loadClass("software.bernie.geckolib.animatable.GeoItem");
        geoItemClass = cls;
        geoState = cls != null ? 1 : -1;
        return cls;
    }

    public static boolean shouldSkipInkArenaAnimatedItems(TickEvent.PlayerTickEvent event) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_MCREATOR_BOSSES)) return false;
        if (!isInkArenaCompatible()) return false;
        return shouldSkipAnimatedItems(event);
    }

    public static boolean shouldSkipMofuAnimatedItems(TickEvent.PlayerTickEvent event) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_MCREATOR_BOSSES)) return false;
        if (!isMofuCompatible()) return false;
        return shouldSkipAnimatedItems(event);
    }

    private static boolean shouldSkipAnimatedItems(TickEvent.PlayerTickEvent event) {
        if (event == null || event.player == null || !TickGuards.isClientRenderThread(event.player)) {
            return false;
        }
        Class<?> geo = resolveGeoItemClass();
        if (geo == null) return false;
        return shouldSkipAnimatedItems(
                event.phase,
                true,
                event.player.getMainHandItem(),
                event.player.getOffhandItem(),
                geo::isInstance
        );
    }

    /**
     * Pure testable decision kernel.
     * Returns true iff the listener is guaranteed to be a no-op on this client tick.
     * Never mutates {@code mainHand} or {@code offHand} (checks {@link ItemStack#hasTag()} before reading NBT).
     */
    public static boolean shouldSkipAnimatedItems(TickEvent.Phase phase, boolean clientRenderThread,
                                                  ItemStack mainHand, ItemStack offHand,
                                                  Predicate<Item> isGeoItem) {
        if (!clientRenderThread || isGeoItem == null) return false;
        if (phase != TickEvent.Phase.START) return true;
        return !hasPendingGeckoAnim(mainHand, isGeoItem) && !hasPendingGeckoAnim(offHand, isGeoItem);
    }

    public static boolean hasPendingGeckoAnim(ItemStack stack, Predicate<Item> isGeoItem) {
        if (stack == null || stack.isEmpty()) return false;
        if (!isGeoItem.test(stack.getItem())) return false;
        if (!stack.hasTag()) return false;
        CompoundTag tag = stack.getTag();
        return tag != null && !tag.getString("geckoAnim").isEmpty();
    }

    /** Headless-testable stack view verifying tagless stacks are never mutated via getOrCreateTag(). */
    public interface StackView {
        boolean isEmpty();
        boolean isGeoItem();
        boolean hasTag();
        CompoundTag getTag();
    }

    public static boolean shouldSkipAnimatedItems(TickEvent.Phase phase, boolean clientRenderThread,
                                                  StackView mainHand, StackView offHand) {
        if (!clientRenderThread) return false;
        if (phase != TickEvent.Phase.START) return true;
        return !hasPendingGeckoAnim(mainHand) && !hasPendingGeckoAnim(offHand);
    }

    public static boolean hasPendingGeckoAnim(StackView stack) {
        if (stack == null || stack.isEmpty() || !stack.isGeoItem() || !stack.hasTag()) return false;
        CompoundTag tag = stack.getTag();
        return tag != null && !tag.getString("geckoAnim").isEmpty();
    }

    /**
     * {@code AsteroidElytraeffectProcedure.execute} only applies {@code SPACE_SICKNESS} when {@code !level.isClientSide()}.
     */
    public static boolean shouldSkipMofuAsteroidTick(TickEvent.PlayerTickEvent event) {
        return AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_MCREATOR_BOSSES)
                && isMofuCompatible()
                && event != null
                && event.player != null
                && TickGuards.isClientRenderThread(event.player);
    }

    static void resetForTest() {
        inkArenaVersionState = 0;
        mofuVersionState = 0;
        geoState = 0;
        geoItemClass = null;
    }
}
