// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.fx;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.particle.AbstractTrailParticle;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = AbstractTrailParticle.class, remap = false)
abstract class TrailStorageMixin {
    @Shadow @Final @Mutable protected List<AbstractTrailParticle.TrailEdge> trailEdges;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void awake$useIndexedTrailStorage(CallbackInfo ci) {
        this.trailEdges = new ArrayList<>(this.trailEdges);
    }
}
