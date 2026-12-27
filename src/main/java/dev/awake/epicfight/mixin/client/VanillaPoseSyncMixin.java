// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.VanillaPoseSyncFastPath;
import net.minecraft.client.model.HumanoidModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.rebake.VanillaPoseSync;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

@Mixin(value = VanillaPoseSync.class, remap = false)
abstract class VanillaPoseSyncMixin {
    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private static void awake$applyWithoutAllocations(HumanoidModel<?> model, Armature armature,
                                                      OpenMatrix4f[] poses, CallbackInfo ci) {
        if (RenderSystem.isOnRenderThread() && VanillaPoseSyncFastPath.supported()) {
            VanillaPoseSyncFastPath.apply(model, armature, poses);
            ci.cancel();
        }
    }
}
