// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.InputStream;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FreezingAnimationOrderTest {
    @Test
    void deflatedBoundsAndFreezeOrderMatchVanillaStreamAcrossBoundariesAndDegenerateBoxes() {
        List<AABB> edgeBoxes = List.of(
                // Standing exactly on integer grid boundaries (player hitbox 0.6 x 1.8)
                new AABB(0.0, 0.0, 0.0, 0.6, 1.8, 0.6),
                new AABB(1.0, 64.0, -1.0, 1.6, 65.8, -0.4),
                new AABB(-1.0, -64.0, -2.0, -0.4, -62.2, -1.4),
                // Epsilon boundaries around 1.0E-6 deflation
                new AABB(1.0 - 5e-7, 0.0, 0.0, 1.6, 1.8, 0.6),
                new AABB(1.0 - 2e-6, 0.0, 0.0, 1.6, 1.8, 0.6),
                new AABB(0.4, 0.0, 0.0, 1.0 + 5e-7, 1.8, 0.6),
                new AABB(0.4, 0.0, 0.0, 1.0 + 2e-6, 1.8, 0.6),
                // Degenerate / point-sized boxes narrower than 2e-6 where AABB.deflate swaps min/max
                new AABB(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
                new AABB(1.0, 2.0, -3.0, 1.0 + 5e-7, 2.0 + 5e-7, -3.0 + 5e-7),
                new AABB(-0.5, 10.5, 4.5, -0.5 + 1e-6, 10.5 + 1e-6, 4.5 + 1e-6)
        );

        Random rng = new Random(0x5EED_F4EE_2EL);
        for (int i = 0; i < 200; i++) {
            AABB box;
            if (i < edgeBoxes.size()) {
                box = edgeBoxes.get(i);
            } else {
                double x = (rng.nextDouble() - 0.5) * 40.0;
                double y = (rng.nextDouble() - 0.5) * 20.0;
                double z = (rng.nextDouble() - 0.5) * 40.0;
                double w = rng.nextInt(8) == 0 ? rng.nextDouble() * 3e-6 : 0.6 + rng.nextDouble() * 1.5;
                double h = rng.nextInt(8) == 0 ? rng.nextDouble() * 3e-6 : 1.8 + rng.nextDouble() * 1.0;
                box = new AABB(x, y, z, x + w, y + h, z + w);
            }

            // Pick a target snow block near the box (or none)
            int snowX = Mth.floor(box.minX) + (i % 3) - 1;
            int snowY = Mth.floor(box.minY) + ((i / 3) % 3) - 1;
            int snowZ = Mth.floor(box.minZ) + ((i / 9) % 3) - 1;
            boolean hasSnowInWorld = (i % 4) != 0;
            boolean chunksLoaded = (i % 5) != 0;
            boolean entityCanFreeze = (i % 2) == 0;

            FreezingAnimationOrder.ChunkLoadedCheck chunkCheck = (x0, y0, z0, x1, y1, z1) -> chunksLoaded;
            FreezingAnimationOrder.FreezingBlockAt blockAt =
                    (x, y, z) -> hasSnowInWorld && x == snowX && y == snowY && z == snowZ;

            boolean expected = referenceIsValid(box, chunksLoaded, blockAt, entityCanFreeze);
            AtomicInteger canFreezeCalls = new AtomicInteger();
            boolean actual = FreezingAnimationOrder.evaluate(box, true, chunkCheck, blockAt, () -> {
                canFreezeCalls.incrementAndGet();
                return entityCanFreeze;
            });

            assertEquals(expected, actual, "Mismatch for box=" + box + " snow=(" + snowX + "," + snowY + "," + snowZ + ")");

            // Verify canFreeze() is NEVER called when no freezing block overlaps or chunks are unloaded.
            boolean overlappingSnow = referenceHasSnow(box, chunksLoaded, blockAt);
            assertEquals(overlappingSnow ? 1 : 0, canFreezeCalls.get());
        }
    }

    @Test
    void nullWorldReturnsFalseWithoutCallingCanFreeze() {
        AtomicInteger canFreezeCalls = new AtomicInteger();
        boolean result = FreezingAnimationOrder.evaluate(
                new AABB(0, 0, 0, 1, 2, 1),
                false,
                (x0, y0, z0, x1, y1, z1) -> true,
                (x, y, z) -> true,
                () -> {
                    canFreezeCalls.incrementAndGet();
                    return true;
                });
        assertFalse(result);
        assertEquals(0, canFreezeCalls.get());
    }

    @Test
    void canFreezeHookVerificationAllowsCurios5141AndUnrelatedMixinsButRejectsUnknownCanFreezeHooks() {
        assertTrue(FreezingAnimationOrder.verifyCanFreezeHooks(
                Set.of(FreezingAnimationOrder.CURIOS_LIVING_MIXIN, "com.example.TickOnlyMixin"),
                Set.of("com.example.EntityPoseMixin"),
                true,
                hook -> Boolean.FALSE));

        // Curios present at wrong version -> fail closed
        assertFalse(FreezingAnimationOrder.verifyCanFreezeHooks(
                Set.of(FreezingAnimationOrder.CURIOS_LIVING_MIXIN), Set.of(), false, hook -> Boolean.FALSE));

        // Unknown mixin targeting canFreeze on LivingEntity or Entity -> fail closed
        assertFalse(FreezingAnimationOrder.verifyCanFreezeHooks(
                Set.of("com.example.FreezeOverrideMixin"), Set.of(), true, hook -> Boolean.TRUE));
        assertFalse(FreezingAnimationOrder.verifyCanFreezeHooks(
                Set.of(), Set.of("com.example.EntityFreezeMixin"), true, hook -> Boolean.TRUE));

        // Unreadable mixin bytecode (null) -> fail closed
        assertFalse(FreezingAnimationOrder.verifyCanFreezeHooks(
                Set.of("com.example.UnreadableMixin"), Set.of(), true, hook -> null));
    }

    @Test
    void compatGuardsClassNodeInspectorDistinguishesCanFreezeHooksFromUnrelatedMethods() {
        // 1. Alex's Caves style mixin: hooks calculateEntityAnimation/tick only -> FALSE
        ClassNode unrelated = syntheticMixin(List.of(
                annotatedMethod("onAnim", "Lorg/spongepowered/asm/mixin/injection/Inject;",
                        List.of("method", List.of("Lnet/minecraft/world/entity/LivingEntity;calculateEntityAnimation(Z)V"))),
                annotatedMethod("onTick", "Lorg/spongepowered/asm/mixin/injection/Inject;",
                        List.of("method", List.of("tick()V")))));
        assertEquals(Boolean.FALSE, CompatGuards.mixinClassNodeTargetsMethod(
                unrelated, FreezingAnimationOrder.CAN_FREEZE_NAMES));

        // 2. Direct @Inject on canFreeze -> TRUE
        ClassNode injectNamed = syntheticMixin(List.of(
                annotatedMethod("hookFreeze", "Lorg/spongepowered/asm/mixin/injection/Inject;",
                        List.of("method", List.of("canFreeze()Z")))));
        assertEquals(Boolean.TRUE, CompatGuards.mixinClassNodeTargetsMethod(
                injectNamed, FreezingAnimationOrder.CAN_FREEZE_NAMES));

        // 3. SRG @ModifyReturnValue on m_142079_ -> TRUE
        ClassNode modifySrg = syntheticMixin(List.of(
                annotatedMethod("modFreeze", "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
                        List.of("method", List.of("m_142079_()Z")))));
        assertEquals(Boolean.TRUE, CompatGuards.mixinClassNodeTargetsMethod(
                modifySrg, FreezingAnimationOrder.CAN_FREEZE_NAMES));

        // 4. @Overwrite canFreeze -> TRUE
        ClassNode overwrite = syntheticMixin(List.of(
                annotatedMethod("canFreeze", "Lorg/spongepowered/asm/mixin/Overwrite;", List.of())));
        assertEquals(Boolean.TRUE, CompatGuards.mixinClassNodeTargetsMethod(
                overwrite, FreezingAnimationOrder.CAN_FREEZE_NAMES));

        // 5. Wildcard target -> null (fail closed)
        ClassNode wildcard = syntheticMixin(List.of(
                annotatedMethod("wild", "Lorg/spongepowered/asm/mixin/injection/Inject;",
                        List.of("method", List.of("*")))));
        assertNull(CompatGuards.mixinClassNodeTargetsMethod(
                wildcard, FreezingAnimationOrder.CAN_FREEZE_NAMES));
    }

    @Test
    void freezingAnimationMixinIsOptionalPseudoWithCoerceParameter() throws Exception {
        ClassNode node;
        try (InputStream in = FreezingAnimationOrderTest.class.getClassLoader().getResourceAsStream(
                "dev/awake/epicfight/mixin/client/compat/FreezingAnimationMixin.class")) {
            assertNotNull(in);
            node = new ClassNode();
            new ClassReader(in).accept(node, 0);
        }
        assertTrue(node.invisibleAnnotations.stream()
                .anyMatch(a -> "Lorg/spongepowered/asm/mixin/Pseudo;".equals(a.desc)));
        MethodNode m = node.methods.stream()
                .filter(method -> "awake$isValid".equals(method.name))
                .findFirst().orElseThrow();
        AnnotationNode inject = m.visibleAnnotations.stream()
                .filter(a -> "Lorg/spongepowered/asm/mixin/injection/Inject;".equals(a.desc))
                .findFirst().orElseThrow();
        assertEquals(List.of(
                        "isValid(Lnet/minecraft/client/player/AbstractClientPlayer;Ldev/tr7zw/notenoughanimations/access/PlayerData;)Z"),
                value(inject, "method"));
        assertEquals(0, value(inject, "require"));
        assertEquals(Boolean.TRUE, value(inject, "cancellable"));
        // Parameter 1 (PlayerData) carries @Coerce (default RetentionPolicy.CLASS -> invisibleParameterAnnotations)
        boolean hasCoerce = hasParameterAnnotation(m.invisibleParameterAnnotations, 1,
                "Lorg/spongepowered/asm/mixin/injection/Coerce;")
                || hasParameterAnnotation(m.visibleParameterAnnotations, 1,
                "Lorg/spongepowered/asm/mixin/injection/Coerce;");
        assertTrue(hasCoerce, "Expected @Coerce on PlayerData parameter");
    }

    private static boolean hasParameterAnnotation(List<AnnotationNode>[] paramAnns, int index, String desc) {
        return paramAnns != null && paramAnns.length > index && paramAnns[index] != null
                && paramAnns[index].stream().anyMatch(a -> desc.equals(a.desc));
    }

    private static boolean referenceIsValid(AABB bb, boolean chunksLoaded,
                                            FreezingAnimationOrder.FreezingBlockAt blockAt, boolean canFreeze) {
        if (!canFreeze) return false;
        return referenceHasSnow(bb, chunksLoaded, blockAt);
    }

    private static boolean referenceHasSnow(AABB bb, boolean chunksLoaded,
                                            FreezingAnimationOrder.FreezingBlockAt blockAt) {
        AABB deflated = bb.deflate(1.0E-6D);
        int minX = Mth.floor(deflated.minX);
        int maxX = Mth.floor(deflated.maxX);
        int minY = Mth.floor(deflated.minY);
        int maxY = Mth.floor(deflated.maxY);
        int minZ = Mth.floor(deflated.minZ);
        int maxZ = Mth.floor(deflated.maxZ);
        if (!chunksLoaded) return false;
        return BlockPos.betweenClosedStream(deflated)
                .anyMatch(pos -> blockAt.isFreezingBlock(pos.getX(), pos.getY(), pos.getZ()));
    }

    private static ClassNode syntheticMixin(List<MethodNode> methods) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V17;
        node.name = "com/example/SyntheticMixin";
        node.superName = "java/lang/Object";
        node.methods.addAll(methods);
        return node;
    }

    private static MethodNode annotatedMethod(String name, String annotationDesc, List<Object> values) {
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        AnnotationNode ann = new AnnotationNode(annotationDesc);
        ann.values = values;
        method.visibleAnnotations = List.of(ann);
        return method;
    }

    private static Object value(AnnotationNode ann, String key) {
        for (int i = 0; i + 1 < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i))) return ann.values.get(i + 1);
        }
        return null;
    }
}
