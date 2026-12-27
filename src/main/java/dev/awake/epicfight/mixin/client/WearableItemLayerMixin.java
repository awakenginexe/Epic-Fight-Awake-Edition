// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.ClientLifecycle;
import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.rebake.ArmorRebaker;
import yesman.epicfight.api.client.model.rebake.ModelSnapshot;
import yesman.epicfight.api.client.model.rebake.RebakedMesh;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;

import java.util.HashSet;
import java.util.Set;

@Mixin(value = WearableItemLayer.class, remap = false)
abstract class WearableItemLayerMixin {
    @Unique private static final Set<EmptyArmorKey> AWAKE_EMPTY_MODELS = new HashSet<>();

    @Unique
    private record EmptyArmorKey(ResourceLocation id, EquipmentSlot slot, int tint, String layer, int shape, String sheet) {}

    @Unique private SkinnedMesh awake$currentMesh;
    @Unique private boolean awake$skipArmorAnim;

    @Shadow
    private static ResourceLocation withEpicFightOverride(ResourceLocation rl) {
        throw new AssertionError();
    }

    @Shadow
    public static ResourceLocation getArmorResource(Entity entity, ItemStack stack, EquipmentSlot slot, String type) {
        throw new AssertionError();
    }

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void awake$registerClear(CallbackInfo ci) {
        ClientLifecycle.onDisconnectOrUnload(AWAKE_EMPTY_MODELS::clear);
    }

    @Inject(method = "clearModels", at = @At("HEAD"))
    private static void awake$clearEmptyModels(CallbackInfo ci) {
        AWAKE_EMPTY_MODELS.clear();
    }

