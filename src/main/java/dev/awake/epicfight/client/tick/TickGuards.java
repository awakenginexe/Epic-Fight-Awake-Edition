// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import dev.awake.epicfight.client.compat.CompatGuards;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.EventBus;
import net.minecraftforge.eventbus.ListenerList;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Shared client-thread, mod-version, mixin-provenance, and event-bus guards for client tick fast paths. */
public final class TickGuards {
    private static volatile BooleanSupplier renderThreadCheck;
    private static volatile Map<String, String> modVersionOverridesForTest;
    private static volatile VersionCache versionCache;
    private static final Field EVENT_BUS_ID_FIELD = findField(EventBus.class, "busID");
    private static final ConcurrentHashMap<IEventBus, Integer> EVENT_BUS_IDS = new ConcurrentHashMap<>();

    private TickGuards() {}

    public static boolean isOnRenderThread() {
        BooleanSupplier override = renderThreadCheck;
        return override != null ? override.getAsBoolean() : RenderSystem.isOnRenderThread();
    }

    public static boolean isClientRenderThread(Level level) {
        if (RenderStats.ENABLED) RenderStats.tickGuardCalls++;
        return level != null && level.isClientSide && isOnRenderThread();
    }

    public static boolean isClientRenderThread(Entity entity) {
        return isClientRenderThread(entity != null ? entity.level() : null);
    }

