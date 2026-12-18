// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.awake.epicfight.client.StreamDraw;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BufferUploader.class, remap = false, priority = 1100)
abstract class StreamUploadMixin {
    @Inject(method = {"_drawWithShader", "m_231211_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$stream(BufferBuilder.RenderedBuffer buffer, CallbackInfo callback) {
        if (StreamDraw.submit(buffer)) callback.cancel();
    }
}
