// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import net.minecraft.world.entity.EquipmentSlot;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BetterCombatEquipmentTest {
    private static final String MIXIN_MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private static final class TestStack {
        final String name;
        final int count;
        boolean twoHanded;

        TestStack(String name, int count, boolean twoHanded) {
            this.name = name;
            this.count = count;
            this.twoHanded = twoHanded;
        }
    }

    @Test
    void patchesExactBetterCombat190FingerprintWithDynamicPrefixAndPreservesSlotMethod() {
        ClassNode player = syntheticPlayerClass("handler$xyz999$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN,
                        BetterCombatEquipment.QUICK_SKIN_HOOK,
                        BetterCombatEquipment.IRONS_LIB_HOOK));
        MethodNode slotMethod = findMethod(player, "m_6844_");
        int originalSlotInsns = slotMethod.instructions.size();

        BetterCombatEquipmentPatcher.Result result = BetterCombatEquipmentPatcher.patch(player);
        assertTrue(result.patched());
        assertEquals(Set.of(
                BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN,
                BetterCombatEquipment.QUICK_SKIN_HOOK,
                BetterCombatEquipment.IRONS_LIB_HOOK), result.slotHookMixins());
        // Player.getItemBySlot must remain completely untouched (Quick Skin compatibility).
        assertEquals(originalSlotInsns, slotMethod.instructions.size());

        MethodNode handler = findMethod(player, "handler$xyz999$bettercombat$getEquippedStack_Pre");
        var first = handler.instructions.getFirst();
        assertInstanceOf(VarInsnNode.class, first);
        assertEquals(Opcodes.ALOAD, first.getOpcode());
        assertEquals(0, ((VarInsnNode) first).var);
        var call = first.getNext().getNext().getNext();
        assertInstanceOf(MethodInsnNode.class, call);
        assertEquals("dev/awake/epicfight/client/compat/BetterCombatEquipment", ((MethodInsnNode) call).owner);
        assertEquals("handlePre", ((MethodInsnNode) call).name);
        var jump = call.getNext();
        assertInstanceOf(JumpInsnNode.class, jump);
        assertEquals(Opcodes.IFEQ, jump.getOpcode());
        assertEquals(Opcodes.RETURN, jump.getNext().getOpcode());
        var label = jump.getNext().getNext();
        assertSame(((JumpInsnNode) jump).label, label);
        assertInstanceOf(FrameNode.class, label.getNext());
        assertEquals(Opcodes.F_SAME, ((FrameNode) label.getNext()).type);

        // Verify emitted ASM structure serializes and parses cleanly.
        ClassWriter writer = new ClassWriter(0);
        player.accept(writer);
        ClassNode reread = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(reread, 0);
        assertNotNull(findMethod(reread, "handler$xyz999$bettercombat$getEquippedStack_Pre"));
    }

    @Test
    void patchesOfficialMappedVariantToo() {
        ClassNode player = syntheticPlayerClass("handler$abc000$bettercombat$getEquippedStack_Pre", false,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        BetterCombatEquipmentPatcher.Result result = BetterCombatEquipmentPatcher.patch(player);
        assertTrue(result.patched());
        assertEquals(Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN), result.slotHookMixins());
    }

    @Test
    void rejectsSingleOpcodeOperandBranchOrProvenanceMutations() {
        // 1. Mutate first opcode ICONST_0 -> ICONST_1
        ClassNode mutatedOp = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        MethodNode handler = findMethod(mutatedOp, "handler$dpi000$bettercombat$getEquippedStack_Pre");
        handler.instructions.set(handler.instructions.getFirst(), new InsnNode(Opcodes.ICONST_1));
        assertFalse(BetterCombatEquipmentPatcher.patch(mutatedOp).patched());

        // 2. Mutate local slot ISTORE 3 -> ISTORE 4
        ClassNode mutatedLocal = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        MethodNode localHandler = findMethod(mutatedLocal, "handler$dpi000$bettercombat$getEquippedStack_Pre");
        ((VarInsnNode) localHandler.instructions.getFirst().getNext()).var = 4;
        assertFalse(BetterCombatEquipmentPatcher.patch(mutatedLocal).patched());

        // 3. Mutate branch target of first IFNULL
        ClassNode mutatedBranch = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        MethodNode branchHandler = findMethod(mutatedBranch, "handler$dpi000$bettercombat$getEquippedStack_Pre");
        LabelNode wrongTarget = new LabelNode();
        branchHandler.instructions.add(wrongTarget);
        for (var insn = branchHandler.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof JumpInsnNode j && j.getOpcode() == Opcodes.IFNULL) {
                j.label = wrongTarget;
                break;
            }
        }
        assertFalse(BetterCombatEquipmentPatcher.patch(mutatedBranch).patched());

        // 4. Extra NOP instruction
        ClassNode extraInsn = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        findMethod(extraInsn, "handler$dpi000$bettercombat$getEquippedStack_Pre").instructions
                .insert(new InsnNode(Opcodes.NOP));
        assertFalse(BetterCombatEquipmentPatcher.patch(extraInsn).patched());

        // 5. Missing @MixinMerged annotation
        ClassNode noMerged = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        findMethod(noMerged, "handler$dpi000$bettercombat$getEquippedStack_Pre").visibleAnnotations = null;
        assertFalse(BetterCombatEquipmentPatcher.patch(noMerged).patched());

        // 6. Wrong @MixinMerged owner
        ClassNode wrongOwner = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        findMethod(wrongOwner, "handler$dpi000$bettercombat$getEquippedStack_Pre").visibleAnnotations =
                List.of(mixinMerged("com.example.OtherMixin"));
        assertFalse(BetterCombatEquipmentPatcher.patch(wrongOwner).patched());

        // 7. Unexpected try-catch block
        ClassNode withTryCatch = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        LabelNode a = new LabelNode(), b = new LabelNode(), c = new LabelNode();
        findMethod(withTryCatch, "handler$dpi000$bettercombat$getEquippedStack_Pre").tryCatchBlocks.add(
                new TryCatchBlockNode(a, b, c, "java/lang/Throwable"));
        assertFalse(BetterCombatEquipmentPatcher.patch(withTryCatch).patched());
    }

    @Test
    void unknownSlotHookAndCoreModCallDisableEmptyOffhandSkip() {
        ClassNode withUnknownMixin = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN, "com.example.UnknownSlotMixin"));
        var res = BetterCombatEquipmentPatcher.patch(withUnknownMixin);
        assertTrue(res.patched());
        assertNotNull(res.slotHookMixins());
        assertFalse(BetterCombatEquipment.verifySlotHooks(res.slotHookMixins(), true, true));

        ClassNode withCoreMod = syntheticPlayerClass("handler$dpi000$bettercombat$getEquippedStack_Pre", true,
                List.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        findMethod(withCoreMod, "m_6844_").instructions.insert(
                new MethodInsnNode(Opcodes.INVOKESTATIC, "com/example/CoreMod", "intercept", "()V", false));
        var coreRes = BetterCombatEquipmentPatcher.patch(withCoreMod);
        assertTrue(coreRes.patched());
        assertNull(coreRes.slotHookMixins());
        assertFalse(BetterCombatEquipment.verifySlotHooks(coreRes.slotHookMixins(), true, true));
    }

    @Test
    void hookAllowlistsEnforceExactVersionsAndFailClosed() {
        assertTrue(BetterCombatEquipment.verifyWeaponRegistryHooks(Set.of(), Set.of(), false, false));
        var codex = Set.of(BetterCombatEquipment.APPRENTICE_CODEX_HOOK, BetterCombatEquipment.APPRENTICE_CODEX_ACCESSOR);
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(codex, Set.of(), true, false));
        assertTrue(BetterCombatEquipment.verifyWeaponRegistryHooks(codex, Set.of(), true, true));
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(codex, Set.of(), false, true));
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(codex, Set.of("foreign"), true, true));
        assertTrue(BetterCombatEquipment.verifyWeaponRegistryHooks(
                Set.of(BetterCombatEquipment.APPRENTICE_CODEX_HOOK), Set.of(), true, false));
        assertTrue(BetterCombatEquipment.verifyWeaponRegistryHooks(
                Set.of(BetterCombatEquipment.APPRENTICE_CODEX_HOOK, BetterCombatEquipment.BENCHMARK_PROBE_HOOK),
                Set.of(), true, false));
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(
                Set.of(BetterCombatEquipment.APPRENTICE_CODEX_HOOK), Set.of(), false, false));
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(
                Set.of("com.example.UnknownWeaponMixin"), Set.of(), true, false));
        assertFalse(BetterCombatEquipment.verifyWeaponRegistryHooks(
                Set.of(), Set.of("com.example.AttrMixin"), true, false));

        assertTrue(BetterCombatEquipment.verifySlotHooks(
                Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN), false, false));
        assertTrue(BetterCombatEquipment.verifySlotHooks(
                Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN,
                        BetterCombatEquipment.QUICK_SKIN_HOOK,
                        BetterCombatEquipment.IRONS_LIB_HOOK), true, true));
        assertFalse(BetterCombatEquipment.verifySlotHooks(
                Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN, BetterCombatEquipment.QUICK_SKIN_HOOK),
                false, true));
        assertFalse(BetterCombatEquipment.verifySlotHooks(
                Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN, BetterCombatEquipment.IRONS_LIB_HOOK),
                true, false));
        assertFalse(BetterCombatEquipment.verifySlotHooks(null, true, true));

        // Priority > 1500 runtime hook audit: non-slot mixins allowed; slot-targeting or unreadable fail closed.
        assertTrue(BetterCombatEquipment.verifyRuntimeSlotHooks(
                Set.of(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN, "com.example.PlayerTickOnlyMixin"),
                false, false, hook -> Boolean.FALSE));
        assertFalse(BetterCombatEquipment.verifyRuntimeSlotHooks(
                Set.of("com.example.LateSlotOverrideMixin"),
                true, true, hook -> Boolean.TRUE));
        assertFalse(BetterCombatEquipment.verifyRuntimeSlotHooks(
                Set.of("com.example.UnreadableLateMixin"),
                true, true, hook -> null));
    }

    @Test
    void differentialMatrixMatchesBetterCombatAcrossSlotsItemsNbtQuickSkinAndIronsLib() {
        TestStack canonicalEmpty = new TestStack("empty", 0, false);
        TestStack nonCanonicalEmpty = new TestStack("count0_custom", 0, false);
        TestStack nonWeapon = new TestStack("stick", 1, false);
        TestStack oneHanded = new TestStack("sword_1h", 1, false);
        TestStack twoHanded = new TestStack("claymore_2h", 1, true);
        TestStack nbtOverridden2h = new TestStack("nbt_2h", 1, true);
        TestStack apprenticeOvercharged2h = new TestStack("spellcharged_2h", 1, true);
        TestStack armorPiece = new TestStack("helmet", 1, false);

        List<TestStack> mainHands = List.of(
                canonicalEmpty, nonWeapon, oneHanded, twoHanded, nbtOverridden2h, apprenticeOvercharged2h);
        List<TestStack> offHands = List.of(
                canonicalEmpty, nonCanonicalEmpty, nonWeapon, oneHanded, twoHanded, nbtOverridden2h);

        for (boolean allowEmptyOffhandSkip : new boolean[]{true, false}) {
            for (boolean quickSkinSuppress : new boolean[]{false, true}) {
                for (boolean ironsLibHideArmor : new boolean[]{false, true}) {
                    for (TestStack main : mainHands) {
                        for (TestStack off : offHands) {
                            for (EquipmentSlot slot : EquipmentSlot.values()) {
                                TestStack vanillaSlot = switch (slot) {
                                    case MAINHAND -> main;
                                    case OFFHAND -> off;
                                    default -> armorPiece;
                                };

                                // Reference: Better Combat 1.9.0 always queries both hands, then checks OFFHAND.
                                CallbackInfoReturnable<TestStack> refCir = new CallbackInfoReturnable<>("m_6844_", true);
                                boolean refMain2h = main.twoHanded;
                                boolean refOff2h = off.twoHanded;
                                if (slot == EquipmentSlot.OFFHAND && (refMain2h || refOff2h)) {
                                    refCir.setReturnValue(canonicalEmpty);
                                    refCir.cancel();
                                }
                                TestStack expected = simulateFullGetItemBySlot(
                                        slot, vanillaSlot, canonicalEmpty, refCir, quickSkinSuppress, ironsLibHideArmor);

                                // Optimized guard:
                                AtomicInteger queries = new AtomicInteger();
                                CallbackInfoReturnable<TestStack> actualCir = new CallbackInfoReturnable<>("m_6844_", true);
                                boolean handled = BetterCombatEquipment.evaluate(
                                        slot,
                                        allowEmptyOffhandSkip,
                                        canonicalEmpty,
                                        () -> main,
                                        () -> off,
                                        stack -> {
                                            queries.incrementAndGet();
                                            return stack.twoHanded;
                                        },
                                        actualCir);
                                assertTrue(handled);
                                TestStack actual = simulateFullGetItemBySlot(
                                        slot, vanillaSlot, canonicalEmpty, actualCir, quickSkinSuppress, ironsLibHideArmor);

                                // Exact reference identity parity (including canonicalEmpty vs nonCanonicalEmpty!).
                                assertSame(expected, actual,
                                        () -> "Mismatch for slot=" + slot + " main=" + main.name + " off=" + off.name
                                                + " skipEmpty=" + allowEmptyOffhandSkip);

                                // Query-count invariants:
                                if (slot != EquipmentSlot.OFFHAND) {
                                    assertEquals(0, queries.get(), "Non-offhand slot must issue 0 weapon queries");
                                } else if (allowEmptyOffhandSkip && off == canonicalEmpty) {
                                    assertEquals(0, queries.get(), "Canonical empty offhand must issue 0 weapon queries");
                                } else if (main.twoHanded) {
                                    assertEquals(1, queries.get(), "2H mainhand must short-circuit before offhand query");
                                } else {
                                    assertEquals(2, queries.get(), "Non-2H mainhand must evaluate offhand live");
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void liveNbtToggleIsObservedImmediatelyAndNonRenderThreadFallsThrough() {
        TestStack empty = new TestStack("empty", 0, false);
        TestStack dynamicSword = new TestStack("spellcharged", 1, false);
        TestStack shield = new TestStack("shield", 1, false);

        // Initially 1H -> offhand shield preserved
        CallbackInfoReturnable<TestStack> cir1 = new CallbackInfoReturnable<>("m_6844_", true);
        BetterCombatEquipment.evaluate(EquipmentSlot.OFFHAND, true, empty,
                () -> dynamicSword, () -> shield, s -> s.twoHanded, cir1);
        assertFalse(cir1.isCancelled());

        // NBT toggles overcharge -> 2H immediately on next call (zero caching!)
        dynamicSword.twoHanded = true;
        CallbackInfoReturnable<TestStack> cir2 = new CallbackInfoReturnable<>("m_6844_", true);
        BetterCombatEquipment.evaluate(EquipmentSlot.OFFHAND, true, empty,
                () -> dynamicSword, () -> shield, s -> s.twoHanded, cir2);
        assertTrue(cir2.isCancelled());
        assertSame(empty, cir2.getReturnValue());

        // Non-render thread must fall through without handling
        CallbackInfoReturnable<net.minecraft.world.item.ItemStack> nonRenderCir =
                new CallbackInfoReturnable<>("m_6844_", true);
        assertFalse(BetterCombatEquipment.handlePre(null, EquipmentSlot.HEAD, nonRenderCir));
        assertFalse(nonRenderCir.isCancelled());
    }

    @Test
    void anchorMixinCarriesPriority1500() throws Exception {
        ClassNode mixin = readClassNode("dev/awake/epicfight/mixin/client/compat/BetterCombatEquipmentMixin.class");
        AnnotationNode mixinAnn = mixin.invisibleAnnotations.stream()
                .filter(a -> "Lorg/spongepowered/asm/mixin/Mixin;".equals(a.desc))
                .findFirst()
                .orElseThrow();
        Integer priority = null;
        for (int i = 0; i + 1 < mixinAnn.values.size(); i += 2) {
            if ("priority".equals(mixinAnn.values.get(i))) priority = (Integer) mixinAnn.values.get(i + 1);
        }
        assertEquals(1500, priority);
    }

    private static TestStack simulateFullGetItemBySlot(EquipmentSlot slot, TestStack vanilla, TestStack canonicalEmpty,
                                                       CallbackInfoReturnable<TestStack> cir,
                                                       boolean quickSkinSuppress, boolean ironsLibHideArmor) {
        if (cir.isCancelled()) return cir.getReturnValue();
        if (quickSkinSuppress) return canonicalEmpty;
        TestStack result = vanilla;
        if (slot.isArmor() && ironsLibHideArmor) return canonicalEmpty;
        return result;
    }

    private static ClassNode syntheticPlayerClass(String handlerName, boolean srg, List<String> slotHooks) {
        ClassNode player = new ClassNode();
        player.version = Opcodes.V17;
        player.access = Opcodes.ACC_PUBLIC;
        player.name = BetterCombatEquipmentPatcher.PLAYER_INTERNAL;
        player.superName = "net/minecraft/world/entity/LivingEntity";

        // Synthetic Player.getItemBySlot invoking Better Combat + optional Quick Skin / Iron's Lib hooks
        MethodNode getItemBySlot = new MethodNode(Opcodes.ACC_PUBLIC,
                srg ? "m_6844_" : "getItemBySlot",
                BetterCombatEquipmentPatcher.SLOT_METHOD_DESC, null, null);
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "<init>", "(Ljava/lang/String;Z)V", false));

        int idx = 0;
        for (String hook : slotHooks) {
            String targetName = hook.equals(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN)
                    ? handlerName
                    : "handler$aux" + (idx++) + "$hook";
            getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                    BetterCombatEquipmentPatcher.PLAYER_INTERNAL,
                    targetName, BetterCombatEquipmentPatcher.HANDLER_DESC, false));
            if (!hook.equals(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN)) {
                MethodNode aux = new MethodNode(Opcodes.ACC_PRIVATE, targetName,
                        BetterCombatEquipmentPatcher.HANDLER_DESC, null, null);
                aux.visibleAnnotations = List.of(mixinMerged(hook));
                aux.instructions.add(new InsnNode(Opcodes.RETURN));
                player.methods.add(aux);
            }
        }
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "isCancelled", "()Z", false));
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/world/entity/player/Inventory",
                srg ? "m_36056_" : "getSelected", "()Lnet/minecraft/world/item/ItemStack;", false));
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/core/NonNullList", "get", "(I)Ljava/lang/Object;", false));
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/world/entity/EquipmentSlot",
                srg ? "m_20743_" : "getType", "()Lnet/minecraft/world/entity/EquipmentSlot$Type;", false));
        getItemBySlot.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/world/entity/EquipmentSlot",
                srg ? "m_20749_" : "getIndex", "()I", false));
        getItemBySlot.instructions.add(new InsnNode(Opcodes.ARETURN));
        player.methods.add(getItemBySlot);

        // Exact 51-instruction Better Combat 1.9.0 getEquippedStack_Pre body
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, handlerName,
                BetterCombatEquipmentPatcher.HANDLER_DESC, null, null);
        handler.visibleAnnotations = List.of(mixinMerged(BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN));
        LabelNode l38 = new LabelNode();
        LabelNode l85 = new LabelNode();
        LabelNode l101 = new LabelNode();
        LabelNode l113 = new LabelNode();

        handler.instructions.add(new InsnNode(Opcodes.ICONST_0));
        handler.instructions.add(new VarInsnNode(Opcodes.ISTORE, 3));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        handler.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/bettercombat/mixin/PlayerEntityAccessor"));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE,
                "net/bettercombat/mixin/PlayerEntityAccessor", "getInventory",
                "()Lnet/minecraft/world/entity/player/Inventory;", true));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/world/entity/player/Inventory",
                srg ? "m_36056_" : "getSelected", "()Lnet/minecraft/world/item/ItemStack;", false));
        handler.instructions.add(new VarInsnNode(Opcodes.ASTORE, 4));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 4));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "net/bettercombat/logic/WeaponRegistry", "getAttributes",
                "(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;", false));
        handler.instructions.add(new VarInsnNode(Opcodes.ASTORE, 5));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 5));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFNULL, l38));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 5));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/bettercombat/api/WeaponAttributes", "isTwoHanded", "()Z", false));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFEQ, l38));
        handler.instructions.add(new InsnNode(Opcodes.ICONST_1));
        handler.instructions.add(new VarInsnNode(Opcodes.ISTORE, 3));

        handler.instructions.add(l38);
        handler.instructions.add(new InsnNode(Opcodes.ICONST_0));
        handler.instructions.add(new VarInsnNode(Opcodes.ISTORE, 6));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        handler.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/bettercombat/mixin/PlayerEntityAccessor"));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE,
                "net/bettercombat/mixin/PlayerEntityAccessor", "getInventory",
                "()Lnet/minecraft/world/entity/player/Inventory;", true));
        handler.instructions.add(new FieldInsnNode(Opcodes.GETFIELD,
                "net/minecraft/world/entity/player/Inventory",
                srg ? "f_35976_" : "offhand", "Lnet/minecraft/core/NonNullList;"));
        handler.instructions.add(new InsnNode(Opcodes.ICONST_0));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/minecraft/core/NonNullList", "get", "(I)Ljava/lang/Object;", false));
        handler.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/minecraft/world/item/ItemStack"));
        handler.instructions.add(new VarInsnNode(Opcodes.ASTORE, 7));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 7));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "net/bettercombat/logic/WeaponRegistry", "getAttributes",
                "(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;", false));
        handler.instructions.add(new VarInsnNode(Opcodes.ASTORE, 8));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 8));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFNULL, l85));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 8));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "net/bettercombat/api/WeaponAttributes", "isTwoHanded", "()Z", false));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFEQ, l85));
        handler.instructions.add(new InsnNode(Opcodes.ICONST_1));
        handler.instructions.add(new VarInsnNode(Opcodes.ISTORE, 6));

        handler.instructions.add(l85);
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        handler.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC,
                "net/minecraft/world/entity/EquipmentSlot", "OFFHAND",
                "Lnet/minecraft/world/entity/EquipmentSlot;"));
        handler.instructions.add(new JumpInsnNode(Opcodes.IF_ACMPNE, l113));
        handler.instructions.add(new VarInsnNode(Opcodes.ILOAD, 3));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFNE, l101));
        handler.instructions.add(new VarInsnNode(Opcodes.ILOAD, 6));
        handler.instructions.add(new JumpInsnNode(Opcodes.IFEQ, l113));

        handler.instructions.add(l101);
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        handler.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC,
                "net/minecraft/world/item/ItemStack",
                srg ? "f_41583_" : "EMPTY", "Lnet/minecraft/world/item/ItemStack;"));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "setReturnValue", "(Ljava/lang/Object;)V", false));
        handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "cancel", "()V", false));
        handler.instructions.add(new InsnNode(Opcodes.RETURN));

        handler.instructions.add(l113);
        handler.instructions.add(new InsnNode(Opcodes.RETURN));
        handler.maxStack = 2;
        handler.maxLocals = 9;
        player.methods.add(handler);
        return player;
    }

    private static AnnotationNode mixinMerged(String mixin) {
        AnnotationNode ann = new AnnotationNode(MIXIN_MERGED);
        ann.values = List.of("mixin", mixin, "priority", 1000);
        return ann;
    }

    private static MethodNode findMethod(ClassNode node, String name) {
        return node.methods.stream().filter(m -> name.equals(m.name)).findFirst().orElseThrow();
    }

    private static ClassNode readClassNode(String resource) throws Exception {
        try (InputStream in = BetterCombatEquipmentTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Missing class resource " + resource);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }
}