    @Inject(method = "getArmorModel", at = @At("HEAD"), cancellable = true)
    private void awake$skipSettledEmptyLayer(HumanoidArmorLayer<?, ?, ?> vanillaLayer, HumanoidModel<?> defaultModel,
                                             Model armorModel, LivingEntity entityliving, ArmorItem armorItem,
                                             ItemStack itemstack, EquipmentSlot slot,
                                             CallbackInfoReturnable<SkinnedMesh> cir) {
        if (!RenderSystem.isOnRenderThread() || vanillaLayer.getClass() == HumanoidArmorLayer.class) {
            return;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(armorItem);
        if (id == null) return;
        EmptyArmorKey key = new EmptyArmorKey(id, slot, ArmorRebaker.tintOf(itemstack),
                vanillaLayer.getClass().getName(), ArmorRebaker.shapeOf(armorModel),
                ArmorRebaker.sheetOf(entityliving, itemstack, slot));
        if (AWAKE_EMPTY_MODELS.contains(key)) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "getArmorModel", at = @At("RETURN"))
    private void awake$recordSettledEmptyLayer(HumanoidArmorLayer<?, ?, ?> vanillaLayer, HumanoidModel<?> defaultModel,
                                               Model armorModel, LivingEntity entityliving, ArmorItem armorItem,
                                               ItemStack itemstack, EquipmentSlot slot,
                                               CallbackInfoReturnable<SkinnedMesh> cir) {
        SkinnedMesh mesh = cir.getReturnValue();
        if (mesh != null || !RenderSystem.isOnRenderThread() || vanillaLayer.getClass() == HumanoidArmorLayer.class) {
            return;
        }
        if (ArmorRebaker.hasGivenUp(entityliving, itemstack, slot, vanillaLayer)) {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(armorItem);
            if (id != null) {
                AWAKE_EMPTY_MODELS.add(new EmptyArmorKey(id, slot, ArmorRebaker.tintOf(itemstack),
                        vanillaLayer.getClass().getName(), ArmorRebaker.shapeOf(armorModel),
                        ArmorRebaker.sheetOf(entityliving, itemstack, slot)));
            }
        }
    }

    @Inject(method = "renderPiece", at = @At("HEAD"))
    private void awake$resetPieceFlags(CallbackInfo ci) {
        awake$currentMesh = null;
        awake$skipArmorAnim = false;
    }

    @Inject(method = "renderPiece", at = @At("RETURN"))
    private void awake$clearPieceFlags(CallbackInfo ci) {
        awake$currentMesh = null;
        awake$skipArmorAnim = false;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;getArmorModel(Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;Lnet/minecraft/client/model/HumanoidModel;Lnet/minecraft/client/model/Model;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ArmorItem;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/EquipmentSlot;)Lyesman/epicfight/api/client/model/SkinnedMesh;"))
    private SkinnedMesh awake$inspectArmorMesh(WearableItemLayer self, HumanoidArmorLayer vanillaLayer,
                                               HumanoidModel defaultModel, Model armorModel, LivingEntity entityliving,
                                               ArmorItem armorItem, ItemStack itemstack, EquipmentSlot slot) {
        SkinnedMesh mesh = awake$callGetArmorModel(vanillaLayer, defaultModel, armorModel, entityliving, armorItem, itemstack, slot);
        awake$currentMesh = mesh;
        awake$skipArmorAnim = LayerFastPath.canSkipArmorSourceAnimation(mesh, armorModel);
        return mesh;
    }

    @Shadow
    private SkinnedMesh getArmorModel(HumanoidArmorLayer<?, ?, ?> vanillaLayer, HumanoidModel<?> defaultModel,
                                      Model armorModel, LivingEntity entityliving, ArmorItem armorItem,
                                      ItemStack itemstack, EquipmentSlot slot) {
        throw new AssertionError();
    }

    @Unique
    private SkinnedMesh awake$callGetArmorModel(HumanoidArmorLayer<?, ?, ?> vanillaLayer, HumanoidModel<?> defaultModel,
                                                Model armorModel, LivingEntity entityliving, ArmorItem armorItem,
                                                ItemStack itemstack, EquipmentSlot slot) {
        return getArmorModel(vanillaLayer, defaultModel, armorModel, entityliving, armorItem, itemstack, slot);
    }

    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/api/client/model/rebake/ModelSnapshot;of(Lnet/minecraft/client/model/Model;)Lyesman/epicfight/api/client/model/rebake/ModelSnapshot;"))
    private ModelSnapshot awake$skipSnapshotForStaticRebaked(Model model) {
        return awake$skipArmorAnim ? null : ModelSnapshot.of(model);
    }

    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;driveSourceAnimation(Lnet/minecraft/client/model/Model;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/RenderLayer;FFFF)V"))
    private void awake$skipAnimationForStaticRebaked(Model armorModel, LivingEntity entityliving,
                                                     RenderLayer<?, ?> vanillaLayer, float bob, float yRot,
                                                     float xRot, float partialTicks) {
        if (!awake$skipArmorAnim) {
            awake$callDriveSourceAnimation(armorModel, entityliving, vanillaLayer, bob, yRot, xRot, partialTicks);
        }
    }

    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/api/client/model/rebake/RebakedMesh;bindAnimationSource(Lnet/minecraft/client/model/HumanoidModel;)V"))
    private void awake$skipBindForStaticRebaked(RebakedMesh mesh, HumanoidModel<?> model) {
        if (!awake$skipArmorAnim) {
            mesh.bindAnimationSource(model);
        }
    }

    @Shadow
    private static void driveSourceAnimation(Model armorModel, LivingEntity entityliving,
                                             RenderLayer<?, ?> vanillaLayer, float bob, float yRot,
                                             float xRot, float partialTicks) {
        throw new AssertionError();
    }

    @Unique
    private static void awake$callDriveSourceAnimation(Model armorModel, LivingEntity entityliving,
                                                       RenderLayer<?, ?> vanillaLayer, float bob, float yRot,
                                                       float xRot, float partialTicks) {
        driveSourceAnimation(armorModel, entityliving, vanillaLayer, bob, yRot, xRot, partialTicks);
    }

    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;getArmorResource(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/EquipmentSlot;Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;"))
    private ResourceLocation awake$skipUndyedOverlayResource(Entity entity, ItemStack stack, EquipmentSlot slot, String type) {
        if ("overlay".equals(type) && awake$isUndyed(stack)) {
            return null;
        }
        return getArmorResource(entity, stack, slot, type);
    }

    @Redirect(method = "renderPiece", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;withEpicFightOverride(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/resources/ResourceLocation;"))
    private ResourceLocation awake$skipNullOverlayOverride(ResourceLocation rl) {
        return rl == null ? null : withEpicFightOverride(rl);
    }

    @Redirect(method = "drawUnrecorded", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;getArmorResource(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/EquipmentSlot;Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;"))
    private ResourceLocation awake$skipUndyedUnrecordedOverlay(Entity entity, ItemStack stack, EquipmentSlot slot, String type) {
        if ("overlay".equals(type) && awake$isUndyed(stack)) {
            return null;
        }
        return getArmorResource(entity, stack, slot, type);
    }

    @Redirect(method = "drawUnrecorded", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/WearableItemLayer;withEpicFightOverride(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/resources/ResourceLocation;"))
    private ResourceLocation awake$skipNullUnrecordedOverride(ResourceLocation rl) {
        return rl == null ? null : withEpicFightOverride(rl);
    }

    @Unique
    private boolean awake$isUndyed(ItemStack stack) {
        return !(stack.getItem() instanceof DyeableLeatherItem)
                || (awake$currentMesh instanceof RebakedMesh rebaked && rebaked.coloursObserved());
    }
}
