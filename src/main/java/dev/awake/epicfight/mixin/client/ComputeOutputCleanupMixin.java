// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.RenderStats;
import org.lwjgl.opengl.GL15C;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.shader.compute.ComputeShaderSetup;
import yesman.epicfight.client.renderer.shader.compute.backend.buffers.OutputSSBO;

@Mixin(value = ComputeShaderSetup.class, remap = false)
abstract class ComputeOutputCleanupMixin {
    @Shadow @Final protected OutputSSBO outVertexAttrBO;
    @Unique private boolean awake$outputClosed;

    @Inject(method = "destroyBuffers", at = @At("TAIL"))
    private void awake$releaseOutput(CallbackInfo callback) {
        if (awake$outputClosed) return;
        boolean liveBefore = RenderStats.ENABLED && GL15C.glIsBuffer(outVertexAttrBO.glSSBO);
        outVertexAttrBO.close();
        awake$outputClosed = true;
        if (RenderStats.ENABLED) {
            RenderStats.computeOutputReleased(liveBefore, GL15C.glIsBuffer(outVertexAttrBO.glSSBO));
        }
    }
}
