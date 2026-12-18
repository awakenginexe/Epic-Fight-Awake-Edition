// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderType.class, remap = false)
abstract class SortedDrawMixin {
    @Inject(method = {"end", "m_276775_"}, at = @At("HEAD"))
    private void awake$countTriangles(BufferBuilder buffer, VertexSorting sorting, CallbackInfo callback) {
        RenderType type = (RenderType) (Object) this;
        if (type.mode() == VertexFormat.Mode.TRIANGLES && RenderSystem.isOnRenderThread()
                && buffer.building() && !buffer.isCurrentBatchEmpty() && StockRenderTypes.sorted(type)) {
            RenderStats.sortedTriangles(StockRenderTypes.name(type), StockRenderTypes.triangles(buffer));
        }
    }
}
