// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ChangedPoseBuffer;
import dev.awake.epicfight.client.LazyComputeBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.shader.compute.ComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.IArrayBufferProxy;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.nio.FloatBuffer;
import java.util.function.BiConsumer;

@Mixin(value = ComputeShaderSetup.class, remap = false)
abstract class ComputePoseBufferMixin {
    @Redirect(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/shader/compute/loader/ComputeShaderProvider;createDynamicBuffer([Ljava/lang/Object;ILjava/util/function/BiConsumer;)Lyesman/epicfight/client/renderer/shader/compute/backend/buffers/IArrayBufferProxy;"))
    private static <T> IArrayBufferProxy awake$deferPoseBuffer(T[] source, int components, BiConsumer<T, FloatBuffer> writer) {
        // The CPU renderer also initializes ComputeShaderSetup to access its matrix arrays.
        return new LazyComputeBuffer(() -> {
            IArrayBufferProxy buffer = ComputeShaderProvider.createDynamicBuffer(source, components, writer);
            return AwakeConfig.INSTANCE.computePoseReuse && source instanceof OpenMatrix4f[] poses && components == 16
                    ? new ChangedPoseBuffer(buffer, poses) : buffer;
        });
    }
}
