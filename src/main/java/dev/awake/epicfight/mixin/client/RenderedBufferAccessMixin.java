// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.awake.epicfight.client.BufferBuilderAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BufferBuilder.RenderedBuffer.class)
abstract class RenderedBufferAccessMixin implements BufferBuilderAccess.Rendered {
    @Override @Accessor("this$0") public abstract BufferBuilder awake$owner();
    @Override @Accessor("pointer") public abstract int awake$pointer();
}
