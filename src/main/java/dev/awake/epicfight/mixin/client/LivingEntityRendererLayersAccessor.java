// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(value = LivingEntityRenderer.class, remap = true)
interface LivingEntityRendererLayersAccessor {
    @Accessor("layers")
    List<RenderLayer<?, ?>> awake$layers();
}
