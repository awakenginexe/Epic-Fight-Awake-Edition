// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.tick.PehkuiClientCache;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/**
 * Adds a concurrent-safe ordinal {@code ScaleData[]} lookup array and revision counter onto {@link Entity}
 * for client-thread Pehkui {@code pehkui_getScaleData(ScaleType)} hits. Priority 1500 applies after Pehkui's
 * {@code ThreadSafeScaledEntityMixin}.
 */
@Mixin(value = Entity.class, remap = false, priority = 1500)
abstract class PehkuiScaleEntityMixin implements PehkuiClientCache.EntityScaleCache {
    @Unique private volatile Object[] awake$pehkuiAllScales;
    @Unique private volatile int awake$pehkuiRevision = 1;
    @Unique private boolean awake$pehkuiHit;

    @Inject(method = "pehkui_getScaleData(Lvirtuoel/pehkui/api/ScaleType;)Lvirtuoel/pehkui/api/ScaleData;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastGetScaleData(@Coerce Object scaleType, CallbackInfoReturnable<Object> ci) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)
                || !TickGuards.isClientRenderThread((Entity) (Object) this)
                || !PehkuiClientCache.isReady()) {
            return;
        }
        int ordinal = PehkuiClientCache.ordinalFor(scaleType);
        Object hit = awake$getCachedScaleData(ordinal);
        if (hit != null) {
            if (RenderStats.ENABLED) {
                RenderStats.pehkuiGetHits++;
            }
            this.awake$pehkuiHit = true;
            ci.setReturnValue(hit);
        }
    }

    @Inject(method = "pehkui_getScaleData(Lvirtuoel/pehkui/api/ScaleType;)Lvirtuoel/pehkui/api/ScaleData;",
            at = @At("RETURN"), require = 0)
    private void awake$recordScaleData(@Coerce Object scaleType, CallbackInfoReturnable<Object> ci) {
        if (this.awake$pehkuiHit) {
            this.awake$pehkuiHit = false;
            return;
        }
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)) return;
        Object result = ci.getReturnValue();
        if (result == null || !TickGuards.isClientRenderThread((Entity) (Object) this) || !PehkuiClientCache.isReady()) {
            return;
        }
        if (RenderStats.ENABLED) {
            RenderStats.pehkuiGetMisses++;
        }
        int ordinal = PehkuiClientCache.ordinalFor(scaleType);
        if (ordinal >= 0 && awake$getCachedScaleData(ordinal) != result) {
            awake$putCachedScaleData(ordinal, result);
        }
    }

    @Override
    public Object awake$getCachedScaleData(int ordinal) {
        if (ordinal < 0) return null;
        Object[] arr = this.awake$pehkuiAllScales;
        if (arr != null && ordinal < arr.length) {
            return PehkuiClientCache.getArrayElementAcquire(arr, ordinal);
        }
        return null;
    }

    @Override
    public void awake$putCachedScaleData(int ordinal, Object scaleData) {
        if (ordinal < 0 || scaleData == null) return;
        synchronized (PehkuiClientCache.lockFor((Entity) (Object) this)) {
            Object[] arr = this.awake$pehkuiAllScales;
            if (arr == null || ordinal >= arr.length) {
                int newLen = Math.max(ordinal + 1, arr == null ? 32 : arr.length * 2);
                Object[] grown = arr == null ? new Object[newLen] : Arrays.copyOf(arr, newLen);
                grown[ordinal] = scaleData;
                this.awake$pehkuiAllScales = grown;
            } else {
                PehkuiClientCache.setArrayElementRelease(arr, ordinal, scaleData);
            }
        }
    }

    @Override
    public int awake$getPehkuiRevision() {
        return this.awake$pehkuiRevision;
    }

    @Override
    public void awake$bumpPehkuiRevision() {
        synchronized (PehkuiClientCache.lockFor((Entity) (Object) this)) {
            int next = this.awake$pehkuiRevision + 1;
            if (next == 0) next = 1;
            this.awake$pehkuiRevision = next;
        }
    }
}
