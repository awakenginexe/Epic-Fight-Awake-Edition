// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.ClientLifecycle;
import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.client.model.Model;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableArmorItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.rebake.ArmorRebaker;

import java.util.WeakHashMap;

@Mixin(value = ArmorRebaker.class, remap = false)
abstract class ArmorRebakerFastPathMixin {
    @Unique private static final WeakHashMap<Model, Integer> AWAKE_SHAPE_CACHE = new WeakHashMap<>();
    @Unique private static boolean awake$cachingShape;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void awake$registerClear(CallbackInfo ci) {
        ClientLifecycle.onDisconnectOrUnload(AWAKE_SHAPE_CACHE::clear);
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private static void awake$clearShapeCache(CallbackInfo ci) {
        AWAKE_SHAPE_CACHE.clear();
    }

    @Inject(method = "shapeOf", at = @At("HEAD"), cancellable = true)
    private static void awake$cachedShapeOf(Model armorModel, CallbackInfoReturnable<Integer> cir) {
        if (armorModel == null || awake$cachingShape || !RenderSystem.isOnRenderThread()) {
            return;
        }
        Integer cached = AWAKE_SHAPE_CACHE.get(armorModel);
        if (cached != null) {
            cir.setReturnValue(cached);
        } else {
            awake$cachingShape = true;
        }
    }

    @Inject(method = "shapeOf", at = @At("RETURN"))
    private static void awake$storeShapeOf(Model armorModel, CallbackInfoReturnable<Integer> cir) {
        if (awake$cachingShape) {
            awake$cachingShape = false;
            if (armorModel != null && RenderSystem.isOnRenderThread()) {
                AWAKE_SHAPE_CACHE.put(armorModel, cir.getReturnValueI());
            }
        }
    }

    @Inject(method = "sheetOf", at = @At("HEAD"), cancellable = true)
    private static void awake$vanillaSheetOf(LivingEntity entity, ItemStack stack, EquipmentSlot slot,
                                             CallbackInfoReturnable<String> cir) {
        Class<?> itemClass = stack.getItem().getClass();
        if (itemClass == ArmorItem.class || itemClass == DyeableArmorItem.class) {
            cir.setReturnValue(LayerFastPath.defaultArmorSheet(slot));
        }
    }
}
