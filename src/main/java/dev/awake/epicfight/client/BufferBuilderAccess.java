// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;

import java.nio.ByteBuffer;

public interface BufferBuilderAccess {
    VertexFormat awake$format();
    VertexFormat.Mode awake$mode();
    ByteBuffer awake$buffer();
    int awake$vertices();
    int awake$nextElementByte();
    int awake$renderedBufferPointer();

    interface Defaulted {
        boolean awake$defaultColorSet();
    }

    interface Rendered {
        BufferBuilder awake$owner();
        int awake$pointer();
    }
}
