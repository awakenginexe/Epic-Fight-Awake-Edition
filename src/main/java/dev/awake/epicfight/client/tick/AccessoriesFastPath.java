// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.fml.ModList;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Client-only fast paths for Accessories 1.0.0-beta49+1.20.1:
 * validIndex bounds check and client enchantment level scanning across equipped accessories.
 */
public final class AccessoriesFastPath {
    private static final Set<String> VERIFIED_ENCHANTMENT_HELPER_MIXINS = Set.of(
            "io.wispforest.accessories.mixin.EnchantmentHelperMixin",
            "jp.aquafactory.apprenticecodex.mixin.EnchantmentHelperMixin",
            "dev.arcane.atelier.mixin.EnchantmentHelperMixin",
            "net.lixir.vminus.mixins.enchantments.functions.EnchantmentHelperMixin"
    );

    private static final Set<String> ACCESSORIES_ENCHANTMENT_MIXIN = Set.of(
            "io.wispforest.accessories.mixin.EnchantmentHelperMixin"
    );

    private static volatile int versionState;
    private static volatile int initState;
    private static volatile int renderInitState;
    private static volatile int enchantCompatState;
    private static volatile Handles handles;
    private static volatile RenderHandles renderHandles;
    private static volatile Class<?> accessoryNestClass;

    private record Handles(
            MethodHandle capabilityGet,
            MethodHandle capabilityGetContainers,
            MethodHandle containerGetAccessories,
            MethodHandle apiGetAccessory
    ) {}

    private record RenderHandles(
            MethodHandle containerGetCosmetics,
            Class<?> screenClass,
            MethodHandle isRenderingUi,
            MethodHandle collectPositions,
            Map<?, ?> notVeryNicePositions
    ) {}

    private AccessoriesFastPath() {}

