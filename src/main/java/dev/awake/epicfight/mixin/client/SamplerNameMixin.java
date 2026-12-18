// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.ShaderSamplers;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

// Run before Embeddium's priority-500 VertexBufferMixin so inactive sampler elision applies under Embeddium.
@Mixin(value = VertexBuffer.class, remap = false, priority = 400)
abstract class SamplerNameMixin {
    @ModifyConstant(method = {"_drawWithShader", "m_166876_"}, constant = @Constant(intValue = 12), require = 0)
    private int awake$bindSamplers(int count, Matrix4f view, Matrix4f projection, ShaderInstance shader) {
        if (!ComputePolicy.inWorldPass() || shader.getClass() != ShaderInstance.class) return count;
        int inactive = shader instanceof ShaderSamplers units ? units.awake$inactiveSamplers() : 0;
        for (int i = 0; i < count; i++) {
            if ((inactive & (1 << i)) == 0) shader.setSampler(ShaderSamplers.NAMES.get(i), RenderSystem.getShaderTexture(i));
        }
        return 0;
    }
}
