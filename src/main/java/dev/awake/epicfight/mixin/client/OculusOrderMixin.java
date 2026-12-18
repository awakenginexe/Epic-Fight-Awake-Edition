// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.OculusOrderFastPath;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.EnumMap;
import java.util.List;

@Pseudo
@Mixin(targets = "net.irisshaders.batchedentityrendering.impl.ordering.GraphTranslucencyRenderOrderManager", remap = false)
abstract class OculusOrderMixin {
    @Shadow @Final private EnumMap<?, ?> types;

    @Inject(method = "getRenderOrder()Ljava/util/List;", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastRenderOrder(CallbackInfoReturnable<List<RenderType>> callback) {
        List<RenderType> ordered = OculusOrderFastPath.tryGetRenderOrder(getClass(), types);
        if (ordered != null) callback.setReturnValue(ordered);
    }

    @Inject(method = "reset()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastReset(CallbackInfo callback) {
        if (OculusOrderFastPath.tryReset(getClass(), types)) callback.cancel();
    }

    @Inject(method = "resetType(Lnet/irisshaders/batchedentityrendering/impl/TransparencyType;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastResetType(@Coerce Object type, CallbackInfo callback) {
        if (OculusOrderFastPath.tryResetType(getClass(), types, type)) callback.cancel();
    }
}
