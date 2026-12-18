// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import net.minecraftforge.common.capabilities.Capability;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Client-thread fast rejection for Bosses Unleashed {@code DashCapabilityImpl.getCapability}, which otherwise
 * allocates a fresh {@code LazyOptional} lambda before checking {@code cap == DASH}.
 */
public final class BossesUnleashedFastPath {
    private static volatile int initState;
    private static volatile Handles handles;
    private static volatile Capability<?> dashCapability;

    private record Handles(MethodHandle dashCapabilityGetter) {}

    private BossesUnleashedFastPath() {}

    public static boolean isVersionCompatible() {
        return TickGuards.modVersionMatches("bossesunleashed", "1.0.4");
    }

    private static Capability<?> resolveDashCapability() {
        int state = initState;
        if (state == -1) return null;
        if (state == 1) return dashCapability;
        Handles h = handles;
        if (h == null) {
            if (!AwakeConfig.INSTANCE.tickReflectionHandles || !isVersionCompatible()) {
                initState = -1;
                return null;
            }
            Class<?> implClass = TickGuards.loadClass("com.min01.unleashed.capabilities.DashCapabilityImpl");
            Field field = TickGuards.findField(implClass, "DASH");
            MethodHandle getter = TickGuards.unreflectGetterExact(field, MethodType.methodType(Object.class));
            if (getter == null) {
                initState = -1;
                return null;
            }
            h = new Handles(getter);
            handles = h;
        }
        try {
            Object raw = h.dashCapabilityGetter().invokeExact();
            if (raw instanceof Capability<?> cap) {
                dashCapability = cap;
                initState = 1;
                return cap;
            }
            // Capability token may not yet be injected during early classloading; retry later without latching failure.
            return null;
        } catch (Throwable error) {
            initState = -1;
            handles = null;
            return null;
        }
    }

    public static boolean shouldReturnEmpty(Capability<?> requested) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_MCREATOR_BOSSES)) return false;
        if (!TickGuards.isOnRenderThread()) return false;
        Capability<?> dash = resolveDashCapability();
        return dash != null && requested != dash;
    }

    /** Pure testable predicate for unit tests. */
    public static boolean shouldReturnEmpty(Capability<?> requested, Capability<?> dashToken, boolean onRenderThread) {
        return onRenderThread && dashToken != null && requested != dashToken;
    }

    static void resetForTest() {
        initState = 0;
        handles = null;
        dashCapability = null;
    }
}
