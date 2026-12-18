// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.DynamicSSBO;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.OutputSSBO;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.StaticSSBO;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

/**
 * Epic Fight unbinds each storage buffer before every bind and again after every dispatch, 18 glBindBufferBase calls
 * for the six buffers of one draw. The next draw rebinds all six binding points, so the unbinds change nothing the
 * compute shader reads. They are kept when Iris is loaded, because a shader pack may use the same binding points.
 */
@Mixin(value = {StaticSSBO.class, DynamicSSBO.class, OutputSSBO.class}, remap = false)
abstract class ComputeBindMixin {
    @Inject(method = "unbind", at = @At("HEAD"), cancellable = true)
    private void awake$keepBound(CallbackInfo callback) {
        if (!ComputeShaderProvider.irisLoaded()) callback.cancel();
    }
}
