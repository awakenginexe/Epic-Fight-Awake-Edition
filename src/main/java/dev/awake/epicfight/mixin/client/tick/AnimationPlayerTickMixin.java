// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import com.mojang.datafixers.util.Pair;
import dev.awake.epicfight.client.tick.EpicFightClientTick;
import dev.awake.epicfight.client.tick.TickGuards;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.animation.AnimationPlayer;
import yesman.epicfight.api.animation.property.AnimationProperty.PlaybackSpeedModifier;
import yesman.epicfight.api.animation.property.AnimationProperty.PlaybackTimeModifier;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = AnimationPlayer.class, remap = false)
abstract class AnimationPlayerTickMixin {
    @Shadow protected float elapsedTime;
    @Shadow protected float prevElapsedTime;
    @Shadow protected boolean isEnd;

    @Shadow public abstract AssetAccessor<? extends DynamicAnimation> getAnimation();
    @Shadow public abstract boolean isReversed();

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

        this.prevElapsedTime = this.elapsedTime;
        float playSpeed = playAnim.getPlaySpeed(entityPatch, playAnim);
        PlaybackSpeedModifier speedModifier = EpicFightClientTick.getPropertyDirect(realAnim, StaticAnimationProperty.PLAY_SPEED_MODIFIER);
        if (speedModifier != null) {
            playSpeed = speedModifier.modify(playAnim, entityPatch, playSpeed, this.prevElapsedTime, this.elapsedTime);
        }

        this.elapsedTime += 0.05F * playSpeed * (this.isReversed() && playAnim.canBePlayedReverse() ? -1.0F : 1.0F);
        PlaybackTimeModifier timeModifier = EpicFightClientTick.getPropertyDirect(realAnim, StaticAnimationProperty.ELAPSED_TIME_MODIFIER);
        if (timeModifier != null) {
            Pair<Float, Float> modified = timeModifier.modify(playAnim, entityPatch, playSpeed, this.prevElapsedTime, this.elapsedTime);
            this.prevElapsedTime = modified.getFirst();
            this.elapsedTime = modified.getSecond();
        }

        float totalTime = playAnim.getTotalTime();
        if (playAnim.isRepeat() && totalTime <= 0.0F) {
            this.prevElapsedTime = 0.0F;
            this.elapsedTime = 0.0F;
        } else if (this.elapsedTime > totalTime) {
            if (playAnim.isRepeat()) {
                this.prevElapsedTime = this.prevElapsedTime - totalTime;
                this.elapsedTime %= totalTime;
            } else {
                this.elapsedTime = totalTime;
                playAnim.end(entityPatch, null, true);
                this.isEnd = true;
            }
        } else if (this.elapsedTime < 0.0F) {
            if (playAnim.isRepeat()) {
                this.prevElapsedTime = totalTime - this.elapsedTime;
                this.elapsedTime = totalTime + this.elapsedTime;
            } else {
                this.elapsedTime = 0.0F;
                playAnim.end(entityPatch, null, true);
                this.isEnd = true;
            }
        }
        ci.cancel();
    }
}
