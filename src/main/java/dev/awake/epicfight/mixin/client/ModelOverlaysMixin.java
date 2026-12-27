// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.ModelOverlaysFastPath;
import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.client.renderer.ModelOverlays;

import java.util.List;

@Mixin(value = ModelOverlays.class, remap = false)
abstract class ModelOverlaysMixin {
    @Unique private static final PoseStack AWAKE_PROBE_STACK = new PoseStack();

    @Inject(method = "of", at = @At("HEAD"), cancellable = true)
    private static void awake$skipEmptyOverlayProbe(RenderType renderType, int packedLight,
                                                    CallbackInfoReturnable<List<ModelOverlays.Overlay>> cir) {
        if (RenderSystem.isOnRenderThread() && ModelOverlaysFastPath.canSkipProbe()) {
            cir.setReturnValue(List.of());
        }
    }

    @Redirect(method = "of", at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/PoseStack"))
    private static PoseStack awake$reuseProbeStack() {
        if (!RenderSystem.isOnRenderThread()) {
            return new PoseStack();
        }
        awake$resetProbeStack();
        return AWAKE_PROBE_STACK;
    }

    @Inject(method = "of", at = @At("RETURN"))
    private static void awake$unwindProbeStack(RenderType renderType, int packedLight,
                                               CallbackInfoReturnable<List<ModelOverlays.Overlay>> cir) {
        if (RenderSystem.isOnRenderThread()) {
            awake$resetProbeStack();
        }
    }

    @Unique
    private static void awake$resetProbeStack() {
        if ((Object) AWAKE_PROBE_STACK instanceof SyncedModelLayerFastPath.PoseStackDepth depth) {
            while (depth.awake$poseStack().size() > 1) {
                AWAKE_PROBE_STACK.popPose();
            }
        }
        PoseStack.Pose last = AWAKE_PROBE_STACK.last();
        last.pose().identity();
        last.normal().identity();
    }
}
