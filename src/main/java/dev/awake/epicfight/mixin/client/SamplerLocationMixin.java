// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.shaders.Uniform;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.ShaderSamplers;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// Let required renderer redirects (including Embeddium's uniform cache) take precedence.
@Mixin(value = ShaderInstance.class, remap = false, priority = 900)
abstract class SamplerLocationMixin implements ShaderSamplers {
    @Accessor(value = "samplerNames", remap = true) abstract List<String> awake$slSamplerNames();
    @Accessor(value = "samplerLocations", remap = true) abstract List<Integer> awake$slSamplerLocations();
    @Unique private int awake$inactive;

    @Override public int awake$inactiveSamplers() {
        return awake$inactive != 0 && ShaderSamplers.shadersOffOrNoOculus() ? awake$inactive : 0;
    }

    @Inject(method = {"updateLocations", "m_173366_"}, at = @At("RETURN"), require = 0)
    private void awake$activeUnits(CallbackInfo callback) {
        List<String> samplerNames = awake$slSamplerNames();
        awake$inactive = samplerNames.size() == awake$slSamplerLocations().size() && ShaderSamplers.supportedShaderHooks()
                ? ShaderSamplers.inactive(samplerNames) : 0;
    }

    @Redirect(method = "apply", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/shaders/Uniform;glGetUniformLocation(ILjava/lang/CharSequence;)I"), require = 0)
    private int awake$namedLocation(int program, CharSequence name) {
        return awake$location(program, name);
    }

    @Redirect(method = "m_173363_", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/shaders/Uniform;m_85624_(ILjava/lang/CharSequence;)I"), require = 0)
    private int awake$runtimeLocation(int program, CharSequence name) {
        return awake$location(program, name);
    }

    @Unique private int awake$location(int program, CharSequence name) {
        // ShaderInstance.updateLocations already pairs the active names with this program's locations.
        ShaderInstance shader = (ShaderInstance) (Object) this;
        List<String> samplerNames = awake$slSamplerNames();
        List<Integer> samplerLocations = awake$slSamplerLocations();
        if (ComputePolicy.inWorldPass() && shader.getClass() == ShaderInstance.class && program == shader.getId()
                && samplerNames.size() == samplerLocations.size()) {
            int index = samplerNames.indexOf(name);
            if (index >= 0) return samplerLocations.get(index);
        }
        return Uniform.glGetUniformLocation(program, name);
    }
}
