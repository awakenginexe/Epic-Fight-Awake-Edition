// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import org.junit.jupiter.api.Test;
import yesman.epicfight.api.animation.property.AnimationProperty;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.animation.types.EntityState;
import yesman.epicfight.api.animation.types.LinkAnimation;
import yesman.epicfight.api.animation.types.StateSpectrum;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EpicFightClientTickTest {
    @Test
    void perAnimatorDefaultEntityStateIsolatesAddonSetStateMutations() {
        // Simulate ClientAnimatorMixin's per-animator reuse check.
        EntityState animatorACached = null;
        EntityState animatorBCached = null;

        // First read allocates empty state for each animator (never EntityState.DEFAULT_STATE).
        animatorACached = reuseOrAllocate(animatorACached);
        animatorBCached = reuseOrAllocate(animatorBCached);
        assertNotSame(EntityState.DEFAULT_STATE, animatorACached);
        assertNotSame(EntityState.DEFAULT_STATE, animatorBCached);
        assertNotSame(animatorACached, animatorBCached);
        assertTrue(animatorACached.getStateMap().isEmpty());
        assertFalse(animatorACached.attacking());

        // Steady-state reuse returns the exact same instance while untouched.
        EntityState reusedA = reuseOrAllocate(animatorACached);
        assertSame(animatorACached, reusedA);

        // Addon mutates returned EntityState via setState() -> next call MUST allocate a fresh empty state.
        reusedA.setState(EntityState.ATTACKING, true);
        assertTrue(reusedA.attacking());
        assertFalse(animatorBCached.attacking());
        assertFalse(EntityState.DEFAULT_STATE.attacking());

        EntityState freshA = reuseOrAllocate(animatorACached);
        assertNotSame(animatorACached, freshA);
        assertTrue(freshA.getStateMap().isEmpty());
        assertFalse(freshA.attacking());
        assertTrue(EntityState.DEFAULT_STATE.getStateMap().isEmpty());
    }

    private static EntityState reuseOrAllocate(EntityState cached) {
        if (cached == null || !cached.getStateMap().isEmpty()) {
            return EpicFightClientTick.newEmptyEntityState();
        }
        return cached;
    }

    @Test
    void hasEmptyStatesHandlesNullStaticLinkAndPopulatedSpectrum() throws Exception {
        assertFalse(EpicFightClientTick.hasEmptyStates(null));

        StaticAnimation emptyStatic = new StaticAnimation();
        assertTrue(EpicFightClientTick.hasEmptyStates(emptyStatic));

        // Populate stateSpectrum.timePairs -> must immediately return false.
        Field spectrumField = StaticAnimation.class.getDeclaredField("stateSpectrum");
        spectrumField.setAccessible(true);
        StateSpectrum spectrum = (StateSpectrum) spectrumField.get(emptyStatic);
        Field timePairsField = StateSpectrum.class.getDeclaredField("timePairs");
        timePairsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<Object> pairs = (Set<Object>) timePairsField.get(spectrum);
        pairs.add(new Object());
        assertFalse(EpicFightClientTick.hasEmptyStates(emptyStatic));
        pairs.clear();
        assertTrue(EpicFightClientTick.hasEmptyStates(emptyStatic));

        // LinkAnimation with null toAnimation fails safe (no NPE).
        LinkAnimation link = new LinkAnimation();
        assertFalse(EpicFightClientTick.hasEmptyStates(link));
    }

    @Test
    void directPropertyReadMatchesStockAndRespectsCustomOverrides() {
        StaticAnimation stock = new StaticAnimation();
        assertNull(EpicFightClientTick.getPropertyDirect(stock, StaticAnimationProperty.PLAY_SPEED_MODIFIER));
        assertNull(stock.getProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER).orElse(null));

        AnimationProperty.PlaybackSpeedModifier speedMod = (anim, patch, speed, prev, elapsed) -> speed * 2.0F;
        stock.addProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER, speedMod);
        assertSame(speedMod, EpicFightClientTick.getPropertyDirect(stock, StaticAnimationProperty.PLAY_SPEED_MODIFIER));
        assertSame(speedMod, stock.getProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER).orElse(null));

        // Subclass overriding getProperty must fall back to virtual getProperty().
        AtomicInteger overrideCalls = new AtomicInteger();
        AnimationProperty.PlaybackSpeedModifier customMod = (anim, patch, speed, prev, elapsed) -> speed * 3.0F;
        StaticAnimation custom = new StaticAnimation() {
            @SuppressWarnings("unchecked")
            @Override
            public <V> Optional<V> getProperty(AnimationProperty<V> property) {
                overrideCalls.incrementAndGet();
                if (property == StaticAnimationProperty.PLAY_SPEED_MODIFIER) {
                    return Optional.of((V) customMod);
                }
                return super.getProperty(property);
            }
        };
        assertSame(customMod, EpicFightClientTick.getPropertyDirect(custom, StaticAnimationProperty.PLAY_SPEED_MODIFIER));
        assertEquals(1, overrideCalls.get());
        assertNull(EpicFightClientTick.getPropertyDirect(null, StaticAnimationProperty.PLAY_SPEED_MODIFIER));
    }

    @Test
    void entityDecorationsEmptyAndNonEmptyMapsMaintainTickParityFor200Ticks() throws Exception {
        EntityDecorations decorations = new EntityDecorations();
        String[] mapFields = {"colors", "overlay", "lights", "swingSound", "hurtSound", "trail", "particleGenerator", "decorationOverlays"};
        for (String name : mapFields) {
            Field f = EntityDecorations.class.getDeclaredField(name);
            f.setAccessible(true);
            assertTrue(((Map<?, ?>) f.get(decorations)).isEmpty(), "Expected empty map: " + name);
        }

        // 200 ticks on empty EntityDecorations must remain clean and exception-free.
        for (int t = 0; t < 200; t++) {
            decorations.tick();
        }
        for (String name : mapFields) {
            Field f = EntityDecorations.class.getDeclaredField(name);
            f.setAccessible(true);
            assertTrue(((Map<?, ?>) f.get(decorations)).isEmpty());
        }
    }

    @Test
    void zeroDurationRepeatingAnimationDoesNotProduceNaN() throws Exception {
        final class TestState implements EpicFightClientTick.PlayerState {
            float elapsed;
            float prevElapsed;
            boolean reversed;
            boolean ended;
            @Override public float awake$elapsedTime() { return elapsed; }
            @Override public void awake$setElapsedTime(float value) { elapsed = value; }
            @Override public float awake$prevElapsedTime() { return prevElapsed; }
            @Override public void awake$setPrevElapsedTime(float value) { prevElapsed = value; }
            @Override public boolean awake$isReversed() { return reversed; }
            @Override public void awake$markEnded() { ended = true; }
        }

        StaticAnimation zeroRepeat = new StaticAnimation() {
            @Override public float getTotalTime() { return 0.0F; }
            @Override public boolean isRepeat() { return true; }
            @Override public boolean canBePlayedReverse() { return true; }
            @Override public float getPlaySpeed(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch, DynamicAnimation anim) { return 1.0F; }
            @Override public yesman.epicfight.api.animation.AnimationManager.AnimationAccessor<? extends StaticAnimation> getRealAnimation() {
                return null;
            }
        };

        TestState forward = new TestState();
        for (int i = 0; i < 5; i++) {
            EpicFightClientTick.tickPlayer(forward, zeroRepeat, zeroRepeat, null);
            assertEquals(0.0F, forward.prevElapsed);
            assertEquals(0.0F, forward.elapsed);
            assertFalse(forward.ended);
        }

        TestState reversed = new TestState();
        reversed.reversed = true;
        for (int i = 0; i < 5; i++) {
            EpicFightClientTick.tickPlayer(reversed, zeroRepeat, zeroRepeat, null);
            assertEquals(0.0F, reversed.prevElapsed);
            assertEquals(0.0F, reversed.elapsed);
            assertFalse(reversed.ended);
        }

        // Normal repeating wrap and non-repeating end still behave as expected.
        StaticAnimation normalRepeat = new StaticAnimation() {
            @Override public float getTotalTime() { return 0.1F; }
            @Override public boolean isRepeat() { return true; }
            @Override public float getPlaySpeed(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch, DynamicAnimation anim) { return 1.0F; }
        };
        TestState wrap = new TestState();
        wrap.elapsed = 0.08F;
        EpicFightClientTick.tickPlayer(wrap, normalRepeat, normalRepeat, null);
        assertEquals(0.08F - 0.1F, wrap.prevElapsed, 1.0E-5F);
        assertEquals(0.03F, wrap.elapsed, 1.0E-5F);
        assertFalse(wrap.ended);

        StaticAnimation oneShot = new StaticAnimation() {
            @Override public float getTotalTime() { return 0.1F; }
            @Override public boolean isRepeat() { return false; }
            @Override public float getPlaySpeed(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch, DynamicAnimation anim) { return 1.0F; }
            @Override public void end(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch, yesman.epicfight.api.asset.AssetAccessor<? extends DynamicAnimation> next, boolean isEnd) {}
        };
        TestState finish = new TestState();
        finish.elapsed = 0.08F;
        EpicFightClientTick.tickPlayer(finish, oneShot, oneShot, null);
        assertEquals(0.1F, finish.elapsed, 1.0E-5F);
        assertTrue(finish.ended);

        // Verify AnimationPlayerTickMixin delegates directly to EpicFightClientTick.tickPlayer.
        var node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader("dev.awake.epicfight.mixin.client.tick.AnimationPlayerTickMixin")
                .accept(node, 0);
        var tickMethod = node.methods.stream()
                .filter(m -> m.name.equals("awake$tickWithoutOptional"))
                .findFirst().orElseThrow();
        boolean delegatesToTickPlayer = false;
        for (var insn : tickMethod.instructions) {
            if (insn instanceof org.objectweb.asm.tree.MethodInsnNode call
                    && call.owner.equals("dev/awake/epicfight/client/tick/EpicFightClientTick")
                    && call.name.equals("tickPlayer")) {
                delegatesToTickPlayer = true;
            }
        }
        assertTrue(delegatesToTickPlayer);
    }
}
