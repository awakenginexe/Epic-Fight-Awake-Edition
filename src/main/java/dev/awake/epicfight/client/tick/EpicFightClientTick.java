// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.client.StockRenderTypes;
import yesman.epicfight.api.animation.AnimationPlayer;
import yesman.epicfight.api.animation.property.AnimationProperty;
import yesman.epicfight.api.animation.types.DynamicAnimation;
import yesman.epicfight.api.animation.types.EntityState;
import yesman.epicfight.api.animation.types.LinkAnimation;
import yesman.epicfight.api.animation.types.MovementAnimation;
import yesman.epicfight.api.animation.types.StateSpectrum;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.utils.datastruct.TypeFlexibleHashMap;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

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
