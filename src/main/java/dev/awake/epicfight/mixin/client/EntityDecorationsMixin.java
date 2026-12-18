// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.util.Mth;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.utils.math.Vec2i;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.util.Map;
import java.util.stream.Stream;

@Mixin(value = EntityDecorations.class, remap = false)
abstract class EntityDecorationsMixin implements LayerFastPath.DecorationsAccess {
    @Shadow @Final private Map<?, ?> overlay;
    @Shadow @Final private Map<?, ?> colors;
    @Shadow @Final private Map<?, ?> lights;
    @Shadow @Final private Map<?, ?> decorationOverlays;

    @Override public boolean awake$hasColors() { return !colors.isEmpty(); }
    @Override public boolean awake$hasLights() { return !lights.isEmpty(); }
    @Override public boolean awake$hasOverlay() { return !overlay.isEmpty(); }
    @Override public boolean awake$hasDecorationOverlays() { return !decorationOverlays.isEmpty(); }

    @Inject(method = "modifyColor", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyColorLoop(Vector4f color, float partialTicks, CallbackInfo callback) {
        if (colors.isEmpty() && LayerFastPath.stockDecorations()) {
            color.x = Mth.clamp(color.x, 0.0F, 1.0F);
            color.y = Mth.clamp(color.y, 0.0F, 1.0F);
            color.z = Mth.clamp(color.z, 0.0F, 1.0F);
            color.w = Mth.clamp(color.w, 0.0F, 1.0F);
            callback.cancel();
        }
    }

    @Inject(method = "modifyLight", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyLightLoop(Vec2i light, float partialTicks, CallbackInfo callback) {
        if (lights.isEmpty() && LayerFastPath.stockDecorations()) {
            light.x = Mth.clamp(light.x, 0, 15);
            light.y = Mth.clamp(light.y, 0, 15);
            callback.cancel();
        }
    }

    @Inject(method = "modifyOverlay", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyOverlayLoop(Vec2i ov, float partialTicks, CallbackInfo callback) {
        if (overlay.isEmpty() && LayerFastPath.stockDecorations()) {
            ov.x = Mth.clamp(ov.x, 0, 15);
            ov.y = Mth.clamp(ov.y, 0, 15);
            callback.cancel();
        }
    }

    @Inject(method = "listDecorationOverlays", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$emptyOverlays(CallbackInfoReturnable<Stream<?>> callback) {
        if (decorationOverlays.isEmpty() && LayerFastPath.stockDecorations()) {
            callback.setReturnValue(Stream.empty());
        }
    }
}
