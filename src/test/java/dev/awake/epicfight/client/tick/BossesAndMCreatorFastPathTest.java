// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.event.TickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class BossesAndMCreatorFastPathTest {
    private static final class TrackingStackView implements MCreatorTickFastPath.StackView {
        final boolean empty;
        final boolean geo;
        CompoundTag tag;
        boolean getTagCalled;

        TrackingStackView(boolean empty, boolean geo, CompoundTag tag) {
            this.empty = empty;
            this.geo = geo;
            this.tag = tag;
        }

        @Override public boolean isEmpty() { return empty; }
        @Override public boolean isGeoItem() { return geo; }
        @Override public boolean hasTag() { return tag != null && !tag.isEmpty(); }
        @Override public CompoundTag getTag() {
            getTagCalled = true;
            return tag;
        }
    }

    @AfterEach
    void cleanup() {
        TickGuards.setRenderThreadCheckForTest(null);
        TickGuards.setModVersionsForTest(null);
        BossesUnleashedFastPath.resetForTest();
        MCreatorTickFastPath.resetForTest();
    }

    @Test
    void bossesUnleashedRejectsNonDashOnlyOnRenderThread() throws Exception {
        var ctor = Capability.class.getDeclaredConstructor(String.class);
        ctor.setAccessible(true);
        Capability<?> dash = ctor.newInstance("test:dash");
        Capability<?> other = ctor.newInstance("test:curios");

        // Render thread: non-DASH -> empty, DASH -> pass-through.
        assertTrue(BossesUnleashedFastPath.shouldReturnEmpty(other, dash, true));
        assertFalse(BossesUnleashedFastPath.shouldReturnEmpty(dash, dash, true));

        // Non-render (server) thread: NEVER intercept.
        assertFalse(BossesUnleashedFastPath.shouldReturnEmpty(other, dash, false));
        assertFalse(BossesUnleashedFastPath.shouldReturnEmpty(dash, dash, false));

        // Uninitialized DASH token: fail-safe pass-through.
        assertFalse(BossesUnleashedFastPath.shouldReturnEmpty(other, null, true));
    }

    @Test
    void itemAnimationFactoryNeverMutatesTaglessGeoStacksAndRespectsPhaseAndThread() {
        TrackingStackView empty = new TrackingStackView(true, false, null);
        TrackingStackView nonGeo = new TrackingStackView(false, false, null);
        TrackingStackView taglessGeo = new TrackingStackView(false, true, null);

        CompoundTag emptyAnimTag = new CompoundTag();
        emptyAnimTag.putString("geckoAnim", "");
        TrackingStackView emptyAnimGeo = new TrackingStackView(false, true, emptyAnimTag);

        CompoundTag activeAnimTag = new CompoundTag();
        activeAnimTag.putString("geckoAnim", "attack_swing");
        TrackingStackView activeAnimGeo = new TrackingStackView(false, true, activeAnimTag);

        // Non-Geo items skipped on START and END.
        assertTrue(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, true, nonGeo, empty));
        assertTrue(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.END, true, nonGeo, empty));

        // Tagless GeoItem skipped WITHOUT reading/creating tag!
        assertTrue(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, true, taglessGeo, empty));
        assertFalse(taglessGeo.hasTag(), "Tagless stack must remain tagless");
        assertNull(taglessGeo.tag, "No CompoundTag may be allocated on a tagless stack");
        assertFalse(taglessGeo.getTagCalled, "getTag() must not be called when hasTag() is false");

        // GeoItem with empty geckoAnim skipped.
        assertTrue(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, true, emptyAnimGeo, empty));

        // GeoItem with active geckoAnim in mainhand or offhand MUST run on START, skipped on END.
        assertFalse(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, true, activeAnimGeo, empty));
        assertFalse(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, true, empty, activeAnimGeo));
        assertTrue(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.END, true, activeAnimGeo, empty));

        // Server/non-render thread MUST NEVER skip.
        assertFalse(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.START, false, nonGeo, empty));
        assertFalse(MCreatorTickFastPath.shouldSkipAnimatedItems(TickEvent.Phase.END, false, nonGeo, empty));
    }

    @Test
    void mcreatorFastPathBytecodeNeverCallsGetOrCreateTag() throws Exception {
        AtomicBoolean sawGetOrCreateTag = new AtomicBoolean(false);
        List<String> itemStackCalls = new ArrayList<>();
        new ClassReader("dev.awake.epicfight.client.tick.MCreatorTickFastPath").accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mName, String mDesc, boolean isInterface) {
                        if ("net/minecraft/world/item/ItemStack".equals(owner)) {
                            itemStackCalls.add(mName);
                            if ("getOrCreateTag".equals(mName) || "m_41784_".equals(mName)) {
                                sawGetOrCreateTag.set(true);
                            }
                        }
                    }
                };
            }
        }, 0);

        assertFalse(sawGetOrCreateTag.get(), "MCreatorTickFastPath must NEVER invoke ItemStack.getOrCreateTag()");
        int hasTagIdx = itemStackCalls.indexOf("hasTag");
        int getTagIdx = itemStackCalls.indexOf("getTag");
        assertTrue(hasTagIdx >= 0 && getTagIdx > hasTagIdx,
                "Expected ItemStack.hasTag() checked before ItemStack.getTag(), calls=" + itemStackCalls);
    }

    @Test
    void versionPinsMatchExactInstalledVersionsAndRejectMismatches() {
        TickGuards.setModVersionsForTest(Map.ofEntries(
                Map.entry("embeddium", "0.3.31+mc1.20.1"),
                Map.entry("accessories", "1.0.0-beta49+1.20.1"),
                Map.entry("traveloptics", "6.3.0-1.20.1"),
                Map.entry("curios", "5.14.1+1.20.1"),
                Map.entry("icarus", "2.14.1"),
                Map.entry("kaleidoscope_tavern", "1.2.0-forge+mc1.20.1"),
                Map.entry("sophisticatedbackpacks", "3.26.19.2239"),
                Map.entry("bossesunleashed", "1.0.4"),
                Map.entry("theinkarena", "1.3.1"),
                Map.entry("mofus_better_end_", "1.0.0"),
                Map.entry("pehkui", "3.8.2+1.20.1-forge"),
                Map.entry("origins", "1.20.1-1.10.0.9"),
                Map.entry("apoli", "1.20.1-2.9.0.8")
        ));

        assertTrue(AccessoriesFastPath.isVersionCompatible());
        assertTrue(CuriosIcarusFastPath.isCuriosVersionCompatible());
        assertTrue(CuriosIcarusFastPath.isIcarusVersionCompatible());
        assertTrue(CuriosIcarusFastPath.isTravelOpticsVersionCompatible());
        assertTrue(CuriosIcarusFastPath.isKaleidoscopeTavernVersionCompatible());
        assertTrue(SophisticatedBackpacksFastPath.isVersionCompatible());
        assertTrue(BossesUnleashedFastPath.isVersionCompatible());
        assertTrue(MCreatorTickFastPath.isInkArenaCompatible());
        assertTrue(MCreatorTickFastPath.isMofuCompatible());
        assertTrue(PehkuiClientCache.isVersionCompatible());
        assertTrue(ApoliClientFastPath.isVersionCompatible());

        // Prefix boundary guard: 3.8.20 must NOT match 3.8.2!
        assertFalse(TickGuards.versionMatches("3.8.20+1.20.1-forge", "3.8.2"));
        assertFalse(TickGuards.versionMatches("1.0.40", "1.0.4"));
        assertFalse(TickGuards.versionMatches(null, "1.0.4"));

        // Cached version helpers still honor dynamic test overrides.
        TickGuards.setModVersionsForTest(Map.of(
                "accessories", "9.9.9",
                "kaleidoscope_tavern", "9.9.9",
                "sophisticatedbackpacks", "9.9.9",
                "theinkarena", "9.9.9"));
        assertFalse(AccessoriesFastPath.isVersionCompatible());
        assertFalse(CuriosIcarusFastPath.isKaleidoscopeTavernVersionCompatible());
        assertFalse(SophisticatedBackpacksFastPath.isVersionCompatible());
        assertFalse(MCreatorTickFastPath.isInkArenaCompatible());
    }

    @Test
    void versionCacheRetriesUnavailableLookupsAndTracksOwner() {
        Object first = new Object();
        Object second = new Object();
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.BiFunction<Object, String, String> lookup = (owner, id) -> {
            int call = calls.incrementAndGet();
            if (call == 1) throw new IllegalStateException();
            if (call == 2) return null;
            return owner == first ? "1.0" : "2.0";
        };
        assertNull(TickGuards.cachedVersion(null, "test", lookup));
        assertNull(TickGuards.cachedVersion(first, "test", lookup));
        assertNull(TickGuards.cachedVersion(first, "test", lookup));
        assertEquals("1.0", TickGuards.cachedVersion(first, "test", lookup));
        assertEquals("1.0", TickGuards.cachedVersion(first, "test", lookup));
        assertEquals(3, calls.get());
        assertEquals("2.0", TickGuards.cachedVersion(second, "test", lookup));
        assertEquals(4, calls.get());
        TickGuards.setModVersionsForTest(Map.of("test", "override"));
        assertEquals("override", TickGuards.modVersion("test"));
        TickGuards.setModVersionsForTest(Map.of());
        assertNull(TickGuards.modVersion("test"));
    }

    @Test
    void tickFastPathsContainZeroReflectiveInvokeFieldGetOrConstructorCalls() throws Exception {
        List<String> classes = List.of(
                "dev.awake.epicfight.client.tick.AccessoriesFastPath",
                "dev.awake.epicfight.client.tick.CuriosIcarusFastPath",
                "dev.awake.epicfight.client.tick.SophisticatedBackpacksFastPath",
                "dev.awake.epicfight.client.tick.ApoliClientFastPath",
                "dev.awake.epicfight.client.tick.BossesUnleashedFastPath",
                "dev.awake.epicfight.client.tick.MCreatorTickFastPath",
                "dev.awake.epicfight.client.tick.AnimateTickBiomeGuard"
        );
        List<String> violations = new ArrayList<>();
        for (String cls : classes) {
            new ClassReader(cls).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String mName, String descriptor, String signature, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean isInterface) {
                            if (("java/lang/reflect/Method".equals(owner) && "invoke".equals(name))
                                    || ("java/lang/reflect/Field".equals(owner) && "get".equals(name))
                                    || ("java/lang/reflect/Constructor".equals(owner) && "newInstance".equals(name))) {
                                violations.add(cls + "#" + mName + " -> " + owner + "." + name);
                            }
                        }
                    };
                }
            }, 0);
        }
        assertTrue(violations.isEmpty(), "Found banned reflective calls: " + violations);
    }
}
