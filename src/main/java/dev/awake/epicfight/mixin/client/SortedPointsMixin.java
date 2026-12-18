// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.awake.epicfight.client.RenderStats;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BufferBuilder.class, remap = false, priority = 1100)
abstract class SortedPointsMixin {
    // Includes deferred builders that do not pass through RenderType.end.
    @Inject(method = "makeTrianglesSortingPoints()[Lorg/joml/Vector3f;", at = @At("RETURN"), require = 0)
    private void awake$countPoints(CallbackInfoReturnable<Vector3f[]> result) {
        Vector3f[] points = result.getReturnValue();
        if (points == null || points.length == 0) return;
        int count = points.length;
        RenderStats.sortedTriangles(count <= 512 ? "points:small" : count <= 1024 ? "points:medium" : "points:large", count);
    }
}
