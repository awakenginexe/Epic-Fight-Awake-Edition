// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.AwakeConfig;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

@Mixin(value = ComputeShaderProvider.class, remap = false)
abstract class ComputeCapabilitiesMixin {
    @Shadow private static boolean supportComputeShader;

    @Inject(method = "checkIfSupports", at = @At("HEAD"), cancellable = true)
    private static void awake$detectCompute(CallbackInfo callback) {
        supportComputeShader = false;
        if (!AwakeConfig.INSTANCE.forceCpu) {
            try {
                supportComputeShader = GL.getCapabilities().OpenGL43
                        && GL30C.glGetIntegeri(GL43C.GL_MAX_COMPUTE_WORK_GROUP_SIZE, 0) >= 128
                        && GL11C.glGetInteger(GL43C.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS) >= 128
                        && GL11C.glGetInteger(GL43C.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS) >= 6
                        && GL11C.glGetInteger(GL43C.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) >= 6;
            } catch (IllegalStateException error) {
                AwakeConfig.LOGGER.info("Compute skinning unavailable without an active OpenGL context");
            }
        }
        AwakeConfig.LOGGER.info("Epic Fight compute skinning capability={}, forceCpu={}",
                supportComputeShader, AwakeConfig.INSTANCE.forceCpu);
        callback.cancel();
    }
}
