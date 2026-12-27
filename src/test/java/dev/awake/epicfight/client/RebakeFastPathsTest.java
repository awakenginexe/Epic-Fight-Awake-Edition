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
