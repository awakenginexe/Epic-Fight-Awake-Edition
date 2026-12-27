// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.benchmark.AwakeBenchmark;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer", remap = false)
abstract class BodySubmissionMixin {
    // After the non-cancelled body draw, before decoration overlays and armor layers.
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER, ordinal = 0,
                    target = "Lyesman/epicfight/api/client/model/SkinnedMesh;draw(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;IFFFFILyesman/epicfight/api/model/Armature;[Lyesman/epicfight/api/utils/math/OpenMatrix4f;)V"))
    private void awakebench$submitted(LivingEntity actor, @Coerce Object patch, LivingEntityRenderer<?, ?> renderer,
                                      MultiBufferSource buffers, PoseStack pose, int light, float partialTick, CallbackInfo ci) {
        AwakeBenchmark.bodySubmitted(actor, buffers);
    }
}
