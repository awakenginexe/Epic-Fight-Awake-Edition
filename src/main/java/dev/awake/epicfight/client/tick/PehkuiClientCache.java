// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ClientLifecycle;
import net.minecraft.world.entity.Entity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.SortedSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Client-only cache and steady-state fast paths for Pehkui 3.8.2:
 * 1. Concurrent-safe lock-free {@code ScaleData[]} ordinal array on {@link Entity} using release/acquire
 *    array-element semantics and copy-on-write growth under striped synchronization.
 * 2. Steady-state client tick skip when {@code base == prev == target == initial && scaleTicks == 0
 *    && !shouldSync && !firstUpdate && preTickEvent.isEmpty() && postTickEvent.isEmpty()}.
 * 3. Entity-revision-stamped client {@code getScale(delta)} cache (plus optional negative DAG validation
 *    stamp) active ONLY when self and ALL transitive parent {@code ScaleType}s are steady-state,
 *    {@code !firstUpdate}, and every modifier in {@code baseValueModifiers} is a verified pure built-in
 *    Pehkui {@code ScaleModifier}.
 */
public final class PehkuiClientCache {
    private static final VarHandle OBJECT_ARRAY_ELEMENT = MethodHandles.arrayElementVarHandle(Object[].class);
    private static final int MAX_PARENT_DEPTH = 8;
    private static final ThreadLocal<Object[]> PARENT_PATH = ThreadLocal.withInitial(() -> new Object[MAX_PARENT_DEPTH]);
    private static final int LOCK_STRIPES = 64;
    private static final Object[] STRIPE_LOCKS = createStripeLocks();

    private static final ConcurrentHashMap<Object, Integer> SCALE_TYPE_ORDINALS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ORDINAL = new AtomicInteger(0);
    private static final AtomicInteger CLIENT_EPOCH = new AtomicInteger(1);

    private record Handles(
            Class<?> scaleDataClass,
            Class<?> scaleTypeClass,
            Class<?> typedScaleModifierClass,
            Class<?> entityExtensionsClass,
            Set<Object> pureBuiltinModifiers,
            MethodHandle extIsFirstUpdate,
            MethodHandle extGetScaleData,
            MethodHandle scaleTypePreTickEvent,
            MethodHandle scaleTypePostTickEvent,
            MethodHandle typedModifierGetType,
            MethodHandle scaleDataTypeGetter
    ) {}

    private static volatile int initState;
    private static volatile Handles handles;

    static {
        ClientLifecycle.onDisconnectOrUnload(PehkuiClientCache::bumpClientEpoch);
    }

    private PehkuiClientCache() {}

