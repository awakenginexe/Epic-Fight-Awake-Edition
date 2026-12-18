// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;

import java.util.Locale;

@Mixin(value = WearableItemLayer.class, remap = false)
abstract class WearableTextureMixin {
    @Unique private static final EquipmentSlot[] AWAKE_ARMOR_SLOTS = {
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    @Redirect(method = "renderLayer(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/EquipmentSlot;values()[Lnet/minecraft/world/entity/EquipmentSlot;"),
            require = 0)
    private EquipmentSlot[] awake$armorSlots() {
        return AWAKE_ARMOR_SLOTS;
    }

    @Redirect(method = "getArmorResource", at = @At(value = "INVOKE",
            target = "Ljava/lang/String;format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"),
            require = 0)
    private static String awake$formatArmorResource(Locale locale, String format, Object[] args) {
        return LayerFastPath.formatArmorResource(locale, format, args);
    }

    @Redirect(method = "getArmorTexture", at = @At(value = "INVOKE",
            target = "Ljava/lang/String;format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"),
            require = 0)
    private String awake$formatArmorTexture(String format, Object[] args) {
        return LayerFastPath.formatArmorTexturePath(format, args);
    }
}
