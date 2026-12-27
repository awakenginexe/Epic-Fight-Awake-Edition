// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ClientLifecycle;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.core.NonNullList;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.RegistryObject;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Client-only fast paths for Curios 5.14.1, Icarus 2.14.1, and TravelOptics 6.3.0:
 * - TravelOptics climb pre-check (horizontalCollision, !onGround, SPIDER_ASPECT) before Curios lookup
 * - Curios lazy HashMultimap avoidance in clearCachedSlotModifiers when all handlers have empty cached modifiers
 * - Per-wrapper client wing cache for Icarus with identity/count validation and mutation/sync/disconnect invalidation
 *   (runs inside Icarae's IcarusHelperMixin so Origins wings always take precedence).
 */
public final class CuriosIcarusFastPath {
    private static final String ALLTHELEAKS_CURIOS_MIXIN =
            "dev.uncandango.alltheleaks.mixin.core.main.CuriosEventHandlerMixin";
    private static final AtomicInteger CLIENT_GENERATION = new AtomicInteger(1);

    public static final byte STATE_UNKNOWN = 0;
    public static final byte STATE_EQUIPPED_EMPTY = 1;
    public static final byte STATE_ALL_EMPTY = 2;
    public static final byte STATE_NON_EMPTY = 3;

    private static volatile int curiosVersionState;
    private static volatile int icarusVersionState;
    private static volatile int travelOpticsVersionState;
    private static volatile int kaleidoscopeTavernVersionState;

    private static volatile int curiosInitState;
    private static volatile int icarusInitState;
    private static volatile int travelOpticsInitState;
    private static volatile int kaleidoscopeTavernInitState;

    private static volatile CuriosHandles curiosHandles;
    private static volatile TravelOpticsHandles travelOpticsHandles;
    private static volatile Class<?> wingItemClass;

    private record CuriosHandles(
            MethodHandle curiosGetInventory,
            MethodHandle handlerGetCurios,
            MethodHandle stacksHandlerGetStacks,
            MethodHandle stacksHandlerGetCosmeticStacks,
            MethodHandle stacksHandlerGetSlots,
            MethodHandle stacksHandlerGetCachedModifiers,
            Class<?> dynamicStackHandlerClass,
            MethodHandle wrapperWearerField,
            MethodHandle wrapperCuriosField,
            Class<?> stockStacksHandlerClass
    ) {}

    private record TravelOpticsHandles(MethodHandle spiderAspectRegistryGetter) {}

    static {
        ClientLifecycle.onDisconnectOrUnload(CuriosIcarusFastPath::bumpGeneration);
    }

    private CuriosIcarusFastPath() {}

    /** Duck interface implemented by {@code CurioInventoryWrapper} via {@code CuriosInventoryWrapperMixin}. */
    public interface WingCacheHolder {
        int awake$getWingCacheGen();
        void awake$setWingCacheGen(int gen);
        ItemStack awake$getCachedWing();
        void awake$setCachedWing(ItemStack stack);
        IItemHandler awake$getCachedWingHandler();
        void awake$setCachedWingHandler(IItemHandler handler);
        int awake$getCachedWingSlot();
        void awake$setCachedWingSlot(int slot);
    }

    /** Duck interface for per-wrapper client emptiness state invalidated with {@link #CLIENT_GENERATION}. */
    public interface EmptyCacheHolder {
        int awake$getEmptyCacheGen();
        void awake$setEmptyCacheGen(int gen);
        byte awake$getEmptyState();
        void awake$setEmptyState(byte state);
    }

    /** Testable abstraction of a Curios slot handler for differential tests. */
    public interface CurioSlotHandlerView {
        String id();
        IItemHandler stacks();
        int slots();
        NonNullList<Boolean> renders();
        Collection<?> cachedModifiers();
    }

    public static int generation() {
        return CLIENT_GENERATION.get();
    }

    public static void bumpGeneration() {
        int next = CLIENT_GENERATION.incrementAndGet();
        if (next == 0) CLIENT_GENERATION.compareAndSet(0, 1);
    }

    public static boolean isCuriosVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("curios", "5.14.1");
        }
        int state = curiosVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("curios", "5.14.1");
        if (ModList.get() != null) curiosVersionState = ok ? 1 : -1;
        return ok;
    }

    public static boolean isIcarusVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("icarus", "2.14.1");
        }
        int state = icarusVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("icarus", "2.14.1");
        if (ModList.get() != null) icarusVersionState = ok ? 1 : -1;
        return ok;
    }

    public static boolean isTravelOpticsVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("traveloptics", "6.3.0");
        }
        int state = travelOpticsVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("traveloptics", "6.3.0");
        if (ModList.get() != null) travelOpticsVersionState = ok ? 1 : -1;
        return ok;
    }

    public static boolean isKaleidoscopeTavernVersionCompatible() {
        if (TickGuards.hasTestVersionOverrides()) {
            return TickGuards.modVersionMatches("kaleidoscope_tavern", "1.2.0");
        }
        int state = kaleidoscopeTavernVersionState;
        if (state != 0) return state == 1;
        boolean ok = TickGuards.modVersionMatches("kaleidoscope_tavern", "1.2.0");
        if (ModList.get() != null) kaleidoscopeTavernVersionState = ok ? 1 : -1;
        return ok;
    }

    static Set<String> allowedCuriosEventHandlerHooks() {
        return TickGuards.modVersionMatches("alltheleaks", "1.1.4")
                ? Set.of(ALLTHELEAKS_CURIOS_MIXIN)
                : Set.of();
    }

    private static boolean ensureCuriosBound() {
        int state = curiosInitState;
        if (state != 0) return state == 1;
        boolean ok = bindCuriosHandles();
        curiosInitState = ok ? 1 : -1;
        return ok;
    }

    private static boolean bindCuriosHandles() {
        if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isCuriosVersionCompatible()) return false;
        Class<?> apiClass = TickGuards.loadClass("top.theillusivec4.curios.api.CuriosApi");
        Class<?> itemHandlerClass = TickGuards.loadClass("top.theillusivec4.curios.api.type.capability.ICuriosItemHandler");
        Class<?> stacksHandlerClass = TickGuards.loadClass("top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler");
        Class<?> eventHandlerClass = TickGuards.loadClass("top.theillusivec4.curios.common.event.CuriosEventHandler");
        Class<?> dynHandler = TickGuards.loadClass("top.theillusivec4.curios.common.inventory.DynamicStackHandler");
        Class<?> wrapperClass = TickGuards.loadClass("top.theillusivec4.curios.common.capability.CurioInventoryCapability$CurioInventoryWrapper");
        Class<?> stockStacksHandler = TickGuards.loadClass("top.theillusivec4.curios.common.inventory.CurioStacksHandler");
        if (apiClass == null || itemHandlerClass == null || stacksHandlerClass == null
                || eventHandlerClass == null || dynHandler == null || wrapperClass == null) {
            return false;
        }
        Set<String> allowedEventHooks = allowedCuriosEventHandlerHooks();
        if (!TickGuards.foreignHooksAllowed(eventHandlerClass, allowedEventHooks)
                || !TickGuards.foreignHooksAllowed(wrapperClass, Set.of())) {
            AwakeConfig.LOGGER.info(
                    "Keeping stock Curios/Icarus paths for hooks: eventHandler={}, wrapper={}, allowedEventHooks={}",
                    StockRenderTypes.foreignHooks(eventHandlerClass),
                    StockRenderTypes.foreignHooks(wrapperClass),
                    allowedEventHooks);
            return false;
        }
        Method mGetInv = TickGuards.findMethod(apiClass, new Class<?>[]{LivingEntity.class}, "getCuriosInventory");
        Method mGetCurios = TickGuards.findMethod(itemHandlerClass, new Class<?>[0], "getCurios");
        Method mGetStacks = TickGuards.findMethod(stacksHandlerClass, new Class<?>[0], "getStacks");
        Method mGetCosmeticStacks = TickGuards.findMethod(stacksHandlerClass, new Class<?>[0], "getCosmeticStacks");
        Method mGetSlots = TickGuards.findMethod(stacksHandlerClass, new Class<?>[0], "getSlots");
        Method mGetCachedMods = TickGuards.findMethod(stacksHandlerClass, new Class<?>[0], "getCachedModifiers");
        Field fWearer = TickGuards.findField(wrapperClass, "wearer");
        Field fCurios = TickGuards.findField(wrapperClass, "curios");
        MethodHandle mhGetInv = TickGuards.unreflectExact(mGetInv, MethodType.methodType(Object.class, LivingEntity.class));
        MethodHandle mhGetCurios = TickGuards.unreflectExact(mGetCurios, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhGetStacks = TickGuards.unreflectExact(mGetStacks, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhGetCosmeticStacks = TickGuards.unreflectExact(mGetCosmeticStacks, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhGetSlots = TickGuards.unreflectExact(mGetSlots, MethodType.methodType(int.class, Object.class));
        MethodHandle mhGetCachedMods = TickGuards.unreflectExact(mGetCachedMods, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhWearer = TickGuards.unreflectGetterExact(fWearer, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhCuriosField = TickGuards.unreflectGetterExact(fCurios, MethodType.methodType(Object.class, Object.class));
        if (!TickGuards.methodNotHookedByForeign(stockStacksHandler, Set.of(), "getCachedModifiers")) {
            stockStacksHandler = null;
        }
        if (mhGetInv == null || mhGetCurios == null || mhGetStacks == null || mhGetCosmeticStacks == null
                || mhGetSlots == null || mhGetCachedMods == null || mhWearer == null) {
            AwakeConfig.LOGGER.info("Keeping stock Curios/Icarus paths: required method or field handle unavailable");
            return false;
        }

        curiosHandles = new CuriosHandles(
                mhGetInv, mhGetCurios, mhGetStacks, mhGetCosmeticStacks, mhGetSlots, mhGetCachedMods, dynHandler,
                mhWearer, mhCuriosField, stockStacksHandler
        );
        AwakeConfig.LOGGER.info("Verified Curios/Icarus fast paths (alltheleaks={})",
                !allowedEventHooks.isEmpty());
        return true;
    }

    private static boolean ensureIcarusBound() {
        int state = icarusInitState;
        if (state != 0) return state == 1;
        boolean ok = isIcarusVersionCompatible() && ensureCuriosBound();
        if (ok) {
            Class<?> wingCls = TickGuards.loadClass("dev.cammiescorner.icarus.item.WingItem");
            wingItemClass = wingCls;
            ok = wingCls != null;
        }
        icarusInitState = ok ? 1 : -1;
        return ok;
    }

    private static boolean ensureTravelOpticsBound() {
        int state = travelOpticsInitState;
        if (state != 0) return state == 1;
        boolean ok = AwakeConfig.INSTANCE.tickReflectionHandles && isTravelOpticsVersionCompatible();
        if (ok) {
            Class<?> regClass = TickGuards.loadClass("io.redspace.ironsspellbooks.registries.MobEffectRegistry");
            Field fSpider = TickGuards.findField(regClass, "SPIDER_ASPECT");
            MethodHandle mhSpider = TickGuards.unreflectGetterExact(fSpider, MethodType.methodType(Object.class));
            if (mhSpider != null) {
                travelOpticsHandles = new TravelOpticsHandles(mhSpider);
                ok = true;
            } else {
                ok = false;
            }
        }
        travelOpticsInitState = ok ? 1 : -1;
        return ok;
    }

    private static boolean ensureKaleidoscopeTavernBound() {
        int state = kaleidoscopeTavernInitState;
        if (state != 0) return state == 1;
        boolean ok = false;
        if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isKaleidoscopeTavernVersionCompatible()) {
            AwakeConfig.LOGGER.info("Keeping stock Kaleidoscope Tavern StringLights path: version or handle toggle mismatch");
        } else if (!ensureCuriosBound()) {
            AwakeConfig.LOGGER.info("Keeping stock Kaleidoscope Tavern StringLights path: Curios fast path unavailable");
        } else {
            Class<?> compatClass = TickGuards.loadClass("com.github.ysbbbbbb.kaleidoscopetavern.compat.curios.CuriosCompatInner");
            if (compatClass != null && TickGuards.foreignHooksAllowed(compatClass, Set.of())) {
                ok = true;
                AwakeConfig.LOGGER.info("Verified Kaleidoscope Tavern StringLights empty-Curios fast path");
            } else {
                AwakeConfig.LOGGER.info("Keeping stock Kaleidoscope Tavern StringLights path: hooks={}",
                        compatClass == null ? "missing" : StockRenderTypes.foreignHooks(compatClass));
            }
        }
        kaleidoscopeTavernInitState = ok ? 1 : -1;
        return ok;
    }

    // ---- Curios empty-inventory cache & Kaleidoscope Tavern fast path ----

    public static boolean isClientEquippedEmpty(Object wrapper) {
        byte state = clientEmptyState(wrapper);
        return state == STATE_EQUIPPED_EMPTY || state == STATE_ALL_EMPTY;
    }

    public static boolean isClientCuriosEquippedEmpty(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureCuriosBound()) {
            return false;
        }
        CuriosHandles h = curiosHandles;
        if (h == null) return false;
        try {
            Object rawLazy = h.curiosGetInventory().invokeExact(entity);
            if (!(rawLazy instanceof LazyOptional<?> lazyInv)) return false;
            Object handler = lazyInv.orElse(null);
            if (handler == null) return true;
            return isClientEquippedEmpty(handler);
        } catch (Throwable error) {
            return false;
        }
    }

    public static boolean isClientCuriosAllEmptyForStringLights(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureKaleidoscopeTavernBound()) {
            return false;
        }
        CuriosHandles h = curiosHandles;
        if (h == null) return false;
        try {
            Object rawLazy = h.curiosGetInventory().invokeExact(entity);
            if (!(rawLazy instanceof LazyOptional<?> lazyInv)) return false;
            Object handler = lazyInv.orElse(null);
            if (handler == null) return true;
            return clientEmptyState(handler) == STATE_ALL_EMPTY;
        } catch (Throwable error) {
            kaleidoscopeTavernInitState = -1;
            return false;
        }
    }

    static byte clientEmptyState(Object wrapper) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return STATE_NON_EMPTY;
        if (wrapper == null || !TickGuards.isOnRenderThread() || !ensureCuriosBound()) return STATE_NON_EMPTY;
        if (!(wrapper instanceof EmptyCacheHolder cache)) return STATE_NON_EMPTY;
        CuriosHandles h = curiosHandles;
        if (h == null || h.wrapperCuriosField() == null || h.stockStacksHandlerClass() == null
                || h.dynamicStackHandlerClass() == null) {
            return STATE_NON_EMPTY;
        }
        int gen = CLIENT_GENERATION.get();
        if (cache.awake$getEmptyCacheGen() == gen) {
            return cache.awake$getEmptyState();
        }
        try {
            Object rawWearer = h.wrapperWearerField().invokeExact(wrapper);
            if (!(rawWearer instanceof LivingEntity wearer) || !TickGuards.isClientRenderThread(wearer)) {
                return STATE_NON_EMPTY;
            }
            Object rawMap = h.wrapperCuriosField().invokeExact(wrapper);
            if (!(rawMap instanceof Map<?, ?> curios)
                    || (curios.getClass() != LinkedHashMap.class && curios.getClass() != HashMap.class)) {
                return STATE_NON_EMPTY;
            }
            Class<?> stockHandler = h.stockStacksHandlerClass();
            Class<?> stockDyn = h.dynamicStackHandlerClass();
            boolean anyCosmetic = false;
            for (Object handler : curios.values()) {
                if (handler == null || handler.getClass() != stockHandler) return STATE_NON_EMPTY;
                Object rawStacks = h.stacksHandlerGetStacks().invokeExact(handler);
                Object rawCosmetics = h.stacksHandlerGetCosmeticStacks().invokeExact(handler);
                if (rawStacks == null || rawStacks.getClass() != stockDyn
                        || rawCosmetics == null || rawCosmetics.getClass() != stockDyn) {
                    return STATE_NON_EMPTY;
                }
                IItemHandler stacks = (IItemHandler) rawStacks;
                for (int i = 0, slots = stacks.getSlots(); i < slots; i++) {
                    if (!stacks.getStackInSlot(i).isEmpty()) {
                        cache.awake$setEmptyState(STATE_NON_EMPTY);
                        cache.awake$setEmptyCacheGen(gen);
                        return STATE_NON_EMPTY;
                    }
                }
                if (!anyCosmetic) {
                    IItemHandler cosmetics = (IItemHandler) rawCosmetics;
                    for (int i = 0, slots = cosmetics.getSlots(); i < slots; i++) {
                        if (!cosmetics.getStackInSlot(i).isEmpty()) {
                            anyCosmetic = true;
                            break;
                        }
                    }
                }
            }
            byte state = anyCosmetic ? STATE_EQUIPPED_EMPTY : STATE_ALL_EMPTY;
            cache.awake$setEmptyState(state);
            cache.awake$setEmptyCacheGen(gen);
            return state;
        } catch (Throwable error) {
            return STATE_NON_EMPTY;
        }
    }

    static <S> byte classifyEmptyState(boolean stockMap,
                                       Iterable<? extends List<S>> equippedGroups,
                                       Iterable<? extends List<S>> cosmeticGroups,
                                       boolean allHandlersStock,
                                       Predicate<S> isEmpty) {
        if (!stockMap || !allHandlersStock) return STATE_NON_EMPTY;
        if (equippedGroups != null) {
            for (List<S> group : equippedGroups) {
                if (group == null) return STATE_NON_EMPTY;
                for (int i = 0, size = group.size(); i < size; i++) {
                    S stack = group.get(i);
                    if (stack != null && !isEmpty.test(stack)) return STATE_NON_EMPTY;
                }
            }
        }
        if (cosmeticGroups != null) {
            for (List<S> group : cosmeticGroups) {
                if (group == null) return STATE_NON_EMPTY;
                for (int i = 0, size = group.size(); i < size; i++) {
                    S stack = group.get(i);
                    if (stack != null && !isEmpty.test(stack)) return STATE_EQUIPPED_EMPTY;
                }
            }
        }
        return STATE_ALL_EMPTY;
    }

    public static boolean isDynamicStackHandler(Object handler) {
        CuriosHandles h = curiosHandles;
        if (h == null) {
            if (!ensureCuriosBound()) return false;
            h = curiosHandles;
        }
        return h != null && h.dynamicStackHandlerClass() != null && h.dynamicStackHandlerClass().isInstance(handler);
    }

    // ---- TravelOptics climb pre-check ----

    public static boolean shouldSkipTravelOpticsClimb(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureTravelOpticsBound()) {
            return false;
        }
        if (!entity.horizontalCollision || entity.onGround()) return true;
        TravelOpticsHandles h = travelOpticsHandles;
        if (h == null) return false;
        try {
            Object rawReg = h.spiderAspectRegistryGetter().invokeExact();
            if (!(rawReg instanceof RegistryObject<?> regObj)) return false;
            Object rawEffect = regObj.get();
            if (!(rawEffect instanceof MobEffect spiderAspect)) return false;
            return !entity.hasEffect(spiderAspect);
        } catch (Throwable error) {
            return false;
        }
    }

    /** Pure testable predicate for TravelOptics wall-climb skip conditions. */
    public static boolean shouldSkipWallClimb(boolean clientRenderThread, boolean horizontalCollision,
                                              boolean onGround, boolean hasSpiderAspect) {
        return clientRenderThread && (!horizontalCollision || onGround || !hasSpiderAspect);
    }

    // ---- Curios lazy HashMultimap in clearCachedSlotModifiers ----

    public static boolean canSkipClearCachedSlotModifiers(Object wrapper) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return false;
        if (wrapper == null || !TickGuards.isOnRenderThread() || !ensureCuriosBound()) return false;
        CuriosHandles h = curiosHandles;
        if (h == null || h.wrapperCuriosField() == null || h.stockStacksHandlerClass() == null) return false;
        try {
            Object rawWearer = h.wrapperWearerField().invokeExact(wrapper);
            if (!(rawWearer instanceof LivingEntity wearer) || !TickGuards.isClientRenderThread(wearer)) {
                return false;
            }
            Object rawMap = h.wrapperCuriosField().invokeExact(wrapper);
            return canSkipModifierMap(rawMap, h.stockStacksHandlerClass(), h.stacksHandlerGetCachedModifiers());
        } catch (Throwable error) {
            return false;
        }
    }

    static boolean canSkipModifierMap(Object rawMap, Class<?> stockHandler, MethodHandle cachedModifiers) throws Throwable {
        if (!(rawMap instanceof Map<?, ?> curios)
                || (curios.getClass() != LinkedHashMap.class && curios.getClass() != HashMap.class)) {
            return false;
        }
        // Only preflight stock getters so an addon callback cannot run twice on fallback.
        for (Object handler : curios.values()) {
            if (handler == null || handler.getClass() != stockHandler) return false;
            Object rawMods = cachedModifiers.invokeExact(handler);
            if (!(rawMods instanceof Collection<?> modifiers) || !modifiers.isEmpty()) return false;
        }
        return true;
    }

    // ---- Icarus Curios wing cache ----

    /**
     * Returns the cached/scanned equipped {@code WingItem} {@link ItemStack} (or {@link ItemStack#EMPTY} if none)
     * on the client render thread, or {@code null} to fall back to Icarus's original lambda.
     * Validates cached stack identity, count, and slot occupancy on every positive hit.
     */
    public static ItemStack getClientEquippedWings(LivingEntity entity) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_CURIOS_ICARUS)) return null;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !ensureIcarusBound()) {
            return null;
        }
        CuriosHandles h = curiosHandles;
        Class<?> wingCls = wingItemClass;
        if (h == null || wingCls == null) return null;
        try {
            Object rawLazy = h.curiosGetInventory().invokeExact(entity);
            if (!(rawLazy instanceof LazyOptional<?> lazyInv)) return null;
            Object handler = lazyInv.orElse(null);
            if (handler == null) return ItemStack.EMPTY;
            if (!(handler instanceof WingCacheHolder cache)) return null;

            int gen = CLIENT_GENERATION.get();
            if (cache.awake$getWingCacheGen() == gen) {
                ItemStack cached = cache.awake$getCachedWing();
                if (cached != null) {
                    if (cached.isEmpty()) {
                        return ItemStack.EMPTY;
                    }
                    IItemHandler sourceHandler = cache.awake$getCachedWingHandler();
                    int sourceSlot = cache.awake$getCachedWingSlot();
                    if (isValidCachedWing(cached, sourceHandler, sourceSlot, wingCls::isInstance)) {
                        return cached;
                    }
                }
            }

            // Cache miss or stale stack mutation: scan Curios stacks directly with zero Optional/SlotResult allocs.
            Object rawMap = h.handlerGetCurios().invokeExact(handler);
            if (!(rawMap instanceof Map<?, ?> curiosMap)) return null;
            for (Object stacksHandler : curiosMap.values()) {
                if (stacksHandler == null) continue;
                Object rawStacks = h.stacksHandlerGetStacks().invokeExact(stacksHandler);
                if (!(rawStacks instanceof IItemHandler stacks)) return null;
                int slots = (int) h.stacksHandlerGetSlots().invokeExact(stacksHandler);
                for (int i = 0; i < slots; i++) {
                    ItemStack stack = stacks.getStackInSlot(i);
                    if (!stack.isEmpty() && wingCls.isInstance(stack.getItem())) {
                        cache.awake$setCachedWing(stack);
                        cache.awake$setCachedWingHandler(stacks);
                        cache.awake$setCachedWingSlot(i);
                        cache.awake$setWingCacheGen(gen);
                        return stack;
                    }
                }
            }

            cache.awake$setCachedWing(ItemStack.EMPTY);
            cache.awake$setCachedWingHandler(null);
            cache.awake$setCachedWingSlot(-1);
            cache.awake$setWingCacheGen(gen);
            return ItemStack.EMPTY;
        } catch (Throwable error) {
            icarusInitState = -1;
            return null;
        }
    }

    /** Pure testable validation of a cached wing ItemStack against its backing slot. */
    public static boolean isValidCachedWing(ItemStack cached, IItemHandler sourceHandler, int sourceSlot,
                                            Predicate<Item> isWingItem) {
        if (cached == null || cached.isEmpty() || sourceHandler == null || sourceSlot < 0) return false;
        if (sourceSlot >= sourceHandler.getSlots()) return false;
        ItemStack live = sourceHandler.getStackInSlot(sourceSlot);
        return live == cached && !live.isEmpty() && isWingItem.test(live.getItem());
    }

    /** Pure testable wing lookup + caching kernel for headless unit tests. */
    public static ItemStack lookupEquippedWingsCached(WingCacheHolder cache, Iterable<? extends CurioSlotHandlerView> handlers,
                                                      Predicate<Item> isWingItem) {
        int gen = CLIENT_GENERATION.get();
        if (cache.awake$getWingCacheGen() == gen) {
            ItemStack cached = cache.awake$getCachedWing();
            if (cached != null) {
                if (cached.isEmpty()) return ItemStack.EMPTY;
                if (isValidCachedWing(cached, cache.awake$getCachedWingHandler(), cache.awake$getCachedWingSlot(), isWingItem)) {
                    return cached;
                }
            }
        }
        for (CurioSlotHandlerView handler : handlers) {
            IItemHandler stacks = handler.stacks();
            int slots = handler.slots();
            for (int i = 0; i < slots; i++) {
                ItemStack stack = stacks.getStackInSlot(i);
                if (!stack.isEmpty() && isWingItem.test(stack.getItem())) {
                    cache.awake$setCachedWing(stack);
                    cache.awake$setCachedWingHandler(stacks);
                    cache.awake$setCachedWingSlot(i);
                    cache.awake$setWingCacheGen(gen);
                    return stack;
                }
            }
        }
        cache.awake$setCachedWing(ItemStack.EMPTY);
        cache.awake$setCachedWingHandler(null);
        cache.awake$setCachedWingSlot(-1);
        cache.awake$setWingCacheGen(gen);
        return ItemStack.EMPTY;
    }

    /** Pure generic wing-cache kernel for headless differential tests without Minecraft registry bootstrap. */
    public static final class GenericWingCache<S> {
        private int gen;
        private S cached;
        private java.util.List<S> sourceSlotList;
        private int sourceSlot = -1;

        public S lookup(Iterable<? extends java.util.List<S>> slotGroups, S emptySentinel,
                        Predicate<S> isEmpty, Predicate<S> isWing) {
            int currentGen = CLIENT_GENERATION.get();
            if (this.gen == currentGen && this.cached != null) {
                if (this.cached == emptySentinel || isEmpty.test(this.cached)) {
                    return emptySentinel;
                }
                if (this.sourceSlotList != null && this.sourceSlot >= 0 && this.sourceSlot < this.sourceSlotList.size()) {
                    S live = this.sourceSlotList.get(this.sourceSlot);
                    if (live == this.cached && !isEmpty.test(live) && isWing.test(live)) {
                        return this.cached;
                    }
                }
            }
            for (java.util.List<S> group : slotGroups) {
                for (int i = 0, size = group.size(); i < size; i++) {
                    S stack = group.get(i);
                    if (stack != null && !isEmpty.test(stack) && isWing.test(stack)) {
                        this.cached = stack;
                        this.sourceSlotList = group;
                        this.sourceSlot = i;
                        this.gen = currentGen;
                        return stack;
                    }
                }
            }
            this.cached = emptySentinel;
            this.sourceSlotList = null;
            this.sourceSlot = -1;
            this.gen = currentGen;
            return emptySentinel;
        }
    }

    static void resetForTest() {
        curiosVersionState = 0;
        icarusVersionState = 0;
        travelOpticsVersionState = 0;
        kaleidoscopeTavernVersionState = 0;
        curiosInitState = 0;
        icarusInitState = 0;
        travelOpticsInitState = 0;
        kaleidoscopeTavernInitState = 0;
        curiosHandles = null;
        travelOpticsHandles = null;
        wingItemClass = null;
        bumpGeneration();
    }
}
