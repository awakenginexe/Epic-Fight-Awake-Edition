// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Deque;

@Mixin(value = PoseStack.class, remap = true)
abstract class PoseStackDepthAccessor implements SyncedModelLayerFastPath.PoseStackDepth {
    @Override
    @Accessor("poseStack")
    public abstract Deque<PoseStack.Pose> awake$poseStack();
}
