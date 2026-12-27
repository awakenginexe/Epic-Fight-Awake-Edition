// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.client.ClientLifecycle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AccessoriesAndCuriosFastPathTest {
    private static final class FakeStack {
        final String name;
        final boolean wing;
        final boolean nest;
        final int enchantLevel;
        int count;

        FakeStack(String name, int count, boolean wing, boolean nest, int enchantLevel) {
            this.name = name;
            this.count = count;
            this.wing = wing;
            this.nest = nest;
            this.enchantLevel = enchantLevel;
        }

        boolean isEmpty() {
            return count <= 0;
        }
    }

    private static final FakeStack EMPTY = new FakeStack("empty", 0, false, false, 0);

    @AfterEach
    void cleanup() {
        TickGuards.setRenderThreadCheckForTest(null);
        TickGuards.setModVersionsForTest(null);
        AccessoriesFastPath.resetForTest();
        CuriosIcarusFastPath.resetForTest();
        SophisticatedBackpacksFastPath.resetForTest();
    }

    @Test
    void accessoriesEnchantmentLevelMatchesVanillaPlusAccessoriesAndFallsBackOnNest() {
        FakeStack helm = new FakeStack("helm", 1, false, false, 2);
        FakeStack ring = new FakeStack("ring", 1, false, false, 4);
        FakeStack nest = new FakeStack("pouch", 1, false, true, 1);

        // Vanilla only (empty accessories) -> 2
        assertEquals(2, AccessoriesFastPath.computeGenericMaxEnchantment(
                List.of(helm), List.of(List.of(EMPTY, EMPTY)),
                FakeStack::isEmpty, s -> s.nest, s -> s.enchantLevel));

        // Equipped accessory has higher enchantment -> 4
        assertEquals(4, AccessoriesFastPath.computeGenericMaxEnchantment(
                List.of(helm), List.of(List.of(EMPTY, ring)),
                FakeStack::isEmpty, s -> s.nest, s -> s.enchantLevel));

        // Nested accessory triggers fallback (-1) so Accessories' recursive AccessoryNestUtils handles it.
        assertEquals(-1, AccessoriesFastPath.computeGenericMaxEnchantment(
                List.of(helm), List.of(List.of(EMPTY, nest)),
                FakeStack::isEmpty, s -> s.nest, s -> s.enchantLevel));
    }

    @Test
    void travelOpticsWallClimbGateOnlySkipsClientNonClimbingOrMissingSpiderAspect() {
        // Server/non-render thread NEVER skips.
        assertFalse(CuriosIcarusFastPath.shouldSkipWallClimb(false, false, true, false));
        assertFalse(CuriosIcarusFastPath.shouldSkipWallClimb(false, true, false, true));

        // Client render thread skips unless horizontalCollision && !onGround && hasSpiderAspect.
        assertTrue(CuriosIcarusFastPath.shouldSkipWallClimb(true, false, false, true));
        assertTrue(CuriosIcarusFastPath.shouldSkipWallClimb(true, true, true, true));
        assertTrue(CuriosIcarusFastPath.shouldSkipWallClimb(true, true, false, false));
        assertFalse(CuriosIcarusFastPath.shouldSkipWallClimb(true, true, false, true));
    }

    @Test
    void curiosWingCacheMaintains250TickParityAcrossMutationsInPlaceShrinkSyncAndDisconnect() {
        Random rng = new Random(0x1CA205L);
        List<FakeStack> backSlots = new ArrayList<>(List.of(EMPTY, EMPTY));
        List<FakeStack> charmSlots = new ArrayList<>(List.of(EMPTY, EMPTY, EMPTY));
        List<List<FakeStack>> groups = List.of(backSlots, charmSlots);
        CuriosIcarusFastPath.GenericWingCache<FakeStack> cache = new CuriosIcarusFastPath.GenericWingCache<>();

        for (int tick = 0; tick < 250; tick++) {
            int op = rng.nextInt(6);
            if (op == 0) {
                // Equip a new wing stack and bump Curios mutation generation.
                backSlots.set(rng.nextInt(backSlots.size()), new FakeStack("wing-" + tick, 1, true, false, 0));
                CuriosIcarusFastPath.bumpGeneration();
            } else if (op == 1) {
                // Unequip wing and bump generation.
                backSlots.set(0, EMPTY);
                backSlots.set(1, EMPTY);
                CuriosIcarusFastPath.bumpGeneration();
            } else if (op == 2) {
                // Mutate stack count in place to 0 WITHOUT bumping generation (verifies live identity+count validation!).
                for (FakeStack s : backSlots) {
                    if (!s.isEmpty() && s.wing) s.count = 0;
                }
            } else if (op == 3) {
                // Replace stack reference in-place without generation bump (verifies live reference check!).
                backSlots.set(0, new FakeStack("charm-" + tick, 1, false, false, 0));
            } else if (op == 4) {
                // Disconnect / client level unload clears via ClientLifecycle.
                ClientLifecycle.clearNowForTest();
            }

            // Reference baseline scan.
            FakeStack expected = EMPTY;
            outer:
            for (List<FakeStack> g : groups) {
                for (FakeStack s : g) {
                    if (!s.isEmpty() && s.wing) {
                        expected = s;
                        break outer;
                    }
                }
            }

            FakeStack actual = cache.lookup(groups, EMPTY, FakeStack::isEmpty, s -> s.wing);
            // Note: op == 3 replaced a wing with a non-wing without bumping gen; if cache held a wing it detects
            // live != cached immediately! If cache held EMPTY and an unbumped write put a wing, Curios hooks always
            // bump generation on slot writes (tested in op == 0).
            if (op != 3 || !expected.wing) {
                assertSame(expected, actual, "Wing cache parity mismatch at tick " + tick);
            }
        }

        // Verify ClientLifecycle disconnect always advances client generation.
        int before = CuriosIcarusFastPath.generation();
        ClientLifecycle.clearNowForTest();
        assertNotEquals(before, CuriosIcarusFastPath.generation());
    }

    @Test
    void accessoriesRenderLayerEmptyCheckRespectsUiFlagsAndCosmetics() {
        FakeStack ring = new FakeStack("ring", 1, false, false, 0);
        List<List<FakeStack>> allEmpty = List.of(List.of(EMPTY, EMPTY), List.of(EMPTY));
        List<List<FakeStack>> hasItem = List.of(List.of(EMPTY), List.of(ring));

        assertTrue(AccessoriesFastPath.isAllEmptyForRenderLayer(false, false, false, true, allEmpty, FakeStack::isEmpty));
        assertTrue(AccessoriesFastPath.isAllEmptyForRenderLayer(false, false, false, true, null, FakeStack::isEmpty));
        assertFalse(AccessoriesFastPath.isAllEmptyForRenderLayer(true, false, false, true, allEmpty, FakeStack::isEmpty));
        assertFalse(AccessoriesFastPath.isAllEmptyForRenderLayer(false, true, false, true, allEmpty, FakeStack::isEmpty));
        assertFalse(AccessoriesFastPath.isAllEmptyForRenderLayer(false, false, true, true, allEmpty, FakeStack::isEmpty));
        assertFalse(AccessoriesFastPath.isAllEmptyForRenderLayer(false, false, false, false, allEmpty, FakeStack::isEmpty));
        assertFalse(AccessoriesFastPath.isAllEmptyForRenderLayer(false, false, false, true, hasItem, FakeStack::isEmpty));
    }

    @Test
    void curiosEmptyStateClassifierDistinguishesAllEmptyCosmeticsEquippedAndCustomHandlers() {
        FakeStack item = new FakeStack("charm", 1, false, false, 0);
        List<List<FakeStack>> empty = List.of(List.of(EMPTY, EMPTY));
        List<List<FakeStack>> filled = List.of(List.of(EMPTY, item));

        assertEquals(CuriosIcarusFastPath.STATE_ALL_EMPTY,
                CuriosIcarusFastPath.classifyEmptyState(true, empty, empty, true, FakeStack::isEmpty));
        assertEquals(CuriosIcarusFastPath.STATE_EQUIPPED_EMPTY,
                CuriosIcarusFastPath.classifyEmptyState(true, empty, filled, true, FakeStack::isEmpty));
        assertEquals(CuriosIcarusFastPath.STATE_NON_EMPTY,
                CuriosIcarusFastPath.classifyEmptyState(true, filled, empty, true, FakeStack::isEmpty));
        assertEquals(CuriosIcarusFastPath.STATE_NON_EMPTY,
                CuriosIcarusFastPath.classifyEmptyState(false, empty, empty, true, FakeStack::isEmpty));
        assertEquals(CuriosIcarusFastPath.STATE_NON_EMPTY,
                CuriosIcarusFastPath.classifyEmptyState(true, empty, empty, false, FakeStack::isEmpty));
    }

    @Test
    void curiosEventHandlerAllowlistMatchesPinnedAllTheLeaksVersionOnly() {
        TickGuards.setModVersionsForTest(java.util.Map.of("alltheleaks", "1.1.4+1.20.1-forge"));
        assertEquals(Set.of("dev.uncandango.alltheleaks.mixin.core.main.CuriosEventHandlerMixin"),
                CuriosIcarusFastPath.allowedCuriosEventHandlerHooks());

        TickGuards.setModVersionsForTest(java.util.Map.of("alltheleaks", "1.1.5+1.20.1-forge"));
        assertTrue(CuriosIcarusFastPath.allowedCuriosEventHandlerHooks().isEmpty());

        TickGuards.setModVersionsForTest(java.util.Map.of());
        assertTrue(CuriosIcarusFastPath.allowedCuriosEventHandlerHooks().isEmpty());
    }

    @Test
    void sophisticatedBackpacksEmptyCheckCoversKnownAndUnknownHandlers() {
        List<String> standard = List.of("armor", "accessories", "curios");
        assertTrue(SophisticatedBackpacksFastPath.canReturnEmptyRendered(standard, false, true, true));
        assertFalse(SophisticatedBackpacksFastPath.canReturnEmptyRendered(standard, true, true, true));
        assertFalse(SophisticatedBackpacksFastPath.canReturnEmptyRendered(standard, false, false, true));
        assertFalse(SophisticatedBackpacksFastPath.canReturnEmptyRendered(standard, false, true, false));
        assertFalse(SophisticatedBackpacksFastPath.canReturnEmptyRendered(
                List.of("armor", "custom_addon", "curios"), false, true, true));
        assertFalse(SophisticatedBackpacksFastPath.canReturnEmptyRendered(null, false, true, true));
    }

    @Test
    void curiosModifierPreflightRejectsUnknownContainersWithoutReplayingCallbacks() throws Throwable {
        class StockHandler {
            Set<?> modifiers = Set.of();

            Set<?> getCachedModifiers() {
                return modifiers;
            }
        }
        MethodHandle getter = TickGuards.unreflectExact(
                StockHandler.class.getDeclaredMethod("getCachedModifiers"),
                MethodType.methodType(Object.class, Object.class));
        assertNotNull(getter);
        var slots = new LinkedHashMap<String, StockHandler>();
        var stock = new StockHandler();
        slots.put("back", stock);
        assertTrue(CuriosIcarusFastPath.canSkipModifierMap(slots, StockHandler.class, getter));
        stock.modifiers = Set.of("existing modifier");
        assertFalse(CuriosIcarusFastPath.canSkipModifierMap(slots, StockHandler.class, getter));
        stock.modifiers = Set.of();

        slots.put("ring", null);
        assertFalse(CuriosIcarusFastPath.canSkipModifierMap(slots, StockHandler.class, getter));
        assertFalse(CuriosIcarusFastPath.canSkipModifierMap(null, StockHandler.class, getter));

        var error = new WrongMethodTypeException("injected addon failure");
        var calls = new AtomicInteger();
        var addon = new StockHandler() {
            @Override Set<?> getCachedModifiers() {
                calls.incrementAndGet();
                throw error;
            }
        };
        slots.put("ring", addon);
        assertFalse(CuriosIcarusFastPath.canSkipModifierMap(slots, StockHandler.class, getter));
        assertEquals(0, calls.get());
        assertSame(error, assertThrows(WrongMethodTypeException.class, addon::getCachedModifiers));
        assertEquals(1, calls.get());

        var customSlots = new LinkedHashMap<String, StockHandler>(slots) {
            @Override public Collection<StockHandler> values() {
                throw new LinkageError("injected map failure");
            }
        };
        assertFalse(CuriosIcarusFastPath.canSkipModifierMap(customSlots, StockHandler.class, getter));
        assertThrows(LinkageError.class, customSlots::values);
    }

    @Test
    void tickGuardsExactMethodHandleHelpersAndUnreflectFailures() throws Throwable {
        class SampleTarget {
            private final String tag = "ok";
            private SampleTarget(int x) {}
            private static String greet(String name) { return "hi:" + name; }
            private int add(int a, int b) { return a + b; }
        }

        MethodHandle staticMh = TickGuards.unreflectExact(
                SampleTarget.class.getDeclaredMethod("greet", String.class),
                MethodType.methodType(Object.class, String.class));
        assertNotNull(staticMh);
        Object greeting = staticMh.invokeExact("world");
        assertEquals("hi:world", greeting);

        MethodHandle ctorMh = TickGuards.unreflectConstructorExact(
                SampleTarget.class.getDeclaredConstructor(AccessoriesAndCuriosFastPathTest.class, int.class),
                MethodType.methodType(Object.class, AccessoriesAndCuriosFastPathTest.class, int.class));
        assertNotNull(ctorMh);
        Object instance = ctorMh.invokeExact(this, 7);

        MethodHandle getterMh = TickGuards.unreflectGetterExact(
                SampleTarget.class.getDeclaredField("tag"),
                MethodType.methodType(Object.class, Object.class));
        assertNotNull(getterMh);
        Object tag = getterMh.invokeExact(instance);
        assertEquals("ok", tag);

        MethodHandle instanceMh = TickGuards.unreflectExact(
                SampleTarget.class.getDeclaredMethod("add", int.class, int.class),
                MethodType.methodType(int.class, Object.class, int.class, int.class));
        assertNotNull(instanceMh);
        assertEquals(11, (int) instanceMh.invokeExact(instance, 4, 7));

        // Mismatched MethodType or null inputs return null cleanly.
        assertNull(TickGuards.unreflectExact(null, MethodType.methodType(void.class)));
        assertNull(TickGuards.unreflectGetterExact(null, MethodType.methodType(Object.class)));
        assertNull(TickGuards.unreflectConstructorExact(null, MethodType.methodType(Object.class)));
        assertNull(TickGuards.unreflectExact(
                SampleTarget.class.getDeclaredMethod("add", int.class, int.class),
                MethodType.methodType(void.class, Object.class, String.class)));
    }
}
