// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.awake.epicfight.client.ComputePolicy;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.TriangleOrder;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import dev.awake.epicfight.client.TriangleCenter;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = RenderType.class, remap = false)
abstract class SortCenterScopeMixin {
    @Redirect(method = "end", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;setQuadSorting(Lcom/mojang/blaze3d/vertex/VertexSorting;)V"), require = 0)
    private void awake$sortNamed(BufferBuilder buffer, VertexSorting sorting) {
        awake$sortWithScratch(buffer, sorting);
    }

    @Redirect(method = "m_276775_", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;m_277127_(Lcom/mojang/blaze3d/vertex/VertexSorting;)V"), require = 0)
    private void awake$sortRuntime(BufferBuilder buffer, VertexSorting sorting) {
        awake$sortWithScratch(buffer, sorting);
    }

    @Unique private void awake$sortWithScratch(BufferBuilder buffer, VertexSorting sorting) {
        RenderType type = (RenderType) (Object) this;
        boolean world = type.mode() == VertexFormat.Mode.TRIANGLES && RenderSystem.isOnRenderThread()
                && sorting == VertexSorting.DISTANCE_TO_ORIGIN;
        boolean temporal = world && ComputePolicy.inWorldPass() && type.format() == DefaultVertexFormat.NEW_ENTITY
                && AwakeConfig.INSTANCE.reuseTriangleOrder
                && StockRenderTypes.sortedEntityTranslucent(type);
        if (world && (temporal || AwakeConfig.INSTANCE.triangleCenterReuse) && TriangleCenter.supportsReuse(buffer)
                && buffer instanceof TriangleCenter.SortScope scope) {
            scope.awake$beginSortCenters();
            try {
                buffer.setQuadSorting(temporal ? TriangleOrder.nextDraw() : sorting);
                if (temporal && RenderStats.ENABLED) RenderStats.sortedTriangles("entity_translucent:temporal", StockRenderTypes.triangles(buffer));
            } finally {
                scope.awake$endSortCenters();
            }
        } else {
            buffer.setQuadSorting(sorting);
        }
    }
}
