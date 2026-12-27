// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import java.util.List;
import java.util.Set;

/**
 * Client-only empty-rendered fast path for Sophisticated Backpacks 3.26.19.2239's
 * {@code PlayerInventoryProvider.getBackpackFromRendered}.
 */
public final class SophisticatedBackpacksFastPath {
    private static volatile int versionState;
    private static volatile int initState;
    private static volatile Class<?> backpackItemClass;

    private SophisticatedBackpacksFastPath() {}

    public static boolean isVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("sophisticatedbackpacks", "3.26.19.2239");
        }
        int state = versionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("sophisticatedbackpacks", "3.26.19.2239");
        if (ModList.get() != null) versionState = ok ? 1 : -1;
        return ok;
    }

    private static boolean ensureBound() {
        int state = initState;
        if (state != 0) return state == 1;
        boolean ok = bind();
        initState = ok ? 1 : -1;
        return ok;
    }

    private static boolean bind() {
        if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isVersionCompatible()) {
            AwakeConfig.LOGGER.info("Keeping stock Sophisticated Backpacks path: version or handle toggle mismatch");
            return false;
        }
        Class<?> providerClass = TickGuards.loadClass(
                "net.p3pp3rf1y.sophisticatedbackpacks.util.PlayerInventoryProvider");
        Class<?> itemClass = TickGuards.loadClass(
                "net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackItem");
        if (providerClass == null || itemClass == null) {
            AwakeConfig.LOGGER.info("Keeping stock Sophisticated Backpacks path: target classes unavailable");
            return false;
        }
        if (!TickGuards.foreignHooksAllowed(providerClass, Set.of())) {
            AwakeConfig.LOGGER.info("Keeping stock Sophisticated Backpacks path: hooks={}",
                    StockRenderTypes.foreignHooks(providerClass));
            return false;
        }
        backpackItemClass = itemClass;
        AwakeConfig.LOGGER.info("Verified Sophisticated Backpacks empty-rendered fast path");
        return true;
    }

    public static boolean canReturnEmptyRenderedBackpack(List<String> renderedHandlers, Player player) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_ACCESSORIES)
                || !AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) {
            return false;
        }
        if (player == null || renderedHandlers == null || !TickGuards.isClientRenderThread(player) || !ensureBound()) {
            return false;
        }
        Class<?> itemClass = backpackItemClass;
        if (itemClass == null) return false;
        boolean armorChecked = false;
        for (int i = 0, n = renderedHandlers.size(); i < n; i++) {
            String name = renderedHandlers.get(i);
            if ("armor".equals(name)) {
                if (!armorChecked) {
                    armorChecked = true;
                    NonNullList<ItemStack> armor = player.getInventory().armor;
                    for (int slot = 0, size = armor.size(); slot < size; slot++) {
                        ItemStack stack = armor.get(slot);
                        if (!stack.isEmpty() && itemClass.isInstance(stack.getItem())) {
                            return false;
                        }
                    }
                }
            } else if ("accessories".equals(name)) {
                if (!AccessoriesFastPath.isClientAccessoriesEmpty(player)) {
                    return false;
                }
            } else if ("curios".equals(name)) {
                if (!CuriosIcarusFastPath.isClientCuriosEquippedEmpty(player)) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return true;
    }

    static boolean canReturnEmptyRendered(List<String> renderedHandlers,
                                            boolean armorHasBackpack,
                                            boolean accessoriesEmpty,
                                            boolean curiosEmpty) {
        if (renderedHandlers == null) return false;
        for (int i = 0, n = renderedHandlers.size(); i < n; i++) {
            String name = renderedHandlers.get(i);
            if ("armor".equals(name)) {
                if (armorHasBackpack) return false;
            } else if ("accessories".equals(name)) {
                if (!accessoriesEmpty) return false;
            } else if ("curios".equals(name)) {
                if (!curiosEmpty) return false;
            } else {
                return false;
            }
        }
        return true;
    }

    static void resetForTest() {
        versionState = 0;
        initState = 0;
        backpackItemClass = null;
    }
}
