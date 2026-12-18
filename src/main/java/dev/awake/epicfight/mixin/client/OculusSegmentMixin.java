// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.client.OculusSegmentSort;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.irisshaders.batchedentityrendering.impl.SegmentedBufferBuilder", remap = false)
abstract class OculusSegmentMixin {
    @Redirect(method = {"m_6299_", "getSegments", "getSegmentsForType"}, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;m_277127_(Lcom/mojang/blaze3d/vertex/VertexSorting;)V"), require = 0)
    private void awake$sortSegment(BufferBuilder buffer, VertexSorting sorting) {
        OculusSegmentSort.sort(getClass(), buffer, sorting);
    }

    @Redirect(method = {"getBuffer", "getSegments", "getSegmentsForType"}, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;setQuadSorting(Lcom/mojang/blaze3d/vertex/VertexSorting;)V"), require = 0)
    private void awake$sortNamedSegment(BufferBuilder buffer, VertexSorting sorting) {
        OculusSegmentSort.sort(getClass(), buffer, sorting);
    }
}