    private static Object[] createStripeLocks() {
        Object[] locks = new Object[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    /** Duck interface implemented by {@link Entity} via {@code PehkuiScaleEntityMixin}. */
    public interface EntityScaleCache {
        Object awake$getCachedScaleData(int ordinal);
        void awake$putCachedScaleData(int ordinal, Object scaleData);
        int awake$getPehkuiRevision();
        void awake$bumpPehkuiRevision();
    }

    /** Duck interface implemented by Pehkui's {@code ScaleData} via {@code PehkuiScaleDataMixin}. */
    public interface ScaleDataAccess {
        boolean awake$isExactScaleDataClass();
        boolean awake$isLocalSteadyState();
        boolean awake$canSkipSteadyClientTick();
        Entity awake$getOwnerEntity();
        SortedSet<?> awake$getBaseValueModifiers();
        Object awake$getScaleTypeObj();
    }

    /** Duck interface implemented by Pehkui's {@code ScaleType} via {@code PehkuiScaleTypeOrdinalMixin}. */
    public interface ScaleTypeAccess {
        int awake$getOrdinal();
        void awake$setOrdinal(int ordinal);
        Collection<?> awake$getPreTickRef();
        void awake$setPreTickRef(Collection<?> preTick);
        Collection<?> awake$getPostTickRef();
        void awake$setPostTickRef(Collection<?> postTick);
    }

    /** Pure concurrency-safe ordinal store extracted for headless multi-thread unit tests. */
    public static final class ConcurrentScaleSlotArray {
        private volatile Object[] slots;

        public Object get(int ordinal) {
            if (ordinal < 0) return null;
            Object[] arr = this.slots;
            if (arr != null && ordinal < arr.length) {
                return OBJECT_ARRAY_ELEMENT.getAcquire(arr, ordinal);
            }
            return null;
        }

        public synchronized void put(int ordinal, Object value) {
            if (ordinal < 0 || value == null) return;
            Object[] arr = this.slots;
            if (arr == null || ordinal >= arr.length) {
                int newLen = Math.max(ordinal + 1, arr == null ? 16 : arr.length * 2);
                Object[] grown = arr == null ? new Object[newLen] : Arrays.copyOf(arr, newLen);
                grown[ordinal] = value;
                // Volatile write establishes happens-before for the entire newly allocated array.
                this.slots = grown;
            } else {
                OBJECT_ARRAY_ELEMENT.setRelease(arr, ordinal, value);
            }
        }
    }

    public static Object lockFor(Entity entity) {
        int h = System.identityHashCode(entity);
        h ^= (h >>> 16);
        return STRIPE_LOCKS[h & (LOCK_STRIPES - 1)];
    }

    public static void bumpClientEpoch() {
        int next = CLIENT_EPOCH.incrementAndGet();
        if (next == 0) CLIENT_EPOCH.compareAndSet(0, 1);
    }

    public static int clientEpoch() {
        return CLIENT_EPOCH.get();
    }

    public static boolean isVersionCompatible() {
        return TickGuards.modVersionMatches("pehkui", "3.8.2");
    }

    public static boolean isReady() {
        int state = initState;
        if (state != 0) return state == 1 && handles != null;
        synchronized (PehkuiClientCache.class) {
            state = initState;
            if (state != 0) return state == 1 && handles != null;
            Handles bound = bindReflectiveHandles();
            handles = bound;
            initState = bound != null ? 1 : -1;
            return bound != null;
        }
    }

    private static Handles handles() {
        return isReady() ? handles : null;
    }

    private static Handles bindReflectiveHandles() {
        if (!isVersionCompatible()) return null;
        Class<?> dataCls = TickGuards.loadClass("virtuoel.pehkui.api.ScaleData");
        Class<?> typeCls = TickGuards.loadClass("virtuoel.pehkui.api.ScaleType");
        Class<?> modifiersCls = TickGuards.loadClass("virtuoel.pehkui.api.ScaleModifiers");
        Class<?> typedModCls = TickGuards.loadClass("virtuoel.pehkui.api.TypedScaleModifier");
        Class<?> extCls = TickGuards.loadClass("virtuoel.pehkui.util.PehkuiEntityExtensions");
        Class<?> scaleUtilsCls = TickGuards.loadClass("virtuoel.pehkui.util.ScaleUtils");
        if (dataCls == null || typeCls == null || modifiersCls == null || typedModCls == null
                || extCls == null || scaleUtilsCls == null) {
            return null;
        }
        if (!TickGuards.foreignHooksAllowed(dataCls, Set.of())
                || !TickGuards.foreignHooksAllowed(scaleUtilsCls, Set.of())) {
            return null;
        }
        Method mFirstUpdate = TickGuards.findMethod(extCls, new Class<?>[0], "pehkui_isFirstUpdate");
        Method mGetScaleData = TickGuards.findMethod(extCls, new Class<?>[]{typeCls}, "pehkui_getScaleData");
        Method mPreTick = TickGuards.findMethod(typeCls, new Class<?>[0], "getPreTickEvent");
        Method mPostTick = TickGuards.findMethod(typeCls, new Class<?>[0], "getPostTickEvent");
        Method mTypedGetType = TickGuards.findMethod(typedModCls, new Class<?>[0], "getType");
        Field fScaleType = TickGuards.findField(dataCls, "scaleType");
        if (mFirstUpdate == null || mGetScaleData == null || mPreTick == null || mPostTick == null
                || mTypedGetType == null || fScaleType == null) {
            return null;
        }

        MethodHandles.Lookup lookup = MethodHandles.lookup();
        String[] pureFieldNames = {
                "IDENTITY",
                "BASE_MULTIPLIER",
                "BASE_DIVISOR",
                "MOTION_MULTIPLIER",
                "MOTION_DIVISOR",
                "WIDTH_MULTIPLIER",
                "HEIGHT_MULTIPLIER",
                "REACH_MULTIPLIER"
        };
        Set<Object> pureSet = Collections.newSetFromMap(new IdentityHashMap<>());
        for (String fieldName : pureFieldNames) {
            Field f = TickGuards.findField(modifiersCls, fieldName);
            if (f == null) return null;
            try {
                MethodHandle getter = lookup.unreflectGetter(f).asType(MethodType.methodType(Object.class));
                Object mod = (Object) getter.invokeExact();
                if (mod == null) return null;
                pureSet.add(mod);
            } catch (Throwable error) {
                return null;
            }
        }

        try {
            MethodHandle mhFirstUpdate = lookup.unreflect(mFirstUpdate)
                    .asType(MethodType.methodType(boolean.class, Entity.class));
            MethodHandle mhGetScaleData = lookup.unreflect(mGetScaleData)
                    .asType(MethodType.methodType(Object.class, Entity.class, Object.class));
            MethodHandle mhPreTick = lookup.unreflect(mPreTick)
                    .asType(MethodType.methodType(Collection.class, Object.class));
            MethodHandle mhPostTick = lookup.unreflect(mPostTick)
                    .asType(MethodType.methodType(Collection.class, Object.class));
            MethodHandle mhTypedGetType = lookup.unreflect(mTypedGetType)
                    .asType(MethodType.methodType(Object.class, Object.class));
            MethodHandle mhScaleDataType = lookup.unreflectGetter(fScaleType)
                    .asType(MethodType.methodType(Object.class, Object.class));
            return new Handles(
                    dataCls,
                    typeCls,
                    typedModCls,
                    extCls,
                    pureSet,
                    mhFirstUpdate,
                    mhGetScaleData,
                    mhPreTick,
                    mhPostTick,
                    mhTypedGetType,
                    mhScaleDataType
            );
        } catch (IllegalAccessException | RuntimeException unavailable) {
            return null;
        }
    }

    public static Class<?> scaleDataClass() {
        Handles h = handles;
        return h != null ? h.scaleDataClass() : null;
    }

    public static int ordinalFor(Object scaleType) {
        if (scaleType == null) return -1;
        if (scaleType instanceof ScaleTypeAccess access) {
            int ord = access.awake$getOrdinal();
            if (ord >= 0) return ord;
        }
        Integer existing = SCALE_TYPE_ORDINALS.get(scaleType);
        int ord = existing != null ? existing
                : SCALE_TYPE_ORDINALS.computeIfAbsent(scaleType, ignored -> NEXT_ORDINAL.getAndIncrement());
        if (scaleType instanceof ScaleTypeAccess access) {
            access.awake$setOrdinal(ord);
        }
        return ord;
    }

    public static Object getArrayElementAcquire(Object[] arr, int index) {
        return OBJECT_ARRAY_ELEMENT.getAcquire(arr, index);
    }

    public static void setArrayElementRelease(Object[] arr, int index, Object value) {
        OBJECT_ARRAY_ELEMENT.setRelease(arr, index, value);
    }

    public static int entityRevision(Entity entity) {
        if (entity instanceof EntityScaleCache cache) {
            return cache.awake$getPehkuiRevision();
        }
        return 0;
    }

    public static void bumpEntityRevision(Entity entity) {
        if (entity instanceof EntityScaleCache cache) {
            cache.awake$bumpPehkuiRevision();
        }
    }

    public static boolean isFirstUpdate(Entity entity) {
        Handles h = handles();
        if (entity == null || h == null || !h.entityExtensionsClass().isInstance(entity)) return true;
        return isFirstUpdate(h, entity);
    }

    private static boolean isFirstUpdate(Handles h, Entity entity) {
        try {
            return (boolean) h.extIsFirstUpdate().invokeExact(entity);
        } catch (Throwable error) {
            return true;
        }
    }

    public static Object getScaleTypeField(Object scaleData) {
        Handles h = handles();
        if (scaleData == null || h == null) return null;
        try {
            return (Object) h.scaleDataTypeGetter().invokeExact(scaleData);
        } catch (Throwable error) {
            return null;
        }
    }

    public static boolean hasNoTickCallbacks(Object scaleType) {
        if (scaleType == null) return false;
        if (scaleType instanceof ScaleTypeAccess access) {
            Collection<?> pre = access.awake$getPreTickRef();
            Collection<?> post = access.awake$getPostTickRef();
            if (pre != null && post != null) {
                return pre.isEmpty() && post.isEmpty();
            }
        }
        Handles h = handles();
        if (h == null) return false;
        try {
            Collection<?> pre = (Collection<?>) h.scaleTypePreTickEvent().invokeExact(scaleType);
            Collection<?> post = (Collection<?>) h.scaleTypePostTickEvent().invokeExact(scaleType);
            if (pre == null || post == null) return false;
            if (scaleType instanceof ScaleTypeAccess access) {
                access.awake$setPreTickRef(pre);
                access.awake$setPostTickRef(post);
            }
            return pre.isEmpty() && post.isEmpty();
        } catch (Throwable error) {
            return false;
        }
    }

    /**
     * Pure testable check for steady-state tick eligibility matching Pehkui {@code ScaleData.tick()} offsets 77-123.
     */
    public static boolean isLocalSteadyState(float baseScale, float prevBaseScale, float initialScale,
                                             float targetScale, int scaleTicks, boolean shouldSync) {
        return !Float.isNaN(baseScale)
                && baseScale == targetScale
                && prevBaseScale == baseScale
                && initialScale == baseScale
                && scaleTicks == 0
                && !shouldSync;
    }

    /** Returns true if {@code ScaleUtils.tickScale(scaleData)} can be skipped completely on the client render thread. */
    public static boolean canSkipClientTickScale(Object scaleData) {
        return AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)
                && scaleData instanceof ScaleDataAccess access
                && access.awake$canSkipSteadyClientTick();
    }

    /**
     * Verifies that {@code root} and ALL transitive parent {@code ScaleType}s referenced by its
     * {@code baseValueModifiers} are exact {@code ScaleData} instances in steady state, {@code !firstUpdate},
     * and contain ONLY verified pure built-in Pehkui modifiers.
     */
    public static boolean isTransitivelySteadyAndPure(ScaleDataAccess root) {
        Handles h = handles();
        if (root == null || h == null) return false;
        Entity entity = root.awake$getOwnerEntity();
        if (entity == null || !h.entityExtensionsClass().isInstance(entity) || isFirstUpdate(h, entity)) {
            return false;
        }
        Object[] visited = parentPath();
        try {
            return verifyDag(h, entity, root, visited, 0);
        } finally {
            Arrays.fill(visited, null);
        }
    }

    static Object[] parentPath() {
        Object[] path = PARENT_PATH.get();
        // A modifier can reenter scale evaluation while its caller is checking the parent chain.
        return path[0] == null ? path : new Object[MAX_PARENT_DEPTH];
    }

    private static boolean verifyDag(Handles h, Entity entity, ScaleDataAccess node, Object[] visited, int depth) {
        if (node == null || depth >= MAX_PARENT_DEPTH) return false;
        if (!node.awake$isExactScaleDataClass() || !node.awake$isLocalSteadyState()) return false;
        Object selfType = node.awake$getScaleTypeObj();
        if (selfType == null) return false;
        for (int i = 0; i < depth; i++) {
            if (visited[i] == selfType) return false; // Cycle guard -> refuse to cache.
        }
        visited[depth] = selfType;

        SortedSet<?> modifiers = node.awake$getBaseValueModifiers();
        if (modifiers == null) return false;
        Set<Object> pureSet = h.pureBuiltinModifiers();
        Class<?> typedModClass = h.typedScaleModifierClass();
        for (Object mod : modifiers) {
            if (!pureSet.contains(mod)) {
                return false;
            }
            if (typedModClass.isInstance(mod)) {
                try {
                    Object parentType = (Object) h.typedModifierGetType().invokeExact(mod);
                    if (parentType == null) return false;
                    if (parentType == selfType) continue;
                    Object parentData = (Object) h.extGetScaleData().invokeExact(entity, parentType);
                    if (!(parentData instanceof ScaleDataAccess parentAccess)) return false;
                    if (!verifyDag(h, entity, parentAccess, visited, depth + 1)) return false;
                } catch (Throwable error) {
                    return false;
                }
            }
        }
        return true;
    }

    static void resetForTest() {
        handles = null;
        initState = 0;
        SCALE_TYPE_ORDINALS.clear();
        NEXT_ORDINAL.set(0);
        bumpClientEpoch();
    }
}
