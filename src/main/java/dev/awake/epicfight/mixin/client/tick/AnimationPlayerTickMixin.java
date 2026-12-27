// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.EpicFightClientTick;
import dev.awake.epicfight.client.tick.TickGuards;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.animation.AnimationPlayer;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = AnimationPlayer.class, remap = false)
abstract class AnimationPlayerTickMixin implements EpicFightClientTick.PlayerState {
    @Shadow protected float elapsedTime;
    @Shadow protected float prevElapsedTime;
    @Shadow protected boolean isEnd;

    @Shadow public abstract AssetAccessor<? extends DynamicAnimation> getAnimation();
    @Shadow public abstract boolean isReversed();

    @Override public float awake$elapsedTime() { return this.elapsedTime; }
    @Override public void awake$setElapsedTime(float value) { this.elapsedTime = value; }
    @Override public float awake$prevElapsedTime() { return this.prevElapsedTime; }
    @Override public void awake$setPrevElapsedTime(float value) { this.prevElapsedTime = value; }
    @Override public boolean awake$isReversed() { return this.isReversed(); }
    @Override public void awake$markEnded() { this.isEnd = true; }

    @Inject(method = "tick(Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;)V",
            at = @At("HEAD"), cancellable = true)
    private void awake$tickWithoutOptional(LivingEntityPatch<?> entityPatch, CallbackInfo ci) {
        if (entityPatch == null || !entityPatch.isLogicalClient() || !TickGuards.isOnRenderThread()) return;
        if (!EpicFightClientTick.animationPlayerStockHooks()) return;

        AssetAccessor<? extends DynamicAnimation> playAccessor = this.getAnimation();
        if (playAccessor == null) return;
        DynamicAnimation playAnim = playAccessor.get();
        if (playAnim == null) return;
        AssetAccessor<? extends DynamicAnimation> realAccessor = playAnim.getRealAnimation();
        if (realAccessor == null) return;
        DynamicAnimation realAnim = realAccessor.get();
        if (realAnim == null) return;

        EpicFightClientTick.tickPlayer(this, playAnim, realAnim, entityPatch);
        ci.cancel();
    }
}
