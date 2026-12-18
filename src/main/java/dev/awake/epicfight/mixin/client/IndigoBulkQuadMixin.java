// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.awake.epicfight.client.held.HeldItemBulkQuads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.AbstractRenderContext", remap = false, priority = 1500)
abstract class IndigoBulkQuadMixin {
    @Inject(method = "bufferQuad(Lnet/fabricmc/fabric/impl/client/indigo/renderer/mesh/MutableQuadViewImpl;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$bulkQuad(@Coerce Object quad, VertexConsumer vertexConsumer, CallbackInfo ci) throws Throwable {
        if (HeldItemBulkQuads.tryEmit(this, quad, vertexConsumer)) {
            ci.cancel();
        }
    }
}
