// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ApprenticeCodexGuardsTest {
    private static class FakeScrollcasterGauntlet {}
    private static final class FakeScrollcasterGauntletSub extends FakeScrollcasterGauntlet {}
    private static class FakeSpellchargedGreatsword {}
    private static final class FakeSpellchargedGreatswordSub extends FakeSpellchargedGreatsword {}
    private static final class PlainItem {}

    private record FakeStack(boolean empty, Object item, boolean hasTag, int remainingTicks) {}

    @Test
    void gauntletTypeGuardMatchesUpstreamAndSkipsCapabilityQueriesForNonGauntletHands() {
        Object air = new PlainItem();
        Object sword = new PlainItem();
        Object gauntlet = new FakeScrollcasterGauntlet();
        Object subGauntlet = new FakeScrollcasterGauntletSub();
        List<Object> items = List.of(air, sword, gauntlet, subGauntlet);

        for (Object main : items) {
            for (Object off : items) {
                for (boolean disabledByMainhand : new boolean[]{false, true}) {
                    for (boolean offhandEmpty : new boolean[]{false, true}) {
                        for (boolean offhandValid : new boolean[]{false, true}) {
                            // Upstream reference result (empty = null sentinel)
                            Object expected = referenceGauntletExtraOffhand(
                                    main, off, disabledByMainhand, offhandEmpty, offhandValid);

                            AtomicInteger capabilityChecks = new AtomicInteger();
                            Object actual;
                            if (ApprenticeCodexGuards.shouldSkipGauntlet(FakeScrollcasterGauntlet.class, main, off)) {
                                actual = null;
                            } else {
                                capabilityChecks.incrementAndGet();
                                actual = referenceGauntletExtraOffhand(
                                        main, off, disabledByMainhand, offhandEmpty, offhandValid);
                            }

                            assertSame(expected, actual);
                            boolean anyGauntlet = main instanceof FakeScrollcasterGauntlet
                                    || off instanceof FakeScrollcasterGauntlet;
                            assertEquals(anyGauntlet ? 1 : 0, capabilityChecks.get());
                        }
                    }
                }
            }
        }
    }

    @Test
    void overchargeGuardMatchesBothServerTimeAndFallbackBranchesWithZeroTimeLookupsOnPlainStacks() {
        Object plain = new PlainItem();
        Object sword = new FakeSpellchargedGreatsword();
        Object subSword = new FakeSpellchargedGreatswordSub();

        List<FakeStack> stacks = List.of(
                new FakeStack(true, plain, false, 0),
                new FakeStack(true, sword, true, 100),
                new FakeStack(false, plain, false, 0),
                new FakeStack(false, plain, true, 100),
                new FakeStack(false, sword, false, 0),
                new FakeStack(false, sword, false, 100),
                new FakeStack(false, sword, true, 0),
                new FakeStack(false, sword, true, 40),
                new FakeStack(false, subSword, false, 40),
                new FakeStack(false, subSword, true, 40)
        );

        for (boolean serverTimePresent : new boolean[]{false, true}) {
            for (FakeStack stack : stacks) {
                boolean expected = referenceIsOverchargeActive(stack, serverTimePresent);

                AtomicInteger serverTimeQueries = new AtomicInteger();
                boolean actual;
                if (ApprenticeCodexGuards.shouldSkipOvercharge(
                        FakeSpellchargedGreatsword.class, stack.empty(), stack.item(), stack.hasTag())) {
                    actual = false;
                } else {
                    serverTimeQueries.incrementAndGet();
                    actual = referenceIsOverchargeActive(stack, serverTimePresent);
                }

                assertEquals(expected, actual);
                boolean needsLiveCheck = !stack.empty()
                        && stack.item() instanceof FakeSpellchargedGreatsword
                        && stack.hasTag();
                assertEquals(needsLiveCheck ? 1 : 0, serverTimeQueries.get(),
                        "Non-greatsword or tagless stack must not resolve server game time");
            }
        }
    }

    @Test
    void pseudoMixinsAreOptionalWithRequireZero() throws Exception {
        assertOptionalPseudoMixin(
                "dev/awake/epicfight/mixin/client/compat/ApprenticeCodexGauntletMixin.class",
                "jp.aquafactory.apprenticecodex.compat.epicfight.EpicFightScrollcasterGauntletOffhandBridge",
                "getExtraRenderedOffhandStack(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;)Lnet/minecraft/world/item/ItemStack;");
        assertOptionalPseudoMixin(
                "dev/awake/epicfight/mixin/client/compat/ApprenticeCodexOverchargeMixin.class",
                "jp.aquafactory.apprenticecodex.item.spellchargedgreatsword.SpellchargedGreatsword",
                "isOverchargeActive(Lnet/minecraft/world/item/ItemStack;)Z");
    }

    private static Object referenceGauntletExtraOffhand(Object main, Object off, boolean disabledByMainhand,
                                                        boolean offhandEmpty, boolean offhandValid) {
        if (disabledByMainhand) return null;
        if (main instanceof FakeScrollcasterGauntlet && offhandEmpty) return main;
        if (off instanceof FakeScrollcasterGauntlet && !offhandValid) return off;
        return null;
    }

    private static boolean referenceIsOverchargeActive(FakeStack stack, boolean serverTimePresent) {
        // Both isOverchargeActive(stack, gameTime) and hasOverchargeState(stack) start with
        // isSpellchargedGreatsword(stack) && stack.hasTag().
        if (stack.empty() || !(stack.item() instanceof FakeSpellchargedGreatsword) || !stack.hasTag()) {
            return false;
        }
        return serverTimePresent ? stack.remainingTicks() > 0 : stack.remainingTicks() > 0;
    }

    private static void assertOptionalPseudoMixin(String resource, String expectedTarget, String expectedMethod)
            throws Exception {
        ClassNode node;
        try (InputStream in = ApprenticeCodexGuardsTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Missing class resource " + resource);
            node = new ClassNode();
            new ClassReader(in).accept(node, 0);
        }
        assertTrue(node.invisibleAnnotations.stream()
                .anyMatch(a -> "Lorg/spongepowered/asm/mixin/Pseudo;".equals(a.desc)));
        AnnotationNode mixinAnn = node.invisibleAnnotations.stream()
                .filter(a -> "Lorg/spongepowered/asm/mixin/Mixin;".equals(a.desc))
                .findFirst().orElseThrow();
        assertEquals(List.of(expectedTarget), value(mixinAnn, "targets"));
        assertEquals(Boolean.FALSE, value(mixinAnn, "remap"));

        MethodNode injectMethod = node.methods.stream()
                .filter(m -> m.visibleAnnotations != null && m.visibleAnnotations.stream()
                        .anyMatch(a -> "Lorg/spongepowered/asm/mixin/injection/Inject;".equals(a.desc)))
                .findFirst().orElseThrow();
        AnnotationNode inject = injectMethod.visibleAnnotations.stream()
                .filter(a -> "Lorg/spongepowered/asm/mixin/injection/Inject;".equals(a.desc))
                .findFirst().orElseThrow();
        assertEquals(List.of(expectedMethod), value(inject, "method"));
        assertEquals(0, value(inject, "require"));
        assertEquals(Boolean.TRUE, value(inject, "cancellable"));
    }

    private static Object value(AnnotationNode ann, String key) {
        for (int i = 0; i + 1 < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i))) return ann.values.get(i + 1);
        }
        return null;
    }
}
