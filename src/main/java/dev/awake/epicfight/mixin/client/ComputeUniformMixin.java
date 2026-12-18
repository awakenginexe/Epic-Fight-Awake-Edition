// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.RenderStats;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.client.renderer.shader.compute.backend.program.ComputeProgram;
import yesman.epicfight.client.renderer.shader.compute.backend.program.Uniform;

import java.util.HashMap;
import java.util.Map;

@Mixin(value = ComputeProgram.class, remap = false)
abstract class ComputeUniformMixin {
    @Unique private final Map<String, Uniform> awake$linkUniforms = new HashMap<>();

    @Inject(method = "getUniform", at = @At("HEAD"), cancellable = true)
    private void awake$reuseUniform(String name, CallbackInfoReturnable<Uniform> output) {
        if (!ComputeProgram.class.equals(getClass()) || !RenderSystem.isOnRenderThread()) return;
        Uniform cached = awake$linkUniforms.get(name);
        if (cached != null) {
            if (RenderStats.ENABLED) RenderStats.uniformReused();
            output.setReturnValue(cached);
        }
    }

    @Inject(method = "getUniform", at = @At("RETURN"))
    private void awake$rememberUniform(String name, CallbackInfoReturnable<Uniform> output) {
        if (ComputeProgram.class.equals(getClass()) && RenderSystem.isOnRenderThread() && awake$linkUniforms.size() < 32) {
            awake$linkUniforms.put(name, output.getReturnValue());
        }
    }

    @Inject(method = {"linkProgram", "delete"}, at = @At("HEAD"))
    private void awake$invalidateLocations(CallbackInfo callback) {
        awake$linkUniforms.clear();
    }
}
