// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import com.mojang.datafixers.util.Pair;
import dev.awake.epicfight.client.StockRenderTypes;
import yesman.epicfight.api.animation.AnimationPlayer;
import yesman.epicfight.api.animation.property.AnimationProperty;
import yesman.epicfight.api.animation.property.AnimationProperty.PlaybackSpeedModifier;
import yesman.epicfight.api.animation.property.AnimationProperty.PlaybackTimeModifier;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.animation.types.EntityState;
import yesman.epicfight.api.animation.types.LinkAnimation;
import yesman.epicfight.api.animation.types.MovementAnimation;
import yesman.epicfight.api.animation.types.StateSpectrum;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.utils.datastruct.TypeFlexibleHashMap;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

/** Helpers for Epic Fight client-tick fast paths (ClientAnimator, EntityDecorations, AnimationPlayer). */
public final class EpicFightClientTick {
    private static final Field STATIC_STATE_SPECTRUM = TickGuards.findField(StaticAnimation.class, "stateSpectrum");
    private static final Field STATIC_PROPERTIES = TickGuards.findField(StaticAnimation.class, "properties");
    private static final Field STATE_SPECTRUM_TIME_PAIRS = TickGuards.findField(StateSpectrum.class, "timePairs");
    private static final Field LINK_TO_ANIMATION = TickGuards.findField(LinkAnimation.class, "toAnimation");

    private static final ClassValue<Boolean> STOCK_STATIC_GET_PROPERTY = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (!StaticAnimation.class.isAssignableFrom(type) || STATIC_PROPERTIES == null) return Boolean.FALSE;
            try {
                Method method = type.getMethod("getProperty", AnimationProperty.class);
                return method.getDeclaringClass() == StaticAnimation.class;
            } catch (NoSuchMethodException | RuntimeException error) {
                return Boolean.FALSE;
            }
        }
    };

    private static volatile int decorationsStockState;
    private static volatile int animationPlayerStockState;

    private EpicFightClientTick() {}

    public static EntityState newEmptyEntityState() {
        return new EntityState(new TypeFlexibleHashMap<>(false));
    }

    /**
     * Returns true only when {@code animation} is guaranteed to produce an empty state map for any time/entity.
     */
    public static boolean hasEmptyStates(DynamicAnimation animation) {
        if (animation == null || STATIC_STATE_SPECTRUM == null || STATE_SPECTRUM_TIME_PAIRS == null) return false;
        Class<?> type = animation.getClass();
        if (type == StaticAnimation.class || type == MovementAnimation.class) {
            return isStaticSpectrumEmpty((StaticAnimation) animation);
        }
        if (type == LinkAnimation.class && LINK_TO_ANIMATION != null) {
            try {
                Object rawAccessor = LINK_TO_ANIMATION.get(animation);
                if (!(rawAccessor instanceof AssetAccessor<?> accessor)) return false;
                Object target = accessor.get();
                if (target == null) return false;
                Class<?> targetType = target.getClass();
                if (targetType == StaticAnimation.class || targetType == MovementAnimation.class) {
                    return isStaticSpectrumEmpty((StaticAnimation) target);
                }
            } catch (IllegalAccessException | RuntimeException error) {
                return false;
            }
        }
        return false;
    }

    private static boolean isStaticSpectrumEmpty(StaticAnimation animation) {
        try {
            Object spectrum = STATIC_STATE_SPECTRUM.get(animation);
            if (spectrum == null) return false;
            Object pairs = STATE_SPECTRUM_TIME_PAIRS.get(spectrum);
            return pairs instanceof Set<?> set && set.isEmpty();
        } catch (IllegalAccessException | RuntimeException error) {
            return false;
        }
    }

    /**
     * Reads an animation property directly from {@link StaticAnimation#properties} when the class does not override
     * {@link DynamicAnimation#getProperty(AnimationProperty)}, avoiding {@link java.util.Optional} wrapper allocation.
     */
    @SuppressWarnings("unchecked")
    public static <V> V getPropertyDirect(DynamicAnimation animation, AnimationProperty<V> property) {
        if (animation == null || property == null) return null;
        if (STOCK_STATIC_GET_PROPERTY.get(animation.getClass())) {
            try {
                Object rawMap = STATIC_PROPERTIES.get(animation);
                if (rawMap instanceof Map<?, ?> map) {
                    return (V) map.get(property);
                }
            } catch (IllegalAccessException | RuntimeException ignored) {
            }
        }
        return animation.getProperty(property).orElse(null);
    }

    public interface PlayerState {
        float awake$elapsedTime();
        void awake$setElapsedTime(float value);
        float awake$prevElapsedTime();
        void awake$setPrevElapsedTime(float value);
        boolean awake$isReversed();
        void awake$markEnded();
    }

    public static void tickPlayer(PlayerState player, DynamicAnimation playAnim,
                                  DynamicAnimation realAnim, LivingEntityPatch<?> entityPatch) {
        float prevElapsed = player.awake$elapsedTime();
        float elapsed = prevElapsed;
        player.awake$setPrevElapsedTime(prevElapsed);
        float playSpeed = playAnim.getPlaySpeed(entityPatch, playAnim);
        PlaybackSpeedModifier speedModifier = getPropertyDirect(realAnim, StaticAnimationProperty.PLAY_SPEED_MODIFIER);
        if (speedModifier != null) {
            playSpeed = speedModifier.modify(playAnim, entityPatch, playSpeed, prevElapsed, elapsed);
        }

        elapsed += 0.05F * playSpeed * (player.awake$isReversed() && playAnim.canBePlayedReverse() ? -1.0F : 1.0F);
        PlaybackTimeModifier timeModifier = getPropertyDirect(realAnim, StaticAnimationProperty.ELAPSED_TIME_MODIFIER);
        if (timeModifier != null) {
            Pair<Float, Float> modified = timeModifier.modify(playAnim, entityPatch, playSpeed, prevElapsed, elapsed);
            prevElapsed = modified.getFirst();
            elapsed = modified.getSecond();
            player.awake$setPrevElapsedTime(prevElapsed);
        }

        float totalTime = playAnim.getTotalTime();
        if (playAnim.isRepeat() && totalTime <= 0.0F) {
            player.awake$setPrevElapsedTime(0.0F);
            player.awake$setElapsedTime(0.0F);
        } else if (elapsed > totalTime) {
            if (playAnim.isRepeat()) {
                player.awake$setPrevElapsedTime(prevElapsed - totalTime);
                player.awake$setElapsedTime(elapsed % totalTime);
            } else {
                player.awake$setElapsedTime(totalTime);
                playAnim.end(entityPatch, null, true);
                player.awake$markEnded();
            }
        } else if (elapsed < 0.0F) {
            if (playAnim.isRepeat()) {
                player.awake$setPrevElapsedTime(totalTime - elapsed);
                player.awake$setElapsedTime(totalTime + elapsed);
            } else {
                player.awake$setElapsedTime(0.0F);
                playAnim.end(entityPatch, null, true);
                player.awake$markEnded();
            }
        } else {
            player.awake$setElapsedTime(elapsed);
        }
    }

    public static boolean decorationsStockHooks() {
        int state = decorationsStockState;
        if (state == 0) {
            state = StockRenderTypes.stockHooks(EntityDecorations.class) ? 1 : -1;
            decorationsStockState = state;
        }
        return state == 1;
    }

    public static boolean animationPlayerStockHooks() {
        int state = animationPlayerStockState;
        if (state == 0) {
            state = StockRenderTypes.stockHooks(AnimationPlayer.class) ? 1 : -1;
            animationPlayerStockState = state;
        }
        return state == 1;
    }
}
