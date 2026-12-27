// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.CpuSkinning;
import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableArmorItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.rebake.RebakedMesh;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = WearableItemLayer.class, remap = false)
abstract class ArmorPassMixin {
    @Shadow @Final private boolean firstPersonModel;

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/RenderLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = @At(value = "INVOKE",
                    target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V"),
            require = 0)
    private void awake$guardArmorPassLifecycle(WearableItemLayer self, LivingEntityPatch patch, LivingEntity entity,
                                               HumanoidArmorLayer layer, PoseStack stack, MultiBufferSource buf,
                                               int light, OpenMatrix4f[] poses, float bob, float yRot, float xRot,
                                               float partialTicks) {
        try {
            self.renderLayer(patch, entity, layer, stack, buf, light, poses, bob, yRot, xRot, partialTicks);
        } finally {
            if (RenderSystem.isOnRenderThread()) CpuSkinning.setArmorPassMesh(null);
        }
    }

    @Inject(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = {@At("HEAD"), @At("RETURN")}, require = 0)
    private void awake$clearPass(CallbackInfo callback) {
        if (RenderSystem.isOnRenderThread()) CpuSkinning.setArmorPassMesh(null);
    }

    @Inject(method = "getArmorModel", at = @At("RETURN"), require = 0)
    private void awake$selectArmorPass(HumanoidArmorLayer<?, ?, ?> layer, HumanoidModel<?> vanillaModel, Model model,
                                      LivingEntity entity, ArmorItem item, ItemStack stack, EquipmentSlot slot,
                                      CallbackInfoReturnable<SkinnedMesh> callback) {
        Class<?> renderer = getClass();
        if (!RenderSystem.isOnRenderThread() || renderer != WearableItemLayer.class) return;
        Class<?> type = item.getClass();
        boolean repeated = type == DyeableArmorItem.class || type == ArmorItem.class
                && (stack.getTagElement("Trim") != null || stack.isEnchanted());
        SkinnedMesh mesh = callback.getReturnValue();
        boolean eligible = mesh instanceof RebakedMesh rebaked
                ? LayerFastPath.isArmorPassEligible(firstPersonModel, model == vanillaModel, repeated, true,
                        rebaked.hasVertexTints(), rebaked.extraPasses().size(), rebaked.capturedPasses().size())
                : LayerFastPath.isArmorPassEligible(firstPersonModel, model == vanillaModel, repeated, false,
                        false, 0, 0);
        CpuSkinning.setArmorPassMesh(eligible ? mesh : null);
    }
}
