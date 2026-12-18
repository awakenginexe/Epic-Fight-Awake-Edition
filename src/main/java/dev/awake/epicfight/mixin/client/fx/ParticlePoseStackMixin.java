// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.fx;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.effects.ParticlePoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.particle.CustomModelParticle;

@Mixin(value = CustomModelParticle.class, remap = false)
abstract class ParticlePoseStackMixin {
    @Redirect(method = "m_5744_(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V",
            at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/PoseStack"), require = 0)
    private PoseStack awake$pooledPoseSrg() {
        return awake$stockParticlePose();
    }

    @Redirect(method = "render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V",
            at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/PoseStack"), require = 0)
    private PoseStack awake$pooledPoseNamed() {
        return awake$stockParticlePose();
    }

    @org.spongepowered.asm.mixin.Unique
    private PoseStack awake$stockParticlePose() {
        return getClass().getPackageName().equals("yesman.epicfight.client.particle")
                ? ParticlePoseStack.acquire() : new PoseStack();
    }
}
