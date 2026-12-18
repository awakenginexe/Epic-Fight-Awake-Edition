// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.shader.compute.VanillaComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

/**
 * Epic Fight rebinds the output buffer and rewrites six attribute pointers into the mesh's own vertex array object
 * on every draw, although the pointers stay in that object. After the first draw with a given format only the
 * attribute enables, which it clears after each draw, are repeated.
 */
@Mixin(value = VanillaComputeShaderSetup.class, remap = false)
abstract class ComputeFormatMixin {
    @Unique private VertexFormat awake$format;

    @Inject(method = "bindBufferFormat", at = @At("HEAD"), cancellable = true)
    private void awake$keepPointers(VertexFormat format, CallbackInfo callback) {
        if (ComputeShaderProvider.irisLoaded()) return;
        if (format != awake$format) {
            awake$format = format;
            return;
        }
        var elements = format.getElements();
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement element = elements.get(i);
            if (element == DefaultVertexFormat.ELEMENT_POSITION || element == DefaultVertexFormat.ELEMENT_UV0
                    || element == DefaultVertexFormat.ELEMENT_COLOR || element == DefaultVertexFormat.ELEMENT_NORMAL
                    || element == DefaultVertexFormat.ELEMENT_UV1 || element == DefaultVertexFormat.ELEMENT_UV2) {
                GL20C.glEnableVertexAttribArray(i);
            }
        }
        callback.cancel();
    }
}
