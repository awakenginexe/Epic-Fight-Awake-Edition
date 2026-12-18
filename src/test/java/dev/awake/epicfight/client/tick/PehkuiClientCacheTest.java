// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ClientLifecycle;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class PehkuiClientCacheTest {
    private static final List<String> ALL_MUTATORS = List.of(
            "invalidateCachedScales",
            "invalidateCachedModifiers",
            "onUpdate",
            "setBaseScale",
            "setTargetScale",
            "setScaleTickDelay",
            "setPersistence",
            "setEasing",
            "readNbt",
            "resetScale",
            "fromScale"
    );

    @AfterEach
    void cleanup() {
        PehkuiClientCache.resetForTest();
    }

    @Test
    void nestedParentChecksCannotOverwriteTheActiveCycleGuard() {
        Object[] path = PehkuiClientCache.parentPath();
        Object root = new Object();
        path[0] = root;
        try {
            Object[] nested = PehkuiClientCache.parentPath();
            assertNotSame(path, nested);
            assertEquals(path.length, nested.length);
            nested[0] = new Object();
            assertSame(root, path[0]);
        } finally {
            path[0] = null;
        }
        assertSame(path, PehkuiClientCache.parentPath());
    }

    @Test
    void concurrentScaleSlotArraySurvivesMultiThreadedGrowthAndReads() throws Exception {
        PehkuiClientCache.ConcurrentScaleSlotArray slots = new PehkuiClientCache.ConcurrentScaleSlotArray();
        int threadCount = 8;
        int ordinals = 128;
        Object[] expected = new Object[ordinals];
        for (int i = 0; i < ordinals; i++) expected[i] = "scale-" + i;

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threadCount; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int pass = 0; pass < 30; pass++) {
                        for (int ord = tid; ord < ordinals; ord += threadCount) {
                            slots.put(ord, expected[ord]);
                        }
                        for (int ord = 0; ord < ordinals; ord++) {
                            Object seen = slots.get(ord);
                            if (seen != null) {
                                assertSame(expected[ord], seen, "Corrupted slot at ordinal " + ord);
                            }
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        for (int ord = 0; ord < ordinals; ord++) {
            assertSame(expected[ord], slots.get(ord));
        }
        assertNull(slots.get(-1));
        assertNull(slots.get(ordinals + 10));
    }

    @Test
    void steadyStatePredicateRejectsTransitioningDirtyAndNaNStates() {
        assertTrue(PehkuiClientCache.isLocalSteadyState(1.0F, 1.0F, 1.0F, 1.0F, 0, false));
        assertTrue(PehkuiClientCache.isLocalSteadyState(2.5F, 2.5F, 2.5F, 2.5F, 0, false));

        // Any transition, lag, sync flag, or NaN rejects steady-state skip.
        assertFalse(PehkuiClientCache.isLocalSteadyState(1.0F, 1.0F, 1.0F, 2.0F, 0, false));
        assertFalse(PehkuiClientCache.isLocalSteadyState(2.0F, 1.0F, 2.0F, 2.0F, 0, false));
        assertFalse(PehkuiClientCache.isLocalSteadyState(2.0F, 2.0F, 1.0F, 2.0F, 0, false));
        assertFalse(PehkuiClientCache.isLocalSteadyState(1.0F, 1.0F, 1.0F, 1.0F, 1, false));
        assertFalse(PehkuiClientCache.isLocalSteadyState(1.0F, 1.0F, 1.0F, 1.0F, 0, true));
        assertFalse(PehkuiClientCache.isLocalSteadyState(Float.NaN, Float.NaN, Float.NaN, Float.NaN, 0, false));
    }

    /**
     * Simulates Pehkui's exact ScaleData parent/child hierarchy (BASE -> WIDTH -> HITBOX_WIDTH),
     * partial-tick interpolation during transitions, ancestor invalidation via entity revision bump,
     * custom ScaleModifier rejection, and ClientLifecycle disconnect invalidation over 250 ticks.
     */
    @Test
    void transitiveParentInvalidationTransitionsAndCustomModifiersMaintain250TickParity() {
        final AtomicInteger entityRevision = new AtomicInteger(1);
        final class FakeScale {
            float base = 1.0F, prev = 1.0F, initial = 1.0F, target = 1.0F;
            int ticks = 0, totalTicks = 10;
            boolean pureBuiltInOnly = true;
            FakeScale parent;
            DoubleBinaryOperator op = (a, b) -> a * b;
            float customOffset = 0.0F;

            // Client cache fields matching PehkuiScaleDataMixin.
            int cachedRev = 0;
            int cachedEpoch = 0;
            float cachedScale = Float.NaN;

            void setTarget(float newTarget) {
                this.initial = this.base;
                this.target = newTarget;
                this.ticks = 0;
                invalidate();
            }

            void invalidate() {
                this.cachedRev = 0;
                this.cachedScale = Float.NaN;
                entityRevision.incrementAndGet();
            }

            boolean isSteady() {
                return PehkuiClientCache.isLocalSteadyState(base, prev, initial, target, ticks, false);
            }

            boolean isTransitivelySteadyAndPure() {
                if (!pureBuiltInOnly || !isSteady()) return false;
                return parent == null || parent.isTransitivelySteadyAndPure();
            }

            void tick() {
                if (isSteady()) return; // Steady-state skip.
                if (base != target) {
                    if (ticks >= totalTicks) {
                        initial = target;
                        ticks = 0;
                        prev = base;
                        base = target;
                    } else {
                        ticks++;
                        prev = base;
                        float ratio = (float) ticks / (float) totalTicks;
                        base = initial + (target - initial) * ratio;
                    }
                    invalidate();
                } else {
                    prev = base;
                    initial = target;
                    ticks = 0;
                    invalidate();
                }
            }

            float computeReference(float delta) {
                float b = prev + (base - prev) * delta;
                if (parent != null) {
                    b = (float) op.applyAsDouble(b, parent.computeReference(delta));
                }
                return b + customOffset;
            }

            float getScaleCached(float delta) {
                int rev = entityRevision.get();
                int epoch = PehkuiClientCache.clientEpoch();
                if (cachedRev == rev && cachedEpoch == epoch && !Float.isNaN(cachedScale)) {
                    return cachedScale;
                }
                float val = computeReference(delta);
                if (isTransitivelySteadyAndPure()) {
                    cachedScale = val;
                    cachedEpoch = epoch;
                    cachedRev = rev;
                }
                return val;
            }
        }

        FakeScale base = new FakeScale();
        FakeScale width = new FakeScale();
        width.parent = base;
        FakeScale hitboxWidth = new FakeScale();
        hitboxWidth.parent = width;

        for (int tick = 0; tick < 250; tick++) {
            if (tick == 20) base.setTarget(2.0F);      // Parent transitions -> must invalidate child & grandchild!
            if (tick == 80) width.setTarget(1.5F);     // Mid-tier transitions.
            if (tick == 140) ClientLifecycle.clearNowForTest(); // Client unload invalidates epoch.
            if (tick == 180) {
                // Attach a custom stateful modifier -> cache MUST refuse to cache!
                hitboxWidth.pureBuiltInOnly = false;
                hitboxWidth.invalidate();
            }
            if (tick >= 180) {
                hitboxWidth.customOffset = (tick % 5) * 0.1F;
            }

            base.tick();
            width.tick();
            hitboxWidth.tick();

            for (float delta : new float[]{0.0F, 0.25F, 0.5F, 1.0F}) {
                assertEquals(base.computeReference(delta), base.getScaleCached(delta), 1e-6F,
                        "base mismatch tick=" + tick + " delta=" + delta);
                assertEquals(width.computeReference(delta), width.getScaleCached(delta), 1e-6F,
                        "width mismatch tick=" + tick + " delta=" + delta);
                assertEquals(hitboxWidth.computeReference(delta), hitboxWidth.getScaleCached(delta), 1e-6F,
                        "hitboxWidth mismatch tick=" + tick + " delta=" + delta);
            }
        }

        // Verify custom modifier prevented caching even at steady state.
        assertEquals(0, hitboxWidth.cachedRev);
    }

    @Test
    void steadyTickSkipInvalidatesPrevScaleOnParentTransitionAndRefusesCustomModifiers() {
        final AtomicInteger entityRevision = new AtomicInteger(1);
        final class PrevScaleNode {
            float base = 1.0F, prev = 1.0F, initial = 1.0F, target = 1.0F;
            int ticks = 0;
            boolean pure = true;
            PrevScaleNode parent;
            float cachedPrevScale = Float.NaN;
            int cachedTickRev = 0;
            int cachedTickEpoch = 0;

            boolean isTransitivelySteadyAndPure() {
                if (!pure || !PehkuiClientCache.isLocalSteadyState(base, prev, initial, target, ticks, false)) {
                    return false;
                }
                return parent == null || parent.isTransitivelySteadyAndPure();
            }

            float computeExpectedScale() {
                return base * (parent == null ? 1.0F : parent.computeExpectedScale());
            }

            float computeExpectedPrevScale() {
                return prev * (parent == null ? 1.0F : parent.computeExpectedPrevScale());
            }

            float getPrevScale() {
                if (Float.isNaN(cachedPrevScale)) {
                    cachedPrevScale = computeExpectedPrevScale();
                }
                return cachedPrevScale;
            }

            void tickWithGuard() {
                int rev = entityRevision.get();
                int epoch = PehkuiClientCache.clientEpoch();
                if (cachedTickRev == rev && cachedTickEpoch == epoch
                        && PehkuiClientCache.isLocalSteadyState(base, prev, initial, target, ticks, false)) {
                    return; // Steady skip.
                }
                if (isTransitivelySteadyAndPure()) {
                    cachedPrevScale = Float.NaN; // Invalidate stale prev scale on revision/epoch change.
                    cachedTickRev = rev;
                    cachedTickEpoch = epoch;
                    return;
                }
                // Full tick runs invalidateCachedScales().
                cachedPrevScale = Float.NaN;
                if (base != target) {
                    prev = base;
                    base = target;
                    cachedTickRev = 0;
                    entityRevision.incrementAndGet();
                } else {
                    prev = base;
                }
            }
        }

        PrevScaleNode parent = new PrevScaleNode();
        PrevScaleNode child = new PrevScaleNode();
        child.parent = parent;

        // Warm steady state: child populates cachedPrevScale = 1.0.
        parent.tickWithGuard();
        child.tickWithGuard();
        assertEquals(1.0F, child.getPrevScale(), 1e-6F);

        // Parent transitions 1.0 -> 2.0 while child stays locally 1.0 == 1.0.
        parent.initial = 1.0F;
        parent.target = 2.0F;
        entityRevision.incrementAndGet();
        parent.tickWithGuard();
        child.tickWithGuard();
        // During parent transition, child MUST NOT keep stale cachedPrevScale (prev=1.0, parent.prev=1.0).
        assertEquals(1.0F, child.getPrevScale(), 1e-6F);

        // Next tick: parent settles at base=2.0, prev=2.0 -> child's getPrevScale() MUST update to 2.0!
        parent.tickWithGuard();
        child.tickWithGuard();
        assertEquals(2.0F, child.getPrevScale(), 1e-6F);

        // Custom/dynamic modifier attached -> child MUST NOT skip tick or freeze cachedPrevScale.
        child.pure = false;
        child.cachedTickRev = 0;
        entityRevision.incrementAndGet();
        child.tickWithGuard();
        assertTrue(Float.isNaN(child.cachedPrevScale));
        assertEquals(0, child.cachedTickRev);
    }

    @Test
    void negativeCacheReusesImpureResultAndInvalidatesAcrossMutatorsParentEpochModSizeAndFirstUpdate() {
        final class HardenedCacheModel {
            final AtomicInteger revision = new AtomicInteger(1);
            final AtomicBoolean firstUpdate = new AtomicBoolean(false);
            boolean negativeCacheEnabled = true;

            int dagChecks = 0;
            int scaleHits = 0;
            int scaleNegHits = 0;
            int scaleStores = 0;
            int tickSkips = 0;

            final class Node {
                float base = 1.0F, prev = 1.0F, initial = 1.0F, target = 1.0F;
                int scaleTicks = 0;
                boolean pure = true;
                int modSize = 0;
                Node parent;

                int cachedRev;
                int cachedEpoch;
                int cachedModSize = -1;
                int cachedTickRev;
                int cachedTickEpoch;
                int cachedTickModSize = -1;
                int verifiedRev;
                int verifiedEpoch;
                int verifiedModSize = -1;
                boolean verifiedPure;
                boolean scaleHit;
                float cachedClientScale = Float.NaN;
                float cachedScale = Float.NaN;
                float cachedPrevScale = Float.NaN;

                boolean isLocalSteady() {
                    return PehkuiClientCache.isLocalSteadyState(base, prev, initial, target, scaleTicks, false);
                }

                boolean verifyDag() {
                    dagChecks++;
                    return verifyDagNode();
                }

                private boolean verifyDagNode() {
                    if (!isLocalSteady()) return false;
                    if (!pure) return false;
                    return parent == null || parent.verifyDagNode();
                }

                void invalidateEntityScales() {
                    cachedRev = 0;
                    cachedTickRev = 0;
                    verifiedRev = 0;
                    verifiedPure = false;
                    cachedClientScale = Float.NaN;
                    int next = revision.incrementAndGet();
                    if (next == 0) revision.compareAndSet(0, 1);
                }

                void mutate(String mutatorName) {
                    switch (mutatorName) {
                        case "setBaseScale" -> base = 1.0F;
                        case "setTargetScale" -> target = base;
                        case "setScaleTickDelay", "setPersistence", "setEasing", "readNbt",
                                "resetScale", "fromScale", "invalidateCachedScales",
                                "invalidateCachedModifiers", "onUpdate" -> { }
                        default -> throw new IllegalArgumentException(mutatorName);
                    }
                    invalidateEntityScales();
                }

                float getScale(float computedValue) {
                    int entityRev = revision.get();
                    int epoch = PehkuiClientCache.clientEpoch();
                    Float early = null;
                    if (entityRev != 0 && cachedRev == entityRev && cachedEpoch == epoch
                            && modSize == cachedModSize && !Float.isNaN(cachedClientScale)) {
                        scaleHits++;
                        scaleHit = true;
                        early = cachedClientScale;
                    }
                    // Simulates Mixin weaving RETURN immediately before early ARETURN.
                    storeOnReturn(early != null ? early : computedValue);
                    return early != null ? early : computedValue;
                }

                private void storeOnReturn(float computed) {
                    if (scaleHit) {
                        scaleHit = false;
                        return;
                    }
                    int entityRev = revision.get();
                    int epoch = PehkuiClientCache.clientEpoch();
                    if (entityRev == 0) return;
                    if (cachedRev == entityRev && cachedEpoch == epoch && cachedModSize == modSize) {
                        return;
                    }
                    boolean verifiedStampValid = verifiedRev == entityRev
                            && verifiedEpoch == epoch
                            && verifiedModSize == modSize;
                    if (verifiedStampValid && !verifiedPure && negativeCacheEnabled) {
                        scaleNegHits++;
                        return;
                    }
                    if (!isLocalSteady() || firstUpdate.get()) {
                        return;
                    }
                    boolean isPure = (verifiedStampValid && verifiedPure) || verifyDag();
                    if (isPure) {
                        if (!Float.isNaN(computed)) {
                            cachedClientScale = computed;
                            cachedModSize = modSize;
                            cachedEpoch = epoch;
                            cachedRev = entityRev;
                            verifiedPure = true;
                            verifiedModSize = modSize;
                            verifiedEpoch = epoch;
                            verifiedRev = entityRev;
                            scaleStores++;
                        }
                    } else if (negativeCacheEnabled) {
                        verifiedPure = false;
                        verifiedModSize = modSize;
                        verifiedEpoch = epoch;
                        verifiedRev = entityRev;
                    }
                }

                boolean canSkipTick() {
                    if (!isLocalSteady()) return false;
                    int entityRev = revision.get();
                    if (entityRev == 0) return false;
                    int epoch = PehkuiClientCache.clientEpoch();
                    boolean tickStampValid = cachedTickRev == entityRev
                            && cachedTickEpoch == epoch
                            && cachedTickModSize == modSize;
                    if (!tickStampValid) {
                        boolean verifiedStampValid = verifiedRev == entityRev
                                && verifiedEpoch == epoch
                                && verifiedModSize == modSize;
                        if (verifiedStampValid && !verifiedPure && negativeCacheEnabled) {
                            return false;
                        }
                        if (firstUpdate.get()) return false;
                        boolean isPure = (verifiedStampValid && verifiedPure) || verifyDag();
                        if (!isPure) {
                            if (negativeCacheEnabled) {
                                verifiedPure = false;
                                verifiedModSize = modSize;
                                verifiedEpoch = epoch;
                                verifiedRev = entityRev;
                            }
                            return false;
                        }
                        if (!Float.isNaN(cachedScale)) cachedScale = Float.NaN;
                        if (!Float.isNaN(cachedPrevScale)) cachedPrevScale = Float.NaN;
                        cachedTickRev = entityRev;
                        cachedTickEpoch = epoch;
                        cachedTickModSize = modSize;
                        verifiedPure = true;
                        verifiedModSize = modSize;
                        verifiedEpoch = epoch;
                        verifiedRev = entityRev;
                    }
                    tickSkips++;
                    return true;
                }
            }
        }

        HardenedCacheModel model = new HardenedCacheModel();
        HardenedCacheModel.Node parent = model.new Node();
        HardenedCacheModel.Node child = model.new Node();
        child.parent = parent;

        // 1. While firstUpdate == true, negative cache MUST NOT be populated, and caching is skipped.
        model.firstUpdate.set(true);
        assertEquals(1.0F, child.getScale(1.0F));
        assertFalse(child.canSkipTick());
        assertEquals(0, child.verifiedRev);
        assertEquals(0, model.dagChecks);

        // Once firstUpdate clears (without any mutator), positive cache populates cleanly.
        model.firstUpdate.set(false);
        assertEquals(1.0F, child.getScale(1.0F));
        assertEquals(1, model.scaleStores);
        assertEquals(1, model.dagChecks);
        assertTrue(child.verifiedPure);

        // Hit does NOT increment scaleStores or re-run DAG validation.
        assertEquals(1.0F, child.getScale(2.0F));
        assertEquals(1, model.scaleHits);
        assertEquals(1, model.scaleStores);
        assertEquals(1, model.dagChecks);

        // 2. While scaleTicks > 0 (transitioning), negative cache MUST NOT be populated.
        child.invalidateEntityScales();
        child.scaleTicks = 2;
        child.pure = false;
        assertEquals(1.5F, child.getScale(1.5F));
        assertEquals(0, child.verifiedRev);
        child.scaleTicks = 0;

        // 3. Steady impure state: first check validates DAG once and records negative stamp; repeats hit neg cache.
        int checksBeforeNeg = model.dagChecks;
        assertEquals(1.7F, child.getScale(1.7F));
        assertEquals(checksBeforeNeg + 1, model.dagChecks);
        assertTrue(child.verifiedRev != 0);
        assertFalse(child.verifiedPure);

        for (int i = 0; i < 5; i++) {
            assertEquals(1.7F + i, child.getScale(1.7F + i));
            assertFalse(child.canSkipTick());
        }
        assertEquals(checksBeforeNeg + 1, model.dagChecks, "Negative cache must avoid re-walking DAG");
        assertEquals(5, model.scaleNegHits);

        // 4. Epoch bump invalidates negative stamp.
        ClientLifecycle.clearNowForTest();
        assertEquals(1.8F, child.getScale(1.8F));
        assertEquals(checksBeforeNeg + 2, model.dagChecks);

        // 5. Modifier size change without revision bump invalidates negative stamp.
        child.modSize = 1;
        assertEquals(1.9F, child.getScale(1.9F));
        assertEquals(checksBeforeNeg + 3, model.dagChecks);

        // 6. Parent mutation invalidates child's negative stamp and lets it become positively cached once pure.
        child.pure = true;
        parent.mutate("setBaseScale");
        assertEquals(0, child.verifiedRev == model.revision.get() ? 1 : 0);
        int storesBefore = model.scaleStores;
        assertEquals(2.0F, child.getScale(2.0F));
        assertEquals(storesBefore + 1, model.scaleStores);
        assertTrue(child.canSkipTick());

        // 7. Every single ScaleData mutator clears cached, tick, and verified stamps and bumps entity revision.
        for (String mutator : ALL_MUTATORS) {
            child.pure = false;
            child.invalidateEntityScales();
            child.getScale(1.0F);
            assertFalse(child.verifiedPure);
            assertNotEquals(0, child.verifiedRev);

            int prevRev = model.revision.get();
            child.pure = true;
            child.mutate(mutator);
            assertEquals(prevRev + 1, model.revision.get(), "Mutator must bump entity revision: " + mutator);
            assertEquals(0, child.cachedRev);
            assertEquals(0, child.cachedTickRev);
            assertEquals(0, child.verifiedRev);
            assertFalse(child.verifiedPure);
            assertTrue(Float.isNaN(child.cachedClientScale));

            int beforeStore = model.scaleStores;
            assertEquals(3.0F, child.getScale(3.0F));
            assertEquals(beforeStore + 1, model.scaleStores, "Should re-cache positively after " + mutator);
        }

        // 8. Disabling pehkuiNegativeCache prevents negative stamp storage and neg hits.
        model.negativeCacheEnabled = false;
        child.pure = false;
        child.invalidateEntityScales();
        int checksNoNeg = model.dagChecks;
        int negHitsBefore = model.scaleNegHits;
        child.getScale(1.0F);
        child.getScale(1.0F);
        assertEquals(checksNoNeg + 2, model.dagChecks);
        assertEquals(negHitsBefore, model.scaleNegHits);
        assertEquals(0, child.verifiedRev);
    }

    @Test
    void earlyReturnHitGuardPreventsDoubleRecordingAndDoubleStoring() {
        // Mirrors PehkuiScaleEntityMixin HEAD -> RETURN weaving when awake$pehkuiHit guards recordScaleData.
        PehkuiClientCache.ConcurrentScaleSlotArray slots = new PehkuiClientCache.ConcurrentScaleSlotArray();
        final class EntityGetFlow {
            boolean pehkuiHit;
            int hits;
            int misses;
            int puts;

            Object getScaleData(int ordinal, Object fallbackValue) {
                Object hit = slots.get(ordinal);
                Object early = null;
                if (hit != null) {
                    hits++;
                    pehkuiHit = true;
                    early = hit;
                }
                Object returned = early != null ? early : fallbackValue;
                onReturn(ordinal, returned);
                return returned;
            }

            void onReturn(int ordinal, Object result) {
                if (pehkuiHit) {
                    pehkuiHit = false;
                    return;
                }
                if (result == null) return;
                misses++;
                if (ordinal >= 0 && slots.get(ordinal) != result) {
                    slots.put(ordinal, result);
                    puts++;
                }
            }
        }

        EntityGetFlow flow = new EntityGetFlow();
        Object data = new Object();

        // Miss populates slot once.
        assertSame(data, flow.getScaleData(2, data));
        assertEquals(0, flow.hits);
        assertEquals(1, flow.misses);
        assertEquals(1, flow.puts);
        assertFalse(flow.pehkuiHit);

        // Subsequent hits increment hits only, never misses or puts, and always clear pehkuiHit.
        for (int i = 0; i < 10; i++) {
            assertSame(data, flow.getScaleData(2, new Object()));
            assertFalse(flow.pehkuiHit);
        }
        assertEquals(10, flow.hits);
        assertEquals(1, flow.misses);
        assertEquals(1, flow.puts);

        // Another ordinal misses cleanly after hits.
        Object other = new Object();
        assertSame(other, flow.getScaleData(3, other));
        assertEquals(10, flow.hits);
        assertEquals(2, flow.misses);
        assertEquals(2, flow.puts);
    }

    @Test
    void scaleTypeAccessProvidesStableOrdinalsAndCachesCallbackCollections() throws Exception {
        final class FakeScaleType implements PehkuiClientCache.ScaleTypeAccess {
            private volatile int ordinal = -1;
            private volatile Collection<?> preTick;
            private volatile Collection<?> postTick;

            @Override public int awake$getOrdinal() { return ordinal; }
            @Override public void awake$setOrdinal(int ordinal) { this.ordinal = ordinal; }
            @Override public Collection<?> awake$getPreTickRef() { return preTick; }
            @Override public void awake$setPreTickRef(Collection<?> preTick) { this.preTick = preTick; }
            @Override public Collection<?> awake$getPostTickRef() { return postTick; }
            @Override public void awake$setPostTickRef(Collection<?> postTick) { this.postTick = postTick; }
        }

        FakeScaleType typeA = new FakeScaleType();
        FakeScaleType typeB = new FakeScaleType();
        Object plainType = new Object();

        assertEquals(-1, PehkuiClientCache.ordinalFor(null));
        int ordA = PehkuiClientCache.ordinalFor(typeA);
        int ordB = PehkuiClientCache.ordinalFor(typeB);
        int ordPlain = PehkuiClientCache.ordinalFor(plainType);
        assertEquals(0, ordA);
        assertEquals(1, ordB);
        assertEquals(2, ordPlain);
        assertEquals(ordA, typeA.awake$getOrdinal());
        assertEquals(ordB, typeB.awake$getOrdinal());

        // Stable across repeated calls and across client epoch bumps.
        ClientLifecycle.clearNowForTest();
        assertEquals(ordA, PehkuiClientCache.ordinalFor(typeA));
        assertEquals(ordB, PehkuiClientCache.ordinalFor(typeB));
        assertEquals(ordPlain, PehkuiClientCache.ordinalFor(plainType));

        // Concurrent ordinal assignment on a fresh ScaleTypeAccess yields one canonical ordinal across threads.
        FakeScaleType sharedType = new FakeScaleType();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return PehkuiClientCache.ordinalFor(sharedType);
                }));
            }
            start.countDown();
            int expectedOrd = futures.get(0).get();
            assertEquals(3, expectedOrd);
            for (Future<Integer> f : futures) {
                assertEquals(expectedOrd, f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        // Cached callback collection references reflect live mutations without re-invoking handles.
        List<Object> preCallbacks = new ArrayList<>();
        List<Object> postCallbacks = new ArrayList<>();
        typeA.awake$setPreTickRef(preCallbacks);
        typeA.awake$setPostTickRef(postCallbacks);

        assertFalse(PehkuiClientCache.hasNoTickCallbacks(null));
        assertTrue(PehkuiClientCache.hasNoTickCallbacks(typeA));

        preCallbacks.add(new Object());
        assertFalse(PehkuiClientCache.hasNoTickCallbacks(typeA));
        preCallbacks.clear();
        assertTrue(PehkuiClientCache.hasNoTickCallbacks(typeA));

        postCallbacks.add(new Object());
        assertFalse(PehkuiClientCache.hasNoTickCallbacks(typeA));
        postCallbacks.clear();
        assertTrue(PehkuiClientCache.hasNoTickCallbacks(typeA));
    }

    @Test
    void lockForReturnsDeterministicStripedLocksAndDiagnosticOverrideTogglesTickSkip() {
        assertNotNull(PehkuiClientCache.lockFor(null));
        Object lock1 = PehkuiClientCache.lockFor(null);
        assertSame(lock1, PehkuiClientCache.lockFor(null));

        AtomicInteger skipChecks = new AtomicInteger();
        PehkuiClientCache.ScaleDataAccess fakeAccess = new PehkuiClientCache.ScaleDataAccess() {
            @Override public boolean awake$isExactScaleDataClass() { return true; }
            @Override public boolean awake$isLocalSteadyState() { return true; }
            @Override public boolean awake$canSkipSteadyClientTick() {
                skipChecks.incrementAndGet();
                return true;
            }
            @Override public Entity awake$getOwnerEntity() { return null; }
            @Override public SortedSet<?> awake$getBaseValueModifiers() { return new TreeSet<>(); }
            @Override public Object awake$getScaleTypeObj() { return null; }
        };

        assertFalse(PehkuiClientCache.canSkipClientTickScale(null));
        assertFalse(PehkuiClientCache.canSkipClientTickScale(new Object()));

        int prevMask = AwakeConfig.diagnosticTickMask;
        try {
            AwakeConfig.diagnosticTickMask = AwakeConfig.TICK_MASK_ALL;
            assertTrue(AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI));
            assertTrue(PehkuiClientCache.canSkipClientTickScale(fakeAccess));
            assertEquals(1, skipChecks.get());

            // Clearing TICK_PEHKUI toggles diagnosticEnabled off when diagnostics mode is enabled,
            // and is safely ignored when diagnostics mode is disabled.
            AwakeConfig.diagnosticTickMask = AwakeConfig.TICK_MASK_ALL & ~AwakeConfig.TICK_PEHKUI;
            boolean expected = !AwakeConfig.INSTANCE.diagnostics;
            assertEquals(expected, AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI));
            assertEquals(expected, PehkuiClientCache.canSkipClientTickScale(fakeAccess));
            assertEquals(expected ? 2 : 1, skipChecks.get());
        } finally {
            AwakeConfig.diagnosticTickMask = prevMask;
        }
    }
}
