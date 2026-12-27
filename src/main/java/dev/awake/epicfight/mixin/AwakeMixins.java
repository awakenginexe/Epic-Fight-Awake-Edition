// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeConfig.TransformFeedbackSkinning;
import dev.awake.epicfight.client.compat.BetterCombatEquipmentPatcher;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public final class AwakeMixins implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return shouldApply(mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1), AwakeConfig.INSTANCE);
    }

    public static boolean shouldApply(String simpleName, AwakeConfig config) {
        return switch (simpleName) {
            case "PoseMixin", "JointTransformMixin" -> config.jointMath;
            case "ObbAccess", "ObbColliderMixin" -> config.collisionMath;
            case "CpuSkinningMixin" -> config.cpuSkinning;
            case "TranslucentBufferSourceMixin", "IndexedTriangleBufferMixin" -> config.indexedTranslucentGeometry;
            case "SamplerNameMixin", "SamplerLocationMixin" -> config.computeUniformCache;
            case "StreamUploadMixin" -> config.persistentUploads;
            case "TriangleSortingMixin" -> config.triangleSorting;
            case "SortedDrawMixin", "SortedPointsMixin" -> config.diagnostics;
            case "SortCenterScopeMixin" -> config.triangleCenterReuse || config.reuseTriangleOrder;
            case "OculusSegmentMixin" -> config.oculusSegmentSorting;
            case "IndigoItemMixin" -> config.indigoItemQuads;
            case "IndigoBulkQuadMixin" -> config.heldItemBulkQuads || config.diagnostics;
            case "BetterCombatKeyMixin" -> config.liveItemKeys || config.diagnostics;
            case "DisplayRecipesMixin" -> config.reuseDisplayRecipes;
            case "ArmatureJointIndexMixin" -> config.jointIndex;
            case "ClientAnimatorMixin" -> config.clientComposition || config.epicFightClientTick
                    || config.idleLod || config.smoothPoseLod || config.retainedIdleGeometry;
            case "IdleRenderMixin" -> config.idleLod || config.distantArmorTrims || config.distantMobRenderer || config.diagnostics;
            case "DistantMobRenderMixin", "VisualDecorationAccess", "PatchedLayersAccess" -> config.distantMobRenderer;
            case "RetainedBodyMixin" -> config.retainedIdleGeometry;
            case "VanillaPartAccess" -> config.retainedIdleGeometry || config.reuseArmorPasses || config.compiledSkinning
                    || config.epicFightLayerFastPath
                    || config.transformFeedbackSkinning != TransformFeedbackSkinning.OFF;
            case "ArmorPassMixin" -> config.reuseArmorPasses;
            case "MeshReloadMixin" -> config.retainedIdleGeometry || config.distantMobRenderer
                    || config.reuseArmorPasses || config.cacheAtlasUvs || config.cacheArmorTrims
                    || config.compiledSkinning || config.persistentUploads || config.smoothPoseLod
                    || config.gpuSafety;
            case "ArmorTrimBudgetMixin" -> config.distantArmorTrims || config.cacheArmorTrims;
            case "TrailStorageMixin" -> config.trailStorage;
            case "AfterimageDirectionsMixin" -> config.afterimageDirections;
            case "ParticlePoseStackMixin" -> config.particlePoseStack;
            case "ComputeCapabilitiesMixin", "ComputeMeshMixin", "ComputePoseBufferMixin" -> config.gpuSafety;
            case "ComputeUploadMixin", "ComputeVisibilityMixin" -> config.computeUpload;
            case "ComputeUniformMixin" -> config.computeUniformCache;
            case "ComputeBindMixin", "ComputeUniformValueMixin", "ComputeFormatMixin" -> config.computeStateElision;
            case "ComputeOutputCleanupMixin" -> config.computeOutputCleanup;
            // render-impl
            case "AnimationClipMixin" -> config.jointMath;
            case "OculusOrderMixin" -> config.oculusOrderFastPath;
            case "BufferBuilderAccessMixin" -> config.bulkVertexSubmission || config.oculusSegmentSorting
                    || config.triangleSorting || config.persistentUploads;
            case "RenderedBufferAccessMixin" -> config.persistentUploads;
            case "PatchedLayerDispatchMixin", "EntityDecorationsMixin", "WearableTextureMixin",
                    "StuckInBodyLayerMixin", "StaticMeshInitMixin",
                    "BodyDeformationMixin", "ModelOverlaysMixin", "ModelOverlaysRecorderMixin",
                    "VanillaPoseSyncMixin", "ModelSnapshotMixin",
                    "RenderEntityScopeMixin", "PlayerMirrorCacheMixin", "TemplateRigSlimMixin",
                    "RenderLayerKeyMixin", "LivingEntityRendererLayersAccessor", "PoseStackDepthAccessor", "WornRebakerFastPathMixin",
                    "SyncedModelLayerMixin", "PatchedItemInHandLayerMixin",
                    "RebakedMeshAccessMixin", "ArmorRebakerFastPathMixin",
                    "WearableItemLayerMixin" -> config.epicFightLayerFastPath;
            // equip-impl
            case "BetterCombatEquipmentMixin" -> config.betterCombatSlotGuard;
            case "ApprenticeCodexGauntletMixin", "ApprenticeCodexOverchargeMixin" -> config.apprenticeCodexGuards;
            case "FreezingAnimationMixin" -> config.notEnoughAnimationsFreezeOrder;
            // sim-impl
            case "EntityDecorationsTickMixin", "AnimationPlayerTickMixin" -> config.epicFightClientTick;
            case "ClientLevelAnimateTickMixin" -> config.clientAnimateTickFastPath;
            case "AccessoriesContainerMixin", "AccessoriesEnchantmentMixin",
                    "AccessoriesRenderLayerMixin" -> config.accessoriesClientFastPath;
            case "TravelOpticsClimbMixin", "CuriosInventoryWrapperMixin",
                    "CuriosStacksHandlerMixin", "CuriosDynamicStackMixin", "CuriosItemHandlerHookMixin",
                    "CuriosWingCacheMixin", "KaleidoscopeTavernCuriosMixin" -> config.curiosIcarusClientFastPath;
            case "SophisticatedBackpacksMixin" -> config.accessoriesClientFastPath && config.curiosIcarusClientFastPath;
            case "BossesUnleashedDashCapMixin" -> config.bossesUnleashedCapabilityFix;
            case "MCreatorClientTickMixin", "MofuAnimationFactoryMixin", "MofuAsteroidTickMixin" -> config.mcreatorClientTickFastPath;
            case "PehkuiScaleEntityMixin", "PehkuiScaleDataMixin", "PehkuiScaleTypeOrdinalMixin", "PehkuiScaleUtilsMixin" -> config.pehkuiClientScaleCache;
            case "ApoliPowerModifyMixin" -> config.apoliClientTickFastPath;
            default -> throw new IllegalStateException("No configuration for " + simpleName);
        };
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public List<String> getMixins() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
    @Override
    public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {
        // equip-impl
        BetterCombatEquipmentPatcher.postApply(name, node, mixin);
    }
}