    public static String modVersion(String modId) {
        Map<String, String> overrides = modVersionOverridesForTest;
        if (overrides != null) return overrides.get(modId);
        try {
            ModList modList = ModList.get();
            if (modList == null) return null;
            return cachedVersion(modList, modId, TickGuards::lookupVersion);
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static String lookupVersion(ModList modList, String modId) {
        Optional<? extends ModContainer> container = modList.getModContainerById(modId);
        return container.map(c -> c.getModInfo().getVersion().toString()).orElse(null);
    }

    private record VersionCache(Object owner, ConcurrentHashMap<String, String> versions) {}

    static <T> String cachedVersion(T owner, String modId, BiFunction<T, String, String> lookup) {
        if (owner == null || modId == null) return null;
        VersionCache cache = versionCache;
        if (cache == null || cache.owner() != owner) {
            cache = new VersionCache(owner, new ConcurrentHashMap<>());
            versionCache = cache;
        }
        try {
            String version = cache.versions().get(modId);
            if (version != null) return version;
            version = lookup.apply(owner, modId);
            if (version != null && !version.isEmpty()) cache.versions().putIfAbsent(modId, version);
            return version;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    public static boolean isModLoaded(String modId) {
        return modVersion(modId) != null;
    }

    public static boolean modVersionMatches(String modId, String... acceptedVersions) {
        return versionMatches(modVersion(modId), acceptedVersions);
    }

    public static boolean versionMatches(String actualVersion, String... acceptedVersions) {
        if (actualVersion == null || actualVersion.isEmpty() || acceptedVersions == null) return false;
        for (String accepted : acceptedVersions) {
            if (accepted == null || accepted.isEmpty()) continue;
            if (actualVersion.equals(accepted)) return true;
            if (actualVersion.startsWith(accepted) && actualVersion.length() > accepted.length()) {
                char boundary = actualVersion.charAt(accepted.length());
                if (boundary == '+' || boundary == '-') return true;
            }
        }
        return false;
    }

    public static boolean foreignHooksAllowed(Class<?> target, Set<String> allowedMixins) {
        if (target == null) return false;
        Set<String> hooks = StockRenderTypes.foreignHooks(target);
        if (hooks.isEmpty()) return true;
        for (String hook : hooks) {
            if (hook.startsWith("dev.awake.benchmark.mixin.")) continue;
            if (allowedMixins == null || !allowedMixins.contains(hook)) return false;
        }
        return true;
    }

    public static boolean methodNotHookedByForeign(Class<?> target, Set<String> allowedMixins, String... methodNames) {
        if (target == null || methodNames == null || methodNames.length == 0) return false;
        Set<String> hooks = StockRenderTypes.foreignHooks(target);
        ClassLoader loader = target.getClassLoader();
        return methodNotHookedByForeign(target, allowedMixins, hooks,
                mixin -> CompatGuards.mixinTargetsMethod(loader, mixin, Set.of(methodNames)),
                methodNames);
    }

    static boolean methodNotHookedByForeign(Class<?> target, Set<String> allowedMixins,
                                            Set<String> foreignHooks,
                                            Function<String, Boolean> targetInspector,
                                            String... methodNames) {
        if (target == null || foreignHooks == null || targetInspector == null
                || methodNames == null || methodNames.length == 0) {
            return false;
        }
        if (foreignHooks.contains("unknown")) return false;
        Set<String> watched = Set.of(methodNames);
        try {
            // Check direct @Overwrite / @SoftOverride method names merged onto target.
            for (Method method : target.getDeclaredMethods()) {
                MixinMerged merged = method.getDeclaredAnnotation(MixinMerged.class);
                if (merged == null) continue;
                String mixin = merged.mixin();
                if (mixin.startsWith("dev.awake.epicfight.mixin.") || mixin.startsWith("dev.awake.benchmark.mixin.")) {
                    continue;
                }
                if (allowedMixins != null && allowedMixins.contains(mixin)) continue;
                if (watched.contains(method.getName())) return false;
            }
            // Inspect every foreign mixin class's ASM injector annotations (@Inject, @Redirect, @WrapOperation, etc.).
            for (String mixin : foreignHooks) {
                if (mixin.startsWith("dev.awake.epicfight.mixin.") || mixin.startsWith("dev.awake.benchmark.mixin.")) {
                    continue;
                }
                if (allowedMixins != null && allowedMixins.contains(mixin)) continue;
                Boolean hits = targetInspector.apply(mixin);
                if (hits == null || hits) return false;
            }
            return true;
        } catch (RuntimeException | LinkageError error) {
            return false;
        }
    }

    public static int eventBusId(IEventBus bus) {
        if (bus == null || EVENT_BUS_ID_FIELD == null) return -1;
        return EVENT_BUS_IDS.computeIfAbsent(bus, key -> {
            if (!(key instanceof EventBus)) return -1;
            try {
                return EVENT_BUS_ID_FIELD.getInt(key);
            } catch (IllegalAccessException | RuntimeException error) {
                return -1;
            }
        });
    }

    /**
     * Checks live listener registration on a Forge EventBus without caching listener counts across ticks.
     * Conservatively returns true if bus introspection fails so listeners are never skipped.
     */
    public static boolean hasEventListeners(IEventBus bus, ListenerList listeners) {
        if (bus == null || listeners == null) return true;
        int busId = eventBusId(bus);
        if (busId < 0) return true;
        try {
            return listeners.getListeners(busId).length > 0;
        } catch (RuntimeException | LinkageError error) {
            return true;
        }
    }

    public static Class<?> loadClass(String className) {
        try {
            return Class.forName(className, false, TickGuards.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError error) {
            return null;
        }
    }

    public static Field findField(Class<?> owner, String... names) {
        if (owner == null || names == null) return null;
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            Class<?> cursor = owner;
            while (cursor != null) {
                try {
                    Field field = cursor.getDeclaredField(name);
                    if (field.trySetAccessible()) return field;
                } catch (NoSuchFieldException ignored) {
                } catch (RuntimeException error) {
                    break;
                }
                cursor = cursor.getSuperclass();
            }
            try {
                return ObfuscationReflectionHelper.findField(owner, name);
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    public static Method findMethod(Class<?> owner, Class<?>[] paramTypes, String... names) {
        if (owner == null || names == null) return null;
        Class<?>[] params = paramTypes == null ? new Class<?>[0] : paramTypes;
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            Class<?> cursor = owner;
            while (cursor != null) {
                try {
                    Method method = cursor.getDeclaredMethod(name, params);
                    if (method.trySetAccessible()) return method;
                } catch (NoSuchMethodException ignored) {
                } catch (RuntimeException error) {
                    break;
                }
                cursor = cursor.getSuperclass();
            }
            try {
                return ObfuscationReflectionHelper.findMethod(owner, name, params);
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    public static MethodHandle unreflectExact(Method m, MethodType type) {
        if (m == null || type == null) return null;
        try {
            m.trySetAccessible();
            return MethodHandles.lookup().unreflect(m).asType(type);
        } catch (IllegalAccessException | RuntimeException | LinkageError error) {
            return null;
        }
    }

    public static MethodHandle unreflectGetterExact(Field f, MethodType type) {
        if (f == null || type == null) return null;
        try {
            f.trySetAccessible();
            return MethodHandles.lookup().unreflectGetter(f).asType(type);
        } catch (IllegalAccessException | RuntimeException | LinkageError error) {
            return null;
        }
    }

    public static MethodHandle unreflectConstructorExact(Constructor<?> c, MethodType type) {
        if (c == null || type == null) return null;
        try {
            c.trySetAccessible();
            return MethodHandles.lookup().unreflectConstructor(c).asType(type);
        } catch (IllegalAccessException | RuntimeException | LinkageError error) {
            return null;
        }
    }

    static void setRenderThreadCheckForTest(BooleanSupplier check) {
        renderThreadCheck = check;
    }

    static boolean hasTestVersionOverrides() {
        return modVersionOverridesForTest != null;
    }

    static void setModVersionsForTest(Map<String, String> overrides) {
        modVersionOverridesForTest = overrides;
    }
}
