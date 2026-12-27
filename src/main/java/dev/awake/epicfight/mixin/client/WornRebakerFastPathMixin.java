// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.rebake.WornRebaker;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Mixin(value = WornRebaker.class, remap = false)
abstract class WornRebakerFastPathMixin {
    @Shadow @Final private static Map<String, List<WornRebaker.Baked>> CACHE;
    @Shadow @Final private static Set<String> UNSUITABLE;
    @Shadow @Final private static Map<String, Long> QUIET;
    @Shadow @Final private static Set<String> DRAWS_ITSELF;
    @Shadow @Final private static Map<String, Long> LOOK_AGAIN_AT;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void awake$registerFastLookup(CallbackInfo ci) {
        SyncedModelLayerFastPath.registerLookup((key, nowMs) -> {
            if (DRAWS_ITSELF.contains(key) || UNSUITABLE.contains(key)) {
                return SyncedModelLayerFastPath.Status.SKIP;
            }
            List<WornRebaker.Baked> cached = CACHE.get(key);
            if (cached != null) {
                Long lookAgainAt = LOOK_AGAIN_AT.get(key);
                return lookAgainAt == null || nowMs < lookAgainAt
                        ? SyncedModelLayerFastPath.Status.CACHED
                        : SyncedModelLayerFastPath.Status.NEED_BAKE;
            }
            Long retryAt = QUIET.get(key);
            if (retryAt != null && nowMs < retryAt) {
                return SyncedModelLayerFastPath.Status.SKIP;
            }
            return SyncedModelLayerFastPath.Status.NEED_BAKE;
        });
    }
}
