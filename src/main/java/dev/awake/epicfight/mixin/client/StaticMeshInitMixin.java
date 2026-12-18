// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.MeshPart;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.StaticMesh;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

@Mixin(value = StaticMesh.class, remap = false)
abstract class StaticMeshInitMixin {
    @Shadow @Final protected Map<String, MeshPart> parts;

    @Unique private MeshPart[] awake$parts;
    @Unique private boolean awake$dynamicParts;

    @Inject(method = "getPartEntry", at = @At("HEAD"), require = 0)
    private void awake$invalidateCachedParts(CallbackInfoReturnable<Set<Map.Entry<String, MeshPart>>> callback) {
        awake$dynamicParts = true;
        awake$parts = null;
    }

    @Inject(method = "initialize", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$initializePartsArray(CallbackInfo callback) {
        if (awake$dynamicParts || parts == null || parts.getClass() != HashMap.class) return;
        Class<?> type = getClass();
        if (type != SkinnedMesh.class && !type.getPackageName().equals("yesman.epicfight.client.mesh")) return;
        MeshPart[] cached = awake$parts;
        if (cached == null) {
            cached = parts.values().toArray(MeshPart[]::new);
            awake$parts = cached;
        } else if (cached.length != parts.size()) {
            awake$dynamicParts = true;
            awake$parts = null;
            return;
        }
        for (MeshPart part : cached) part.setHidden(false);
        callback.cancel();
    }
}
