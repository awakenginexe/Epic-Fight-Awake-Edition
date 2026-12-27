// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.awake.epicfight.client.ModelOverlaysFastPath;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.ModelOverlays;

import java.util.Deque;
import java.util.List;

/**
 * Discards and recycles single-entry {@code ModelOverlays$Recorder} buffers without allocating
 * {@code ArrayList}, {@code RenderedBuffer}, or sliced native views when no extra overlay exists.
 */
@Mixin(targets = "yesman.epicfight.client.renderer.ModelOverlays$Recorder", remap = false)
abstract class ModelOverlaysRecorderMixin extends MultiBufferSource.BufferSource {
    @Shadow private List<ModelOverlays.Overlay> overlays;

    protected ModelOverlaysRecorderMixin() {
        super(null, null);
    }

    @Inject(method = "finish(I)V", at = @At("HEAD"), cancellable = true)
    private void awake$fastFinishSingleBuffer(int packedLight, CallbackInfo ci) {
        if (!RenderSystem.isOnRenderThread() || this.fixedBuffers.size() > 1) {
            return;
        }
        if (this.fixedBuffers.size() == 1) {
            Deque<BufferBuilder> free = ModelOverlaysFastPath.poolFree(this.fixedBuffers);
            if (free == null || !ModelOverlaysFastPath.canFastDiscard()) {
                return;
            }
            BufferBuilder builder = this.fixedBuffers.values().iterator().next();
            if (!builder.building() || !ModelOverlaysFastPath.discardAndReset(builder)) {
                return;
            }
            free.add(builder);
            this.fixedBuffers.clear();
        }
        this.startedBuffers.clear();
        this.endLastBatch();
        this.overlays = List.of();
        ci.cancel();
    }
}
