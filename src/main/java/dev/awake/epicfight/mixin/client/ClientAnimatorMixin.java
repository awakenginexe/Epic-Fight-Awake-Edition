// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.datafixers.util.Pair;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.ClientAnimatorAccess;
import dev.awake.epicfight.client.tick.EpicFightClientTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.animation.types.EntityState;
import yesman.epicfight.api.animation.types.MovementAnimation;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.animation.ClientAnimator;
import yesman.epicfight.api.client.animation.HandSwitchMotion;
import yesman.epicfight.api.client.animation.Layer;

import java.util.Map;

@Mixin(value = ClientAnimator.class, remap = false)
abstract class ClientAnimatorMixin implements ClientAnimatorAccess {
    @Unique private static final Layer.Priority[] awake$priorities = Layer.Priority.values();
    @Shadow private HandSwitchMotion handSwitchMotion;
    @Unique private EntityState awake$defaultState;

    @Override
    public boolean awake$isSwitchingHands() {
        return this.handSwitchMotion != null;
    }

    @Inject(method = "getPose(FZ)Lyesman/epicfight/api/animation/Pose;", at = @At("HEAD"), cancellable = true)
    private void awake$sampleBaseWithoutCopy(float partialTicks, boolean currentMotion, CallbackInfoReturnable<Pose> output) {
        if (!AwakeConfig.INSTANCE.clientComposition) return;
        ClientAnimator animator = (ClientAnimator) (Object) this;
        if (animator.getClass() != ClientAnimator.class || animator.baseLayer == null
                || animator.baseLayer.getClass() != Layer.BaseLayer.class
                || animator.baseLayer.animationPlayer == null) return;
        AssetAccessor<? extends DynamicAnimation> accessor = animator.baseLayer.animationPlayer.getAnimation();
        if (accessor == null) return;
        DynamicAnimation baseAnimation = accessor.get();
        if (baseAnimation == null) return;
        Class<?> animation = baseAnimation.getClass();
        if (animation != StaticAnimation.class && animation != MovementAnimation.class) return;
        Layer.Priority cutoff = animator.baseLayer.getBaseLayerPriority();
        if (cutoff == null) return;
        for (int i = cutoff.ordinal(); i < awake$priorities.length; i++) {
            Layer composite = animator.getCompositeLayer(awake$priorities[i]);
            if (composite == null || !composite.isOff()) return;
        }
        output.setReturnValue(animator.baseLayer.getEnabledPose(animator.getEntityPatch(), currentMotion, partialTicks));
    }

    @Redirect(method = "getPose(FZ)Lyesman/epicfight/api/animation/Pose;", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/api/client/animation/ClientAnimator;applyBindModifier(Lyesman/epicfight/api/animation/Pose;Lyesman/epicfight/api/animation/Pose;Lyesman/epicfight/api/animation/Joint;Ljava/util/Map;Z)V"))
    private void awake$skipEmptyLayerWalk(ClientAnimator animator, Pose base, Pose result, Joint root,
                                        Map<Layer.Priority, Pair<AssetAccessor<? extends DynamicAnimation>, Pose>> layers,
                                        boolean currentMotion) {
        if (!AwakeConfig.INSTANCE.clientComposition || !layers.isEmpty() || animator.getClass() != ClientAnimator.class) {
            animator.applyBindModifier(base, result, root, layers, currentMotion);
        }
    }

    @Inject(method = "getEntityState()Lyesman/epicfight/api/animation/types/EntityState;", at = @At("HEAD"), cancellable = true)
    private void awake$reuseDefaultEntityState(CallbackInfoReturnable<EntityState> output) {
        if (!AwakeConfig.INSTANCE.epicFightClientTick) return;
        ClientAnimator animator = (ClientAnimator) (Object) this;
        if (animator.getClass() != ClientAnimator.class || animator.baseLayer == null
                || animator.baseLayer.getClass() != Layer.BaseLayer.class
                || animator.baseLayer.animationPlayer == null) return;
        Layer.Priority cutoff = animator.baseLayer.getBaseLayerPriority();
        if (cutoff == null) return;
        for (int i = cutoff.ordinal(); i < awake$priorities.length; i++) {
            Layer composite = animator.getCompositeLayer(awake$priorities[i]);
            if (composite == null || !composite.isOff()) return;
        }
        AssetAccessor<? extends DynamicAnimation> accessor = animator.baseLayer.animationPlayer.getAnimation();
        if (accessor == null) return;
        DynamicAnimation baseAnimation = accessor.get();
        if (!EpicFightClientTick.hasEmptyStates(baseAnimation)) return;
        EntityState reusable = this.awake$defaultState;
        if (reusable == null || !reusable.getStateMap().isEmpty()) {
            reusable = EpicFightClientTick.newEmptyEntityState();
            this.awake$defaultState = reusable;
        }
        output.setReturnValue(reusable);
    }
}
