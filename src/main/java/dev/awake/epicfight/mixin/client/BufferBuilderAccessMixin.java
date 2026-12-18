// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultedVertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.awake.epicfight.client.BufferBuilderAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.nio.ByteBuffer;

@Mixin(BufferBuilder.class)
abstract class BufferBuilderAccessMixin extends DefaultedVertexConsumer
        implements BufferBuilderAccess, BufferBuilderAccess.Defaulted {
    @Override @Accessor("format") public abstract VertexFormat awake$format();
    @Override @Accessor("mode") public abstract VertexFormat.Mode awake$mode();
    @Override @Accessor("buffer") public abstract ByteBuffer awake$buffer();
    @Override @Accessor("vertices") public abstract int awake$vertices();
    @Override @Accessor("nextElementByte") public abstract int awake$nextElementByte();
    @Override @Accessor("renderedBufferPointer") public abstract int awake$renderedBufferPointer();
    @Override public boolean awake$defaultColorSet() { return super.defaultColorSet; }
}
