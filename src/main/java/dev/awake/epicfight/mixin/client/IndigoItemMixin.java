// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.awake.epicfight.client.IndigoQuads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.AbstractRenderContext", remap = false)
abstract class IndigoItemMixin {
    // Indigo 1.5.3 initializes i=0 inside the BufferBuilder branch. Never change its branch choice.
    @ModifyVariable(method = "bufferQuad", argsOnly = true, ordinal = 0, require = 0,
            at = @At(value = "CONSTANT", args = "intValue=0", ordinal = 0))
    private VertexConsumer awake$itemWriter(VertexConsumer consumer) {
        return IndigoQuads.writer(getClass(), consumer);
    }
}
