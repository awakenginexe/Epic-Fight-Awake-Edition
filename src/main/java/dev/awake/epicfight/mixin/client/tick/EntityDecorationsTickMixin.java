// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.EpicFightClientTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

@Mixin(value = EntityDecorations.class, remap = false)
abstract class EntityDecorationsTickMixin {
    @Shadow private Map<?, ?> overlay;
    @Shadow private Map<?, ?> colors;
    @Shadow private Map<?, ?> lights;
    @Shadow private Map<?, ?> swingSound;
    @Shadow private Map<?, ?> hurtSound;
    @Shadow private Map<?, ?> trail;
    @Shadow private Map<?, ?> particleGenerator;
    @Shadow private Map<?, ?> decorationOverlays;

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void awake$skipAllEmptyMaps(CallbackInfo ci) {
        if (!EpicFightClientTick.decorationsStockHooks()) return;
        if (colors.isEmpty() && overlay.isEmpty() && lights.isEmpty() && swingSound.isEmpty()
                && hurtSound.isEmpty() && trail.isEmpty() && particleGenerator.isEmpty()
                && decorationOverlays.isEmpty()) {
            ci.cancel();
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "tick()V", at = @At(value = "INVOKE",
            target = "Ljava/util/Set;removeIf(Ljava/util/function/Predicate;)Z"))
    private boolean awake$skipEmptyMapRemoveIf(Set entrySet, Predicate filter) {
        return !entrySet.isEmpty() && entrySet.removeIf(filter);
    }
}
