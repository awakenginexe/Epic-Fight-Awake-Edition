// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.RenderEntityScope;
import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.rebake.TemplateRig;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.layer.SyncedModelLayer;
import yesman.epicfight.main.EpicFightMod;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = SyncedModelLayer.class, remap = false)
abstract class SyncedModelLayerMixin {
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Inject(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/RenderLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = @At("HEAD"), cancellable = true)
    private void awake$fastSyncedLayer(LivingEntityPatch entitypatch, LivingEntity entityliving,
                                       RenderLayer vanillaLayer, PoseStack poseStack,
                                       MultiBufferSource buffer, int packedLight,
                                       OpenMatrix4f[] poses, float bob, float yRot,
                                       float xRot, float partialTicks, CallbackInfo ci) {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        if (vanillaLayer == null) {
            ci.cancel();
            return;
        }
        if (vanillaLayer instanceof HumanoidArmorLayer<?, ?, ?> || !SyncedModelLayerFastPath.hasLookup()) {
            SyncedModelLayerFastPath.flushBatch(poseStack);
            return;
        }
        boolean slim = TemplateRig.isSlim(entityliving);
        String key = SyncedModelLayerFastPath.layerKey(vanillaLayer, slim);
        SyncedModelLayerFastPath.Status status = SyncedModelLayerFastPath.lookup(key, RenderEntityScope.nowMs());
        if (status != SyncedModelLayerFastPath.Status.SKIP) {
            SyncedModelLayerFastPath.flushBatch(poseStack);
            return;
        }
        boolean batched = SyncedModelLayerFastPath.enterPartSpace(poseStack);
        try {
            vanillaLayer.render(poseStack, buffer, packedLight, entityliving, 0.0F, 0.0F, partialTicks, bob, yRot, xRot);
        } catch (Exception e) {
            EpicFightMod.LOGGER.debug("A render layer failed to draw: {}", e.toString());
        } finally {
            SyncedModelLayerFastPath.restoreAfterFallback(poseStack, batched);
        }
        ci.cancel();
    }
}
