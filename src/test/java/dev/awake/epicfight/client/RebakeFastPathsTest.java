// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import org.junit.jupiter.api.Test;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.client.model.rebake.VanillaPoseSync;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RebakeFastPathsTest {
    @Test
    void modelOverlaysFastPathAllowsOnlyVerifiedNonOverlayHooks() {
        Set<String> epicBuilder = Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilder",
                "yesman.epicfight.mixin.client.MixinBufferBuilderIris");
        String embeddiumSource =
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.fast_delegate.BufferSourceMixin";

        assertTrue(ModelOverlaysFastPath.supportedHooks(
                (id, v) -> id.equals("embeddium") && v.equals("0.3.31"),
                Set.of(), Set.of(), Set.of(embeddiumSource), epicBuilder));
        assertTrue(ModelOverlaysFastPath.supportedHooks(
                (id, v) -> false,
                Set.of(), Set.of(), Set.of(), epicBuilder));
        assertFalse(ModelOverlaysFastPath.supportedHooks(
                (id, v) -> false,
                Set.of(), Set.of("com.example.EmissiveModelPartMixin"), Set.of(), epicBuilder));
        assertFalse(ModelOverlaysFastPath.supportedHooks(
                (id, v) -> id.equals("embeddium") && v.equals("0.3.31"),
                Set.of(), Set.of(), Set.of("com.example.OverlayBufferSourceMixin"), epicBuilder));
        assertFalse(ModelOverlaysFastPath.supportedHooks(
                (id, v) -> id.equals("embeddium") && v.equals("0.3.30"),
                Set.of(), Set.of(), Set.of(embeddiumSource), epicBuilder));

        assertTrue(ModelOverlaysFastPath.supportedDiscardHooks(
                (id, v) -> id.equals("epicfight") && v.equals("20.15.5"),
                Set.of(), Set.of(), epicBuilder));
        assertTrue(ModelOverlaysFastPath.supportedDiscardHooks(
                (id, v) -> false,
                Set.of(), Set.of(), Set.of("yesman.epicfight.mixin.client.MixinBufferBuilder")));
        assertFalse(ModelOverlaysFastPath.supportedDiscardHooks(
                (id, v) -> id.equals("epicfight") && v.equals("20.15.5"),
                Set.of("com.example.OverlayMixin"), Set.of(), epicBuilder));
        assertFalse(ModelOverlaysFastPath.supportedDiscardHooks(
                (id, v) -> id.equals("epicfight") && v.equals("20.15.5"),
                Set.of(), Set.of("com.example.RecorderMixin"), epicBuilder));
        assertFalse(ModelOverlaysFastPath.supportedDiscardHooks(
                (id, v) -> id.equals("epicfight") && v.equals("20.15.5"),
                Set.of(), Set.of(), Set.of("com.example.UnknownBufferBuilderMixin")));
    }

    @Test
    void modelOverlaysResetAndDiscardHandlesReuseFailureAndSubclass() throws Exception {
        com.mojang.blaze3d.vertex.BufferBuilder builder = new com.mojang.blaze3d.vertex.BufferBuilder(256);
        java.lang.reflect.Method reset = com.mojang.blaze3d.vertex.BufferBuilder.class.getDeclaredMethod("reset");
        reset.setAccessible(true);
        java.lang.invoke.MethodHandle resetHandle = java.lang.invoke.MethodHandles.lookup()
                .unreflect(reset)
                .asType(java.lang.invoke.MethodType.methodType(void.class, com.mojang.blaze3d.vertex.BufferBuilder.class));

        // 1-buffer path resets, discards, and supports subsequent reuse.
        builder.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY);
        emitQuad(builder);
        assertTrue(ModelOverlaysFastPath.resetAndDiscard(builder, resetHandle));
        assertFalse(builder.building());

        builder.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY);
        emitQuad(builder);
        com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer reused = builder.endOrDiscardIfEmpty();
        assertNotNull(reused);
        reused.release();

        // Failing reset handle leaves builder unmodified (still building with intact vertices).
        builder.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY);
        emitQuad(builder);
        java.lang.invoke.MethodHandle failingReset = java.lang.invoke.MethodHandles.dropArguments(
                java.lang.invoke.MethodHandles.throwException(void.class, IllegalStateException.class)
                        .bindTo(new IllegalStateException("reset failed")),
                0, com.mojang.blaze3d.vertex.BufferBuilder.class);
        assertFalse(ModelOverlaysFastPath.resetAndDiscard(builder, failingReset));
        assertTrue(builder.building());
        com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer intact = builder.endOrDiscardIfEmpty();
        assertNotNull(intact);
        assertEquals(4, intact.drawState().vertexCount());
        intact.release();

        // Custom BufferBuilder subclass is declined without mutation.
        com.mojang.blaze3d.vertex.BufferBuilder custom = new com.mojang.blaze3d.vertex.BufferBuilder(256) {};
        custom.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY);
        emitQuad(custom);
        assertFalse(ModelOverlaysFastPath.resetAndDiscard(custom, resetHandle));
        assertTrue(custom.building());
        com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer customBuf = custom.endOrDiscardIfEmpty();
        assertNotNull(customBuf);
        customBuf.release();

        // Two-buffer pools are untouched (null / non-empty checks stay safe).
        assertFalse(ModelOverlaysFastPath.resetAndDiscard(null, resetHandle));
        assertFalse(ModelOverlaysFastPath.resetAndDiscard(builder, null));
    }

    private static void emitQuad(com.mojang.blaze3d.vertex.BufferBuilder builder) {
        for (int i = 0; i < 4; i++) {
            builder.vertex(i == 1 || i == 2 ? 1.0 : 0.0, i >= 2 ? 1.0 : 0.0, 0.0)
                    .color(255, 255, 255, 255)
                    .uv(0.0F, 0.0F)
                    .overlayCoords(0)
                    .uv2(15728880)
                    .normal(0.0F, 0.0F, 1.0F)
                    .endVertex();
        }
    }

    @Test
    void vanillaPoseSyncFastPathMatchesUpstreamBitForBit() {
        HumanoidModel<?> referenceModel = createHumanoidModel();
        HumanoidModel<?> fastModel = createHumanoidModel();
        Armature armature = createHumanoidArmature();
        OpenMatrix4f[] poses = OpenMatrix4f.allocateMatrixArray(6);
        Random random = new Random(20_15_5);

        for (int trial = 0; trial < 32; trial++) {
            for (int j = 0; j < poses.length; j++) {
                OpenMatrix4f m = new OpenMatrix4f();
                if (trial == 0) {
                    // Exercise gimbal-lock branch (|m02| >= 0.9999F)
                    m.rotateDeg(90.0F, Vec3f.Y_AXIS);
                } else {
                    m.translate(random.nextFloat() * 2.0F - 1.0F, random.nextFloat() * 2.0F - 1.0F, random.nextFloat() * 2.0F - 1.0F);
                    m.rotateDeg(random.nextFloat() * 360.0F - 180.0F, Vec3f.Y_AXIS);
                    m.rotateDeg(random.nextFloat() * 180.0F - 90.0F, Vec3f.X_AXIS);
                    m.rotateDeg(random.nextFloat() * 180.0F - 90.0F, Vec3f.Z_AXIS);
                }
                poses[j] = m;
            }
            VanillaPoseSync.apply(referenceModel, armature, poses);
            VanillaPoseSyncFastPath.apply(fastModel, armature, poses);
            assertPartEquals(referenceModel.head, fastModel.head);
            assertPartEquals(referenceModel.hat, fastModel.hat);
            assertPartEquals(referenceModel.body, fastModel.body);
            assertPartEquals(referenceModel.rightArm, fastModel.rightArm);
            assertPartEquals(referenceModel.leftArm, fastModel.leftArm);
            assertPartEquals(referenceModel.rightLeg, fastModel.rightLeg);
            assertPartEquals(referenceModel.leftLeg, fastModel.leftLeg);
        }
    }

    @Test
    void modelSnapshotPoolRestoresNestedMutationsAndClearsReferences() {
        MeshDefinition mesh = HumanoidModel.createMesh(CubeDeformation.NONE, 0.0F);
        mesh.getRoot().getChild("head").addOrReplaceChild("extra",
                net.minecraft.client.model.geom.builders.CubeListBuilder.create(),
                PartPose.offsetAndRotation(1, 2, 3, 0.1F, 0.2F, 0.3F));
        HumanoidModel<?> model = new HumanoidModel<>(mesh.getRoot().bake(64, 64));
        ModelPart child = model.head.getChild("extra");

        ModelSnapshotPool.Data outer = new ModelSnapshotPool.Data();
        ModelSnapshotPool.Data inner = new ModelSnapshotPool.Data();
        model.young = true;
        model.crouching = true;
        model.attackTime = 0.25F;
        model.rightArmPose = HumanoidModel.ArmPose.ITEM;
        assertTrue(outer.capture(model));

        model.young = false;
        model.crouching = false;
        model.attackTime = 0.75F;
        model.rightArmPose = HumanoidModel.ArmPose.BLOCK;
        model.head.xRot = 1.2F;
        model.head.visible = false;
        child.xRot = 2.0F;
        child.visible = false;
        assertTrue(inner.capture(model));

        model.attackTime = 1.0F;
        model.head.xRot = -0.9F;
        model.head.skipDraw = true;
        child.xRot = -1.5F;
        child.skipDraw = true;
        inner.restore();
        inner.clear();
        assertEquals(0.75F, model.attackTime);
        assertEquals(1.2F, model.head.xRot);
        assertFalse(model.head.visible);
        assertFalse(model.head.skipDraw);
        assertEquals(2.0F, child.xRot);
        assertFalse(child.visible);
        assertFalse(child.skipDraw);

        outer.restore();
        outer.clear();
        assertTrue(model.young);
        assertTrue(model.crouching);
        assertEquals(0.25F, model.attackTime);
        assertEquals(HumanoidModel.ArmPose.ITEM, model.rightArmPose);
        assertTrue(model.head.visible);
        assertEquals(0.1F, child.xRot);
        assertTrue(child.visible);
        assertFalse(inner.isActive());
        assertFalse(outer.isActive());
    }

    @Test
    void inheritedHandLayerIsolationHandlesSiblingsAndSoleSubclasses() {
        class FakeBaseHandLayer extends net.minecraft.client.renderer.entity.layers.RenderLayer<net.minecraft.world.entity.LivingEntity, net.minecraft.client.model.EntityModel<net.minecraft.world.entity.LivingEntity>> {
            FakeBaseHandLayer() { super(null); }
            @Override public void render(com.mojang.blaze3d.vertex.PoseStack s, net.minecraft.client.renderer.MultiBufferSource b, int l, net.minecraft.world.entity.LivingEntity e, float a, float c, float d, float f, float g, float h) {}
        }
        class ExtraSubHandLayer extends FakeBaseHandLayer {}
        class FakeArmorBase extends net.minecraft.client.renderer.entity.layers.RenderLayer<net.minecraft.world.entity.LivingEntity, net.minecraft.client.model.EntityModel<net.minecraft.world.entity.LivingEntity>> {
            FakeArmorBase() { super(null); }
            @Override public void render(com.mojang.blaze3d.vertex.PoseStack s, net.minecraft.client.renderer.MultiBufferSource b, int l, net.minecraft.world.entity.LivingEntity e, float a, float c, float d, float f, float g, float h) {}
        }
        class ExtraArmorSub extends FakeArmorBase {}

        var handHandler = new yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer<>();
        var armorHandler = new Object();
        Map<Class<?>, Object> patched = Map.of(FakeBaseHandLayer.class, handHandler, FakeArmorBase.class, armorHandler);

        FakeBaseHandLayer baseInstance = new FakeBaseHandLayer();
        ExtraSubHandLayer subInstance = new ExtraSubHandLayer();
        ExtraArmorSub armorSub = new ExtraArmorSub();

        // Sibling base hand layer present -> isolate subclass so held items are not duplicated.
        assertTrue(LayerFastPath.shouldIsolateInheritedHandLayer(
                ExtraSubHandLayer.class, patched, Map.of(), List.of(baseInstance, subInstance)));
        // Sole subclass without base sibling -> keep inheriting PatchedItemInHandLayer.
        assertFalse(LayerFastPath.shouldIsolateInheritedHandLayer(
                ExtraSubHandLayer.class, patched, Map.of(), List.of(subInstance)));
        // Subclass directly claimed -> do not isolate.
        assertFalse(LayerFastPath.shouldIsolateInheritedHandLayer(
                ExtraSubHandLayer.class, patched, Map.of(ExtraSubHandLayer.class, new Object()), List.of(baseInstance, subInstance)));
        // Armor subclass -> do not isolate (only PatchedItemInHandLayer).
        assertFalse(LayerFastPath.shouldIsolateInheritedHandLayer(
                ExtraArmorSub.class, patched, Map.of(), List.of(armorSub)));
    }

    @Test
    void renderEntityScopeCachesMirrorAndSlimAcrossNestingAndClears() {
        RenderEntityScope.clearAll();
        try {
            RenderEntityScope.Frame outerPrev = RenderEntityScope.enter(null, null);
            assertFalse(RenderEntityScope.isMirrorChecked(null));
            RenderEntityScope.markMirrorChecked(null);
            assertTrue(RenderEntityScope.isMirrorChecked(null));
            assertEquals(-1, RenderEntityScope.cachedSlim(null));
            RenderEntityScope.cacheSlim(null, true);
            assertEquals(1, RenderEntityScope.cachedSlim(null));

            RenderEntityScope.Frame innerPrev = RenderEntityScope.enter(null, null);
            assertFalse(RenderEntityScope.isMirrorChecked(null));
            assertEquals(-1, RenderEntityScope.cachedSlim(null));
            RenderEntityScope.cacheSlim(null, false);
            assertEquals(0, RenderEntityScope.cachedSlim(null));
            RenderEntityScope.exit(innerPrev);

            assertTrue(RenderEntityScope.isMirrorChecked(null));
            assertEquals(1, RenderEntityScope.cachedSlim(null));
            RenderEntityScope.exit(outerPrev);

            assertFalse(RenderEntityScope.isMirrorChecked(null));
            assertEquals(-1, RenderEntityScope.cachedSlim(null));
        } finally {
            RenderEntityScope.clearAll();
        }
    }

    @Test
    void syncedModelLayerFastPathFormatsKeysAndRestoresBatchedPartSpace() {
        assertEquals("layer/com.example.Layer@" + Integer.toHexString(0x1a2b),
                SyncedModelLayerFastPath.formatBaseKey("com.example.Layer", 0x1a2b));

        com.mojang.blaze3d.vertex.PoseStack stack = new com.mojang.blaze3d.vertex.PoseStack();
        stack.translate(1.0F, 2.0F, 3.0F);
        stack.mulPose(new org.joml.Quaternionf().rotateY(0.35F));
        org.joml.Matrix4f beforePose = new org.joml.Matrix4f(stack.last().pose());
        org.joml.Matrix3f beforeNormal = new org.joml.Matrix3f(stack.last().normal());

        com.mojang.blaze3d.vertex.PoseStack reference = new com.mojang.blaze3d.vertex.PoseStack();
        reference.last().pose().set(beforePose);
        reference.last().normal().set(beforeNormal);
        reference.pushPose();
        VanillaPoseSync.pushPartSpace(reference);
        org.joml.Matrix4f expectedPartPose = new org.joml.Matrix4f(reference.last().pose());
        org.joml.Matrix3f expectedPartNormal = new org.joml.Matrix3f(reference.last().normal());
        reference.popPose();

        SyncedModelLayerFastPath.resetBatches();
        try {
            var prev = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            assertEquals(expectedPartPose, stack.last().pose());
            assertTrue(expectedPartNormal.equals(stack.last().normal(), 1.0E-5F));

            // Simulate a layer mutating pose without popping a nested push.
            stack.translate(4.0F, -1.0F, 2.0F);
            SyncedModelLayerFastPath.restoreAfterFallback(stack, true);
            assertEquals(expectedPartPose, stack.last().pose());
            assertTrue(expectedPartNormal.equals(stack.last().normal(), 1.0E-5F));

            // Second fallback reuses part space without re-pushing.
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            SyncedModelLayerFastPath.restoreAfterFallback(stack, true);
            assertEquals(expectedPartPose, stack.last().pose());
            assertTrue(expectedPartNormal.equals(stack.last().normal(), 1.0E-5F));

            SyncedModelLayerFastPath.endBatch(prev);
            assertEquals(beforePose, stack.last().pose());
            assertEquals(beforeNormal, stack.last().normal());
        } finally {
            SyncedModelLayerFastPath.resetBatches();
        }
    }

    @Test
    void nestedEntityScopesAndBatchesPreserveOuterPoseDepthAndUnwindExceptions() throws Exception {
        DepthPoseStack stack = new DepthPoseStack();
        stack.translate(1.0F, 0.5F, -2.0F);
        stack.mulPose(new org.joml.Quaternionf().rotateY(0.4F));
        org.joml.Matrix4f rootPose = new org.joml.Matrix4f(stack.last().pose());
        org.joml.Matrix3f rootNormal = new org.joml.Matrix3f(stack.last().normal());

        RenderEntityScope.clearAll();
        SyncedModelLayerFastPath.resetBatches();
        try {
            // Non-nested baseline: depth 1 -> enter part space -> push (2) -> pop (1) -> end (1).
            var singleScope = RenderEntityScope.enter(null, null);
            var singleBatch = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            stack.pushPose();
            assertEquals(2, stack.awake$poseStack().size());
            stack.popPose();
            SyncedModelLayerFastPath.endBatch(singleBatch);
            RenderEntityScope.exit(singleScope);
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(rootPose, stack.last().pose());
            assertEquals(rootNormal, stack.last().normal());

            // Nested render with extra push on outer layer: inner exit must NOT pop outer pose or wipe part space.
            var outerScope = RenderEntityScope.enter(null, null);
            var outerBatch = SyncedModelLayerFastPath.beginBatch(stack, List.of());
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            org.joml.Matrix4f outerPartPose = new org.joml.Matrix4f(stack.last().pose());
            org.joml.Matrix3f outerPartNormal = new org.joml.Matrix3f(stack.last().normal());
            stack.pushPose();
            stack.translate(0.25F, -0.75F, 0.5F);
            stack.mulPose(new org.joml.Quaternionf().rotateX(0.3F));
            org.joml.Matrix4f outerLayerPose = new org.joml.Matrix4f(stack.last().pose());
            org.joml.Matrix3f outerLayerNormal = new org.joml.Matrix3f(stack.last().normal());
            assertEquals(2, stack.awake$poseStack().size());

            var innerScope = RenderEntityScope.enter(null, null);
            var innerBatch = SyncedModelLayerFastPath.beginBatch(stack, List.of());
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            stack.translate(5.0F, 1.0F, -3.0F);
            SyncedModelLayerFastPath.endBatch(innerBatch);
            RenderEntityScope.exit(innerScope);

            assertEquals(2, stack.awake$poseStack().size());
            assertEquals(outerLayerPose, stack.last().pose());
            assertEquals(outerLayerNormal, stack.last().normal());

            stack.popPose();
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(outerPartPose, stack.last().pose());
            assertEquals(outerPartNormal, stack.last().normal());

            // Nested render WITHOUT extra push must preserve outer active part-space matrices.
            var innerNoPushScope = RenderEntityScope.enter(null, null);
            var innerNoPushBatch = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            stack.translate(2.0F, 3.0F, 4.0F);
            SyncedModelLayerFastPath.endBatch(innerNoPushBatch);
            RenderEntityScope.exit(innerNoPushScope);
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(outerPartPose, stack.last().pose());
            assertEquals(outerPartNormal, stack.last().normal());

            // Three-level recursion on the same renderer plus exception unwind on innermost level.
            var lvl2 = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            org.joml.Matrix4f lvl2PartPose = new org.joml.Matrix4f(stack.last().pose());
            org.joml.Matrix3f lvl2PartNormal = new org.joml.Matrix3f(stack.last().normal());
            var lvl3Scope = RenderEntityScope.enter(null, null);
            var lvl3 = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            stack.pushPose();
            stack.translate(-9.0F, 4.0F, 1.0F);
            // Simulate exception inside inner render skipping endBatch(lvl3): unwindIncluding & scope exit clean only lvl3.
            var lvl3Owned = SyncedModelLayerFastPath.currentBatch();
            SyncedModelLayerFastPath.unwindIncluding(lvl3Owned);
            RenderEntityScope.exit(lvl3Scope);
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(lvl2PartPose, stack.last().pose());
            assertEquals(lvl2PartNormal, stack.last().normal());

            SyncedModelLayerFastPath.endBatch(lvl2);
            assertEquals(outerPartPose, stack.last().pose());
            assertEquals(outerPartNormal, stack.last().normal());

            SyncedModelLayerFastPath.endBatch(outerBatch);
            RenderEntityScope.exit(outerScope);
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(rootPose, stack.last().pose());
            assertEquals(rootNormal, stack.last().normal());

            // Unwound scope exit with leaked inner batch restores outer batch cleanly.
            var outS = RenderEntityScope.enter(null, null);
            var outB = SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            org.joml.Matrix4f outPartPose = new org.joml.Matrix4f(stack.last().pose());
            var errS = RenderEntityScope.enter(null, null);
            SyncedModelLayerFastPath.beginBatch(stack);
            assertTrue(SyncedModelLayerFastPath.enterPartSpace(stack));
            stack.pushPose();
            stack.translate(3.0F, 3.0F, 3.0F);
            RenderEntityScope.exit(errS); // inner threw before endBatch
            assertEquals(1, stack.awake$poseStack().size());
            assertEquals(outPartPose, stack.last().pose());
            SyncedModelLayerFastPath.endBatch(outB);
            RenderEntityScope.exit(outS);
            assertEquals(rootPose, stack.last().pose());
            assertEquals(rootNormal, stack.last().normal());
        } finally {
            RenderEntityScope.clearAll();
            SyncedModelLayerFastPath.resetBatches();
        }
    }

    @Test
    void armorShapeCacheOnlyCachesImmutableStaticHumanoidAndReflectsMutations() throws Exception {
        ArmorShapeCache.clear();
        try {
            HumanoidModel<?> model = createHumanoidModel();
            assertTrue(ArmorShapeCache.isCacheableStaticHumanoid(model));
            java.util.concurrent.atomic.AtomicInteger computes = new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.ToIntFunction<net.minecraft.client.model.Model> compute = m -> {
                computes.incrementAndGet();
                return referenceShapeOf(m);
            };

            int initial = ArmorShapeCache.shapeOf(model, compute);
            assertEquals(initial, referenceShapeOf(model));
            assertEquals(1, computes.get());
            assertEquals(initial, ArmorShapeCache.shapeOf(model, compute));
            assertEquals(1, computes.get(), "Static HumanoidModel should hit cache");

            // Add a visor child in place -> must NOT return stale cached hash.
            java.lang.reflect.Field childrenField = ModelPart.class.getDeclaredField("children");
            childrenField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, ModelPart> headChildren = (Map<String, ModelPart>) childrenField.get(model.head);
            ModelPart visor1 = new MeshDefinition().getRoot().addOrReplaceChild("v",
                    net.minecraft.client.model.geom.builders.CubeListBuilder.create()
                            .texOffs(0, 0).addBox(-4, -8, -5, 8, 2, 1),
                    net.minecraft.client.model.geom.PartPose.ZERO).bake(64, 64);
            headChildren.put("visor", visor1);
            assertFalse(ArmorShapeCache.isCacheableStaticHumanoid(model));
            int withVisor1 = ArmorShapeCache.shapeOf(model, compute);
            assertEquals(referenceShapeOf(model), withVisor1);
            assertNotEquals(initial, withVisor1);
            assertEquals(2, computes.get());

            // Replace visor child -> immediately updates hash.
            ModelPart visor2 = new MeshDefinition().getRoot().addOrReplaceChild("v",
                    net.minecraft.client.model.geom.builders.CubeListBuilder.create()
                            .texOffs(0, 0).addBox(-4, -7, -6, 8, 4, 2),
                    net.minecraft.client.model.geom.PartPose.ZERO).bake(64, 64);
            headChildren.put("visor", visor2);
            int withVisor2 = ArmorShapeCache.shapeOf(model, compute);
            assertEquals(referenceShapeOf(model), withVisor2);
            assertNotEquals(withVisor1, withVisor2);
            assertEquals(3, computes.get());

            // Remove visor child -> matches original shape.
            headChildren.remove("visor");
            assertTrue(ArmorShapeCache.isCacheableStaticHumanoid(model));
            assertEquals(initial, ArmorShapeCache.shapeOf(model, compute));

            // Resource reload clears cache.
            ArmorShapeCache.clear();
            assertEquals(initial, ArmorShapeCache.shapeOf(model, compute));
            assertEquals(4, computes.get());

            // Subclass of HumanoidModel never caches persistently.
            HumanoidModel<?> subclass = new HumanoidModel<>(
                    HumanoidModel.createMesh(CubeDeformation.NONE, 0.0F).getRoot().bake(64, 64)) {};
            assertFalse(ArmorShapeCache.isCacheableStaticHumanoid(subclass));
            int sub1 = ArmorShapeCache.shapeOf(subclass, compute);
            int sub2 = ArmorShapeCache.shapeOf(subclass, compute);
            assertEquals(sub1, sub2);
            assertEquals(6, computes.get());

            // Mutable ArrayList cubes list never caches persistently and reflects add/replace/remove.
            HumanoidModel<?> mutableCubes = createHumanoidModel();
            java.lang.reflect.Field cubesField = ModelPart.class.getDeclaredField("cubes");
            cubesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.ArrayList<ModelPart.Cube> list = new java.util.ArrayList<>((List<ModelPart.Cube>) cubesField.get(mutableCubes.head));
            cubesField.set(mutableCubes.head, list);
            assertFalse(ArmorShapeCache.isCacheableStaticHumanoid(mutableCubes));
            int baseCubeShape = ArmorShapeCache.shapeOf(mutableCubes, compute);
            ModelPart.Cube extraCube = net.minecraft.client.model.geom.builders.CubeListBuilder.create()
                    .texOffs(0, 0).addBox(0, 0, 0, 2, 2, 2)
                    .getCubes().get(0).bake(64, 64);
            list.add(extraCube);
            int addedCubeShape = ArmorShapeCache.shapeOf(mutableCubes, compute);
            assertEquals(referenceShapeOf(mutableCubes), addedCubeShape);
            assertNotEquals(baseCubeShape, addedCubeShape);
            list.set(list.size() - 1, net.minecraft.client.model.geom.builders.CubeListBuilder.create()
                    .texOffs(0, 0).addBox(1, 2, 3, 3, 3, 3)
                    .getCubes().get(0).bake(64, 64));
            int replacedCubeShape = ArmorShapeCache.shapeOf(mutableCubes, compute);
            assertEquals(referenceShapeOf(mutableCubes), replacedCubeShape);
            assertNotEquals(addedCubeShape, replacedCubeShape);
            list.remove(list.size() - 1);
            assertEquals(baseCubeShape, ArmorShapeCache.shapeOf(mutableCubes, compute));
        } finally {
            ArmorShapeCache.clear();
        }
    }

    private static int referenceShapeOf(net.minecraft.client.model.Model armorModel) {
        if (!(armorModel instanceof HumanoidModel<?> humanoid)) {
            return 0;
        }
        int shape = 1;
        for (ModelPart part : new ModelPart[]{
                humanoid.head, humanoid.hat, humanoid.body, humanoid.rightArm,
                humanoid.leftArm, humanoid.rightLeg, humanoid.leftLeg}) {
            shape = shape * 31 + referenceShapeOfPart(part);
        }
        return shape;
    }

    @SuppressWarnings("unchecked")
    private static int referenceShapeOfPart(ModelPart part) {
        if (part == null) {
            return 0;
        }
        try {
            java.lang.reflect.Field cubesField = ModelPart.class.getDeclaredField("cubes");
            cubesField.setAccessible(true);
            java.lang.reflect.Field childrenField = ModelPart.class.getDeclaredField("children");
            childrenField.setAccessible(true);
            java.lang.reflect.Field polygonsField = ModelPart.Cube.class.getDeclaredField("polygons");
            polygonsField.setAccessible(true);
            int shape = 17;
            for (ModelPart.Cube cube : (List<ModelPart.Cube>) cubesField.get(part)) {
                Object[] polygons = (Object[]) polygonsField.get(cube);
                for (Object polygon : polygons) {
                    if (polygon == null) continue;
                    java.lang.reflect.Field verticesField = polygon.getClass().getDeclaredField("vertices");
                    verticesField.setAccessible(true);
                    Object[] vertices = (Object[]) verticesField.get(polygon);
                    for (Object vertex : vertices) {
                        java.lang.reflect.Field posField = vertex.getClass().getDeclaredField("pos");
                        posField.setAccessible(true);
                        org.joml.Vector3f pos = (org.joml.Vector3f) posField.get(vertex);
                        shape = shape * 31 + Float.floatToIntBits(pos.x());
                        shape = shape * 31 + Float.floatToIntBits(pos.y());
                        shape = shape * 31 + Float.floatToIntBits(pos.z());
                    }
                }
            }
            for (Map.Entry<String, ModelPart> child : ((Map<String, ModelPart>) childrenField.get(part)).entrySet()) {
                shape = shape * 31 + child.getKey().hashCode();
                shape = shape * 31 + referenceShapeOfPart(child.getValue());
            }
            return shape;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final class DepthPoseStack extends com.mojang.blaze3d.vertex.PoseStack
            implements SyncedModelLayerFastPath.PoseStackDepth {
        private final java.util.Deque<Pose> backing;

        @SuppressWarnings("unchecked")
        DepthPoseStack() throws Exception {
            java.lang.reflect.Field f = com.mojang.blaze3d.vertex.PoseStack.class.getDeclaredField("poseStack");
            f.setAccessible(true);
            this.backing = (java.util.Deque<Pose>) f.get(this);
        }

        @Override
        public java.util.Deque<Pose> awake$poseStack() {
            return backing;
        }
    }

    @Test
    void armorPassEligibilityAndSheetFastPathMatchUpstream() {
        assertTrue(LayerFastPath.isArmorPassEligible(false, true, true, false, false, 0, 0));
        assertTrue(LayerFastPath.isArmorPassEligible(false, true, true, true, false, 1, 0));
        assertTrue(LayerFastPath.isArmorPassEligible(false, true, false, true, false, 2, 0));
        assertTrue(LayerFastPath.isArmorPassEligible(false, true, false, true, false, 0, 2));
        assertFalse(LayerFastPath.isArmorPassEligible(false, true, true, true, true, 2, 2));
        assertFalse(LayerFastPath.isArmorPassEligible(false, true, false, true, false, 1, 0));
        assertFalse(LayerFastPath.isArmorPassEligible(true, true, true, true, false, 2, 0));
        assertFalse(LayerFastPath.isArmorPassEligible(false, false, true, true, false, 2, 0));

        assertTrue(LayerFastPath.canSkipArmorSourceAnimation(false, true, false));
        assertTrue(LayerFastPath.canSkipArmorSourceAnimation(false, false, true));
        assertTrue(LayerFastPath.canSkipArmorSourceAnimation(false, true, true));
        assertFalse(LayerFastPath.canSkipArmorSourceAnimation(true, true, true));
        assertFalse(LayerFastPath.canSkipArmorSourceAnimation(false, false, false));

        for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            assertEquals("minecraft:textures/models/armor/" + slot.getName() + ".png",
                    LayerFastPath.defaultArmorSheet(slot));
        }
    }

    private static void assertPartEquals(ModelPart expected, ModelPart actual) {
        assertEquals(Float.floatToRawIntBits(expected.x), Float.floatToRawIntBits(actual.x));
        assertEquals(Float.floatToRawIntBits(expected.y), Float.floatToRawIntBits(actual.y));
        assertEquals(Float.floatToRawIntBits(expected.z), Float.floatToRawIntBits(actual.z));
        assertEquals(Float.floatToRawIntBits(expected.xRot), Float.floatToRawIntBits(actual.xRot));
        assertEquals(Float.floatToRawIntBits(expected.yRot), Float.floatToRawIntBits(actual.yRot));
        assertEquals(Float.floatToRawIntBits(expected.zRot), Float.floatToRawIntBits(actual.zRot));
        assertEquals(Float.floatToRawIntBits(expected.xScale), Float.floatToRawIntBits(actual.xScale));
        assertEquals(Float.floatToRawIntBits(expected.yScale), Float.floatToRawIntBits(actual.yScale));
        assertEquals(Float.floatToRawIntBits(expected.zScale), Float.floatToRawIntBits(actual.zScale));
    }

    private static HumanoidModel<?> createHumanoidModel() {
        MeshDefinition mesh = HumanoidModel.createMesh(CubeDeformation.NONE, 0.0F);
        return new HumanoidModel<>(mesh.getRoot().bake(64, 64));
    }

    private static Armature createHumanoidArmature() {
        String[] names = {"Head", "Chest", "Arm_R", "Arm_L", "Thigh_R", "Thigh_L"};
        Joint head = new Joint(names[0], 0, OpenMatrix4f.createTranslation(0, 1.5F, 0));
        Joint chest = new Joint(names[1], 1, OpenMatrix4f.createTranslation(0, 1.0F, 0));
        Joint armR = new Joint(names[2], 2, OpenMatrix4f.createTranslation(-0.35F, 1.3F, 0));
        Joint armL = new Joint(names[3], 3, OpenMatrix4f.createTranslation(0.35F, 1.3F, 0));
        Joint thighR = new Joint(names[4], 4, OpenMatrix4f.createTranslation(-0.12F, 0.7F, 0));
        Joint thighL = new Joint(names[5], 5, OpenMatrix4f.createTranslation(0.12F, 0.7F, 0));
        chest.addSubJoints(head, armR, armL, thighR, thighL);
        Armature armature = new Armature("humanoid", 6, chest, Map.of(
                names[0], head, names[1], chest, names[2], armR, names[3], armL, names[4], thighR, names[5], thighL));
        armature.bakeOriginMatrices();
        return armature;
    }
}
