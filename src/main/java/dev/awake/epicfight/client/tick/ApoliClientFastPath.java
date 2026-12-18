// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.eventbus.ListenerList;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.RegistryObject;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Client-only fast path for Origins 1.10.0.9 / Apoli 2.9.0.8:
 * {@code IPowerContainer.modify}: fast-returns {@code baseValue} ONLY when the entity has 0 powers of
 *    {@code powerType}, 0 {@code ATTRIBUTE_MODIFY_TRANSFER} powers, AND live dynamic {@link MinecraftForge#EVENT_BUS}
 *    listener count for {@code ModifyValueEvent} is 0.
 */
public final class ApoliClientFastPath {
    private static volatile int initState;
    private static volatile Handles handles;

    private record Handles(
            Class<?> powerContainerImplClass,
            MethodHandle powerContainerGet,
            MethodHandle factoryAccessCacheField,
            MethodHandle apoliPowersAttributeModifyTransferField,
            ListenerList modifyValueEventListeners
    ) {}

    private ApoliClientFastPath() {}

    public static boolean isVersionCompatible() {
        boolean apoliOk = TickGuards.modVersionMatches("apoli", "1.20.1-2.9.0.8", "2.9.0.8");
        boolean originsOk = !TickGuards.isModLoaded("origins")
                || TickGuards.modVersionMatches("origins", "1.20.1-1.10.0.9", "1.10.0.9");
        return apoliOk && originsOk;
    }

    public static boolean isReady() {
        int state = initState;
        if (state != 0) return state == 1;
        boolean ok = bindReflectiveHandles();
        initState = ok ? 1 : -1;
        return ok;
    }

    private static boolean bindReflectiveHandles() {
        if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isVersionCompatible()) return false;
        Class<?> iPowerContainerCls = TickGuards.loadClass("io.github.edwinmindcraft.apoli.api.component.IPowerContainer");
        Class<?> powerContainerCls = TickGuards.loadClass("io.github.edwinmindcraft.apoli.common.component.PowerContainer");
        Class<?> eventHandlerCls = TickGuards.loadClass("io.github.edwinmindcraft.apoli.common.ApoliEventHandler");
        Class<?> inventoryUtilCls = TickGuards.loadClass("io.github.apace100.apoli.util.InventoryUtil");
        Class<?> apoliPowersCls = TickGuards.loadClass("io.github.edwinmindcraft.apoli.common.registry.ApoliPowers");
        Class<?> modifyEventCls = TickGuards.loadClass("io.github.apace100.apoli.integration.ModifyValueEvent");
        if (iPowerContainerCls == null || powerContainerCls == null || eventHandlerCls == null
                || inventoryUtilCls == null || apoliPowersCls == null
                || modifyEventCls == null) {
            return false;
        }
        if (!TickGuards.foreignHooksAllowed(iPowerContainerCls, Set.of())
                || !TickGuards.foreignHooksAllowed(powerContainerCls, Set.of())
                || !TickGuards.foreignHooksAllowed(eventHandlerCls, Set.of())
                || !TickGuards.foreignHooksAllowed(inventoryUtilCls, Set.of())) {
            return false;
        }

        Method mGet = TickGuards.findMethod(iPowerContainerCls, new Class<?>[]{Entity.class}, "get");
        Field fCache = TickGuards.findField(powerContainerCls, "factoryAccessCache");
        Field fAmt = TickGuards.findField(apoliPowersCls, "ATTRIBUTE_MODIFY_TRANSFER");
        ListenerList listeners = resolveModifyValueListenerList(modifyEventCls);

        MethodHandle mhGet = TickGuards.unreflectExact(mGet, MethodType.methodType(Object.class, Entity.class));
        MethodHandle mhCache = TickGuards.unreflectGetterExact(fCache, MethodType.methodType(Object.class, Object.class));
        MethodHandle mhAmt = TickGuards.unreflectGetterExact(fAmt, MethodType.methodType(Object.class));
        if (mhGet == null || mhCache == null || mhAmt == null || listeners == null) return false;
        handles = new Handles(
                powerContainerCls,
                mhGet,
                mhCache,
                mhAmt,
                listeners
        );
        return true;
    }

    private static ListenerList resolveModifyValueListenerList(Class<?> modifyEventCls) {
        try {
            Method getHandlerList = TickGuards.findMethod(modifyEventCls, new Class<?>[0], "getHandlerList");
            MethodHandle mhHandlerList = TickGuards.unreflectExact(getHandlerList, MethodType.methodType(Object.class));
            if (mhHandlerList != null) {
                Object result = mhHandlerList.invokeExact();
                if (result instanceof ListenerList list) return list;
            }
            Field listenerListField = TickGuards.findField(modifyEventCls, "LISTENER_LIST");
            MethodHandle mhListenerList = TickGuards.unreflectGetterExact(listenerListField, MethodType.methodType(Object.class));
            if (mhListenerList != null) {
                Object result = mhListenerList.invokeExact();
                if (result instanceof ListenerList list) return list;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---- IPowerContainer.modify fast-return ----

    /**
     * Returns true ONLY when {@code IPowerContainer.modify(...)} is mathematically guaranteed to return
     * {@code baseValue} unchanged with zero side effects:
     * - Client render thread only
     * - Entity has 0 powers of {@code powerType} (and {@code explicitPowers}, if given, is empty)
     * - Entity has 0 {@code ATTRIBUTE_MODIFY_TRANSFER} powers
     * - Live {@link MinecraftForge#EVENT_BUS} listener count for {@code ModifyValueEvent} is 0.
     */
    public static boolean canSkipModify(Entity entity, Object powerType, Iterable<?> explicitPowers) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_APOLI)) return false;
        if (entity == null || !TickGuards.isClientRenderThread(entity) || !isReady()) return false;
        Handles h = handles;
        if (h == null) return false;
        if (explicitPowers != null && (!(explicitPowers instanceof Collection<?> col) || !col.isEmpty())) {
            return false;
        }
        // Live check on every call so dynamically added/removed listeners take effect immediately.
        if (TickGuards.hasEventListeners(MinecraftForge.EVENT_BUS, h.modifyValueEventListeners())) return false;

        try {
            Object rawLazy = h.powerContainerGet().invokeExact(entity);
            if (!(rawLazy instanceof LazyOptional<?> lazy)) return false;
            Object container = lazy.orElse(null);
            if (container == null) return true;
            if (!h.powerContainerImplClass().isInstance(container)) return false;

            Object rawCache = h.factoryAccessCacheField().invokeExact(container);
            if (!(rawCache instanceof Map<?, ?> factoryCache)) return false;

            if (explicitPowers == null && hasFactoryEntries(factoryCache, powerType)) {
                return false;
            }
            Object rawAmtReg = h.apoliPowersAttributeModifyTransferField().invokeExact();
            if (!(rawAmtReg instanceof RegistryObject<?> amtReg) || !amtReg.isPresent()) return false;
            Object amtFactory = amtReg.get();
            return !hasFactoryEntries(factoryCache, amtFactory);
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean hasFactoryEntries(Map<?, ?> factoryCache, Object factory) {
        if (factory == null) return true;
        Object rawList = factoryCache.get(factory);
        return rawList instanceof List<?> list && !list.isEmpty();
    }

    /** Pure testable decision kernel for {@code IPowerContainer.modify} fast-return. */
    public static boolean canSkipModifyDecision(boolean clientRenderThread,
                                                boolean hasMatchingPowers,
                                                boolean hasAttributeModifyTransferPowers,
                                                IEventBus bus,
                                                ListenerList eventListeners) {
        if (!clientRenderThread) return false;
        if (hasMatchingPowers || hasAttributeModifyTransferPowers) return false;
        return !TickGuards.hasEventListeners(bus, eventListeners);
    }

    static void resetForTest() {
        initState = 0;
        handles = null;
    }
}
