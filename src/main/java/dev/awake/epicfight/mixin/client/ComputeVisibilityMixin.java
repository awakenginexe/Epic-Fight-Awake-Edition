// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.VisibilityUpload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.shader.compute.ComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

import java.nio.FloatBuffer;
import java.util.function.BiConsumer;

@Mixin(value = ComputeShaderSetup.class, remap = false)
abstract class ComputeVisibilityMixin {
    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/shader/compute/loader/ComputeShaderProvider;createDynamicBuffer([Ljava/lang/Object;ILjava/util/function/BiConsumer;)Lyesman/epicfight/client/renderer/shader/compute/backend/buffers/IArrayBufferProxy;"))
    private <T> IArrayBufferProxy awake$reuseVisibilityBuffer(T[] values, int components, BiConsumer<T, FloatBuffer> writer) {
        IArrayBufferProxy buffer = ComputeShaderProvider.createDynamicBuffer(values, components, writer);
        return values instanceof Integer[] flags && components == 1 ? new VisibilityUpload(buffer, flags) : buffer;
    }
}
