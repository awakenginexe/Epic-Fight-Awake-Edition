// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.StockRenderTypes;
import dev.awake.epicfight.client.TranslucentBatch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MultiBufferSource.BufferSource.class, remap = false)
abstract class TranslucentBufferSourceMixin {
    @Inject(method = {"getBuffer", "m_6299_"}, at = @At("RETURN"))
    private void awake$markEntityBatch(RenderType type, CallbackInfoReturnable<VertexConsumer> callback) {
        VertexConsumer consumer = callback.getReturnValue();
        boolean eligible = RenderSystem.isOnRenderThread() && ComputePolicy.inWorldPass()
                && (Object) this == Minecraft.getInstance().renderBuffers().bufferSource()
                && type.mode() == VertexFormat.Mode.TRIANGLES && type.format() == DefaultVertexFormat.NEW_ENTITY
                && StockRenderTypes.sortedEntityTranslucent(type) && TranslucentBatch.supported();
        BufferBuilder builder = consumer instanceof BufferBuilder raw ? raw : TranslucentBatch.ownerBuilder(consumer);
        if (builder instanceof TranslucentBatch.Buffer indexed) {
            boolean allow = eligible && (consumer == builder || TranslucentBatch.builder(consumer) == builder);
            indexed.awake$allowIndexedGeometry(allow);
        }
    }
}