    public static boolean isVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("accessories",
                    "1.0.0-beta49+1.20.1", "1.0.0-beta.49+1.20.1", "1.0.0-beta49", "1.0.0-beta.49");
        }
        int state = versionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("accessories",
                "1.0.0-beta49+1.20.1", "1.0.0-beta.49+1.20.1", "1.0.0-beta49", "1.0.0-beta.49");
        if (ModList.get() != null) {
            versionState = ok ? 1 : -1;
        }
        return ok;
    }

    private static boolean ensureBound() {
        int state = initState;
        if (state != 0) return state == 1;
        boolean ok = bindReflectiveHandles();
        initState = ok ? 1 : -1;
        return ok;
    }

    private static boolean bindReflectiveHandles() {
        if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isVersionCompatible()) return false;
        Class<?> capClass = TickGuards.loadClass("io.wispforest.accessories.api.AccessoriesCapability");
        Class<?> containerClass = TickGuards.loadClass("io.wispforest.accessories.api.AccessoriesContainer");
        Class<?> apiClass = TickGuards.loadClass("io.wispforest.accessories.api.AccessoriesAPI");
        Class<?> eventHandlerClass = TickGuards.loadClass("io.wispforest.accessories.impl.AccessoriesEventHandler");
        Class<?> capImplClass = TickGuards.loadClass("io.wispforest.accessories.impl.AccessoriesCapabilityImpl");
        Class<?> containerImplClass = TickGuards.loadClass("io.wispforest.accessories.impl.AccessoriesContainerImpl");
        Class<?> nestClass = TickGuards.loadClass("io.wispforest.accessories.api.AccessoryNest");
        if (capClass == null || containerClass == null || apiClass == null
                || eventHandlerClass == null || capImplClass == null
                || containerImplClass == null || nestClass == null) {
            return false;
        }
        if (!TickGuards.foreignHooksAllowed(eventHandlerClass, Set.of())
                || !TickGuards.foreignHooksAllowed(capImplClass, Set.of())
                || !TickGuards.foreignHooksAllowed(containerImplClass, Set.of())) {
            return false;
        }
        Method mCapGet = TickGuards.findMethod(capClass, new Class<?>[]{LivingEntity.class}, "get");
        Method mGetContainers = TickGuards.findMethod(capClass, new Class<?>[0], "getContainers");
        Method mGetAccessories = TickGuards.findMethod(containerClass, new Class<?>[0], "getAccessories");
        Method mGetAccessory = TickGuards.findMethod(apiClass, new Class<?>[]{ItemStack.class}, "getAccessory");

        MethodHandle mhCapGet = TickGuards.unreflectExact(mCapGet,
                MethodType.methodType(Object.class, LivingEntity.class));
        MethodHandle mhGetContainers = TickGuards.unreflectExact(mGetContainers,
                MethodType.methodType(Object.class, Object.class));
        MethodHandle mhGetAccessories = TickGuards.unreflectExact(mGetAccessories,
                MethodType.methodType(Object.class, Object.class));
        MethodHandle mhGetAccessory = TickGuards.unreflectExact(mGetAccessory,
                MethodType.methodType(Object.class, ItemStack.class));
        if (mhCapGet == null || mhGetContainers == null || mhGetAccessories == null
                || mhGetAccessory == null) {
            return false;
        }
        handles = new Handles(mhCapGet, mhGetContainers, mhGetAccessories, mhGetAccessory);
        accessoryNestClass = nestClass;
        return true;
    }

    private static boolean ensureRenderLayerBound() {
        int state = renderInitState;
        if (state != 0) return state == 1;
        boolean ok = bindRenderLayerHandles();
        renderInitState = ok ? 1 : -1;
        return ok;
    }

    private static boolean bindRenderLayerHandles() {
        if (!ensureBound()) return false;
        Class<?> containerClass = TickGuards.loadClass("io.wispforest.accessories.api.AccessoriesContainer");
        Class<?> renderLayerClass = TickGuards.loadClass("io.wispforest.accessories.client.AccessoriesRenderLayer");
        Class<?> screenClass = TickGuards.loadClass("io.wispforest.accessories.client.gui.AccessoriesScreen");
        if (containerClass == null || renderLayerClass == null || screenClass == null) return false;
        if (!TickGuards.foreignHooksAllowed(renderLayerClass, Set.of())
                || !TickGuards.foreignHooksAllowed(screenClass, Set.of())) {
            return false;
        }
        Method mGetCosmetics = TickGuards.findMethod(containerClass, new Class<?>[0], "getCosmeticAccessories");
        Field fRenderingUi = TickGuards.findField(screenClass, "IS_RENDERING_UI_ENTITY");
        Field fCollectPositions = TickGuards.findField(screenClass, "COLLECT_ACCESSORY_POSITIONS");
        Field fPositions = TickGuards.findField(screenClass, "NOT_VERY_NICE_POSITIONS");
        MethodHandle mhGetCosmetics = TickGuards.unreflectExact(mGetCosmetics,
                MethodType.methodType(Object.class, Object.class));
        MethodHandle mhRenderingUi = TickGuards.unreflectGetterExact(fRenderingUi,
                MethodType.methodType(boolean.class));
        MethodHandle mhCollectPositions = TickGuards.unreflectGetterExact(fCollectPositions,
                MethodType.methodType(boolean.class));
        MethodHandle mhPositions = TickGuards.unreflectGetterExact(fPositions,
                MethodType.methodType(Object.class));
        if (mhGetCosmetics == null || mhRenderingUi == null || mhCollectPositions == null || mhPositions == null) {
            return false;
        }
        try {
            Object rawPositions = mhPositions.invokeExact();
            if (!(rawPositions instanceof Map<?, ?> positionsMap)) return false;
            renderHandles = new RenderHandles(mhGetCosmetics, screenClass, mhRenderingUi, mhCollectPositions, positionsMap);
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    public static boolean isClientAccessoriesEmpty(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_ACCESSORIES)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureBound()) {
            return false;
        }
        Handles h = handles;
        if (h == null) return false;
        try {
            Object capability = h.capabilityGet().invokeExact(entity);
            if (capability == null) return true;
            Object rawMap = h.capabilityGetContainers().invokeExact(capability);
            if (!(rawMap instanceof Map<?, ?> containers)) return false;
            for (Object containerObj : containers.values()) {
                if (containerObj == null) continue;
                Object rawAccessories = h.containerGetAccessories().invokeExact(containerObj);
                if (!(rawAccessories instanceof Container accessories)) return false;
                for (int i = 0, size = accessories.getContainerSize(); i < size; i++) {
                    if (!accessories.getItem(i).isEmpty()) return false;
                }
            }
            return true;
        } catch (Throwable error) {
            return false;
        }
    }

    public static boolean canSkipEmptyRenderLayer(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_ACCESSORIES)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureRenderLayerBound()) {
            return false;
        }
        Handles h = handles;
        RenderHandles rh = renderHandles;
        if (h == null || rh == null) return false;
        try {
            if (rh.screenClass().isInstance(Minecraft.getInstance().screen)
                    || (boolean) rh.isRenderingUi().invokeExact()
                    || (boolean) rh.collectPositions().invokeExact()
                    || !rh.notVeryNicePositions().isEmpty()) {
                return false;
            }
            Object capability = h.capabilityGet().invokeExact(entity);
            if (capability == null) return true;
            Object rawMap = h.capabilityGetContainers().invokeExact(capability);
            if (!(rawMap instanceof Map<?, ?> containers)) return false;
            for (Object containerObj : containers.values()) {
                if (containerObj == null) continue;
                Object rawAccessories = h.containerGetAccessories().invokeExact(containerObj);
                Object rawCosmetics = rh.containerGetCosmetics().invokeExact(containerObj);
                if (!(rawAccessories instanceof Container accessories)
                        || !(rawCosmetics instanceof Container cosmetics)) {
                    return false;
                }
                for (int i = 0, size = accessories.getContainerSize(); i < size; i++) {
                    if (!accessories.getItem(i).isEmpty()) return false;
                }
                for (int i = 0, size = cosmetics.getContainerSize(); i < size; i++) {
                    if (!cosmetics.getItem(i).isEmpty()) return false;
                }
            }
            return true;
        } catch (Throwable error) {
            renderInitState = -1;
            renderHandles = null;
            return false;
        }
    }

    static <S> boolean isAllEmptyForRenderLayer(boolean accessoriesScreenOpen,
                                                boolean renderingUi,
                                                boolean collectingPositions,
                                                boolean positionsMapEmpty,
                                                Iterable<? extends List<S>> accessoriesAndCosmetics,
                                                Predicate<S> isEmpty) {
        if (accessoriesScreenOpen || renderingUi || collectingPositions || !positionsMapEmpty) {
            return false;
        }
        if (accessoriesAndCosmetics == null) return true;
        for (List<S> container : accessoriesAndCosmetics) {
            if (container == null) return false;
            for (int i = 0, size = container.size(); i < size; i++) {
                S stack = container.get(i);
                if (stack != null && !isEmpty.test(stack)) return false;
            }
        }
        return true;
    }

    public static boolean containerFastPathReady() {
        return AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_ACCESSORIES) && isVersionCompatible();
    }

    public static boolean enchantmentFastPathReady() {
        if (!ensureBound()) return false;
        int state = enchantCompatState;
        if (state == 0) {
            boolean ok = TickGuards.foreignHooksAllowed(EnchantmentHelper.class, VERIFIED_ENCHANTMENT_HELPER_MIXINS)
                    && TickGuards.methodNotHookedByForeign(EnchantmentHelper.class, ACCESSORIES_ENCHANTMENT_MIXIN,
                            "getEnchantmentLevel", "m_44836_");
            state = ok ? 1 : -1;
            enchantCompatState = state;
        }
        return state == 1;
    }

    /**
     * Computes max enchantment level across vanilla slot items + non-empty Accessories stacks without allocating
     * {@code ArrayList}, {@code Pair}, {@code SlotEntryReference}, or {@code Stream}.
     * Returns {@code -1} if an {@code AccessoryNest} is encountered or reflection fails, signalling caller fallback.
     */
    public static int computeClientEnchantmentLevel(Enchantment enchantment, LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_ACCESSORIES)) return -1;
        if (enchantment == null || entity == null || !TickGuards.isClientRenderThread(entity)
                || !enchantmentFastPathReady()) {
            return -1;
        }
        Handles h = handles;
        Class<?> nestClass = accessoryNestClass;
        if (h == null || nestClass == null) return -1;

        int maxLevel = 0;
        Map<?, ItemStack> slotMap = enchantment.getSlotItems(entity);
        if (slotMap != null) {
            for (ItemStack stack : slotMap.values()) {
                int level = EnchantmentHelper.getItemEnchantmentLevel(enchantment, stack);
                if (level > maxLevel) maxLevel = level;
            }
        }
        try {
            Object capability = h.capabilityGet().invokeExact(entity);
            if (capability == null) return maxLevel;
            Object rawMap = h.capabilityGetContainers().invokeExact(capability);
            if (!(rawMap instanceof Map<?, ?> containers)) return -1;
            for (Object containerObj : containers.values()) {
                if (containerObj == null) continue;
                Object rawAccessories = h.containerGetAccessories().invokeExact(containerObj);
                if (!(rawAccessories instanceof Container accessories)) return -1;
                int size = accessories.getContainerSize();
                for (int i = 0; i < size; i++) {
                    ItemStack stack = accessories.getItem(i);
                    if (stack.isEmpty()) continue;
                    Object accessory = h.apiGetAccessory().invokeExact(stack);
                    if (accessory != null && nestClass.isInstance(accessory)) {
                        // Fall back to original Accessories recursive AccessoryNest traversal.
                        return -1;
                    }
                    int level = EnchantmentHelper.getItemEnchantmentLevel(enchantment, stack);
                    if (level > maxLevel) maxLevel = level;
                }
            }
            return maxLevel;
        } catch (Throwable error) {
            initState = -1;
            handles = null;
            return -1;
        }
    }

    /** Headless generic enchantment max-level parity kernel (returns -1 to signal AccessoryNest fallback). */
    public static <S> int computeGenericMaxEnchantment(Iterable<S> vanillaSlots,
                                                       Iterable<? extends java.util.List<S>> accessoryContainers,
                                                       java.util.function.Predicate<S> isEmpty,
                                                       java.util.function.Predicate<S> isNest,
                                                       java.util.function.ToIntFunction<S> levelOf) {
        int max = 0;
        if (vanillaSlots != null) {
            for (S stack : vanillaSlots) {
                int lvl = levelOf.applyAsInt(stack);
                if (lvl > max) max = lvl;
            }
        }
        if (accessoryContainers != null) {
            for (java.util.List<S> slots : accessoryContainers) {
                if (slots == null) continue;
                for (int i = 0, size = slots.size(); i < size; i++) {
                    S stack = slots.get(i);
                    if (stack == null || isEmpty.test(stack)) continue;
                    if (isNest.test(stack)) return -1;
                    int lvl = levelOf.applyAsInt(stack);
                    if (lvl > max) max = lvl;
                }
            }
        }
        return max;
    }

    static void resetForTest() {
        versionState = 0;
        initState = 0;
        renderInitState = 0;
        enchantCompatState = 0;
        handles = null;
        renderHandles = null;
        accessoryNestClass = null;
    }
}
