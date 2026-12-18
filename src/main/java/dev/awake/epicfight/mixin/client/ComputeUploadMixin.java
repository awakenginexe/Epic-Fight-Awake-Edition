// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.PoseUpload;
import org.lwjgl.opengl.GL15C;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.DynamicSSBO;

import java.nio.FloatBuffer;

@Mixin(value = DynamicSSBO.class, remap = false)
abstract class ComputeUploadMixin {
    @Shadow @Final public short srcSize;

    @Redirect(method = "updateFromTo", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/opengl/GL15C;glBufferSubData(IJLjava/nio/FloatBuffer;)V"))
    private void awake$uploadWrittenFloats(int target, long offset, FloatBuffer data, int first, int end) {
        int previousLimit = data.limit();
        int floats = PoseUpload.floatCount(first, end, srcSize, previousLimit);
        if (floats == 0) return;
        try {
            data.limit(floats);
            GL15C.glBufferSubData(target, offset, data);
        } finally {
            data.limit(previousLimit);
        }
    }
}
