// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.tick.PehkuiClientCache;
import dev.awake.epicfight.client.tick.TickGuards;
import it.unimi.dsi.fastutil.floats.Float2FloatFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.SortedSet;

/**
 * Client-only steady-state tick skip and entity-revision-stamped {@code getScale(float)} cache for Pehkui 3.8.2
 * {@code ScaleData}. Every mutator bumps the owning entity's revision so all child/dependent scales invalidate
 * immediately on any scale change or transition start.
 */
@Pseudo
@Mixin(targets = "virtuoel.pehkui.api.ScaleData", remap = false)
abstract class PehkuiScaleDataMixin implements PehkuiClientCache.ScaleDataAccess {
    @Shadow private float baseScale;
    @Shadow private float prevBaseScale;
    @Shadow private float initialScale;
    @Shadow private float targetScale;
    @Shadow private int scaleTicks;
    @Shadow private boolean shouldSync;
    @Shadow private Entity entity;
    @Shadow private float cachedScale;
    @Shadow private float cachedPrevScale;
    @Shadow private SortedSet<?> baseValueModifiers;

    @Unique private int awake$cachedRev;
    @Unique private int awake$cachedEpoch;
    @Unique private int awake$cachedModifierSize = -1;
    @Unique private int awake$cachedTickRev;
    @Unique private int awake$cachedTickEpoch;
    @Unique private int awake$cachedTickModSize = -1;
    @Unique private int awake$verifiedRev;
    @Unique private int awake$verifiedEpoch;
    @Unique private int awake$verifiedModSize = -1;
    @Unique private boolean awake$verifiedPure;
    @Unique private boolean awake$scaleHit;
    @Unique private float awake$cachedClientScale = Float.NaN;
    @Unique private Object awake$scaleTypeCache;

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipSteadyClientTick(CallbackInfo ci) {
        if (awake$canSkipSteadyClientTick()) {
            ci.cancel();
        }
    }

    @Inject(method = "getScale(F)F", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$readCachedClientScale(float delta, CallbackInfoReturnable<Float> ci) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)
                || !PehkuiClientCache.isReady()
                || !awake$isExactScaleDataClass()) {
            return;
        }
        if (!TickGuards.isClientRenderThread(this.entity)) return;
        int entityRev = PehkuiClientCache.entityRevision(this.entity);
        int epoch = PehkuiClientCache.clientEpoch();
        if (entityRev != 0 && this.awake$cachedRev == entityRev && this.awake$cachedEpoch == epoch
                && this.baseValueModifiers != null && this.baseValueModifiers.size() == this.awake$cachedModifierSize
                && !Float.isNaN(this.awake$cachedClientScale)) {
            if (RenderStats.ENABLED) {
                RenderStats.pehkuiScaleHits++;
            }
            this.awake$scaleHit = true;
            ci.setReturnValue(this.awake$cachedClientScale);
        }
    }

    @Inject(method = "getScale(F)F", at = @At("RETURN"), require = 0)
    private void awake$storeCachedClientScale(float delta, CallbackInfoReturnable<Float> ci) {
        if (this.awake$scaleHit) {
            this.awake$scaleHit = false;
            return;
        }
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)
                || !PehkuiClientCache.isReady()
                || !awake$isExactScaleDataClass()) {
            return;
        }
        if (!TickGuards.isClientRenderThread(this.entity)) return;
        int entityRev = PehkuiClientCache.entityRevision(this.entity);
        if (entityRev == 0 || this.baseValueModifiers == null) return;
        int epoch = PehkuiClientCache.clientEpoch();
        int modSize = this.baseValueModifiers.size();

        if (this.awake$cachedRev == entityRev && this.awake$cachedEpoch == epoch
                && this.awake$cachedModifierSize == modSize) {
            return;
        }

        boolean verifiedStampValid = this.awake$verifiedRev == entityRev
                && this.awake$verifiedEpoch == epoch
                && this.awake$verifiedModSize == modSize;
        if (verifiedStampValid && !this.awake$verifiedPure && AwakeConfig.INSTANCE.pehkuiNegativeCache) {
            if (RenderStats.ENABLED) {
                RenderStats.pehkuiScaleNegHits++;
            }
            return;
        }

        if (!awake$isLocalSteadyState() || PehkuiClientCache.isFirstUpdate(this.entity)) {
            return;
        }

        boolean pure = (verifiedStampValid && this.awake$verifiedPure)
                || PehkuiClientCache.isTransitivelySteadyAndPure(this);
        if (pure) {
            float computed = ci.getReturnValueF();
            if (!Float.isNaN(computed)) {
                this.awake$cachedClientScale = computed;
                this.awake$cachedModifierSize = modSize;
                this.awake$cachedEpoch = epoch;
                this.awake$cachedRev = entityRev;
                this.awake$verifiedPure = true;
                this.awake$verifiedModSize = modSize;
                this.awake$verifiedEpoch = epoch;
                this.awake$verifiedRev = entityRev;
                if (RenderStats.ENABLED) {
                    RenderStats.pehkuiScaleStores++;
                }
            }
        } else if (AwakeConfig.INSTANCE.pehkuiNegativeCache) {
            this.awake$verifiedPure = false;
            this.awake$verifiedModSize = modSize;
            this.awake$verifiedEpoch = epoch;
            this.awake$verifiedRev = entityRev;
        }
    }

    @Inject(method = {"invalidateCachedScales()V", "invalidateCachedModifiers()V", "onUpdate()V"},
            at = @At("HEAD"), require = 0)
    private void awake$bumpOnInvalidate(CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = {"setBaseScale(F)V", "setTargetScale(F)V"}, at = @At("HEAD"), require = 0)
    private void awake$bumpOnFloatScaleChange(float scale, CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "setScaleTickDelay(I)V", at = @At("HEAD"), require = 0)
    private void awake$bumpOnTickDelay(int ticks, CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "setPersistence(Ljava/lang/Boolean;)V", at = @At("HEAD"), require = 0)
    private void awake$bumpOnPersistence(Boolean persistent, CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "setEasing(Lit/unimi/dsi/fastutil/floats/Float2FloatFunction;)V", at = @At("HEAD"), require = 0)
    private void awake$bumpOnEasing(Float2FloatFunction easing, CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "readNbt(Lnet/minecraft/nbt/CompoundTag;)V", at = @At("HEAD"), require = 0)
    private void awake$bumpOnReadNbt(CompoundTag tag, CallbackInfo ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "resetScale(Z)Lvirtuoel/pehkui/api/ScaleData;", at = @At("HEAD"), require = 0)
    private void awake$bumpOnReset(boolean notifyListener, CallbackInfoReturnable<Object> ci) {
        awake$invalidateEntityScales();
    }

    @Inject(method = "fromScale(Lvirtuoel/pehkui/api/ScaleData;Z)Lvirtuoel/pehkui/api/ScaleData;",
            at = @At("HEAD"), require = 0)
    private void awake$bumpOnFromScale(@Coerce Object scaleData, boolean notifyListener,
                                       CallbackInfoReturnable<Object> ci) {
        awake$invalidateEntityScales();
    }

    @Override
    public boolean awake$canSkipSteadyClientTick() {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_PEHKUI)
                || !PehkuiClientCache.isReady()
                || !awake$isExactScaleDataClass()) {
            return false;
        }
        if (!TickGuards.isClientRenderThread(this.entity)) return false;
        if (!awake$isLocalSteadyState()) return false;
        SortedSet<?> mods = this.baseValueModifiers;
        if (mods == null) return false;
        int entityRev = PehkuiClientCache.entityRevision(this.entity);
        if (entityRev == 0) return false;
        int epoch = PehkuiClientCache.clientEpoch();
        int modSize = mods.size();
        boolean tickStampValid = this.awake$cachedTickRev == entityRev
                && this.awake$cachedTickEpoch == epoch
                && this.awake$cachedTickModSize == modSize;
        if (!tickStampValid) {
            boolean verifiedStampValid = this.awake$verifiedRev == entityRev
                    && this.awake$verifiedEpoch == epoch
                    && this.awake$verifiedModSize == modSize;
            if (verifiedStampValid && !this.awake$verifiedPure && AwakeConfig.INSTANCE.pehkuiNegativeCache) {
                return false;
            }
            if (PehkuiClientCache.isFirstUpdate(this.entity)) {
                return false;
            }
            boolean pure = (verifiedStampValid && this.awake$verifiedPure)
                    || PehkuiClientCache.isTransitivelySteadyAndPure(this);
            if (!pure) {
                if (AwakeConfig.INSTANCE.pehkuiNegativeCache) {
                    this.awake$verifiedPure = false;
                    this.awake$verifiedModSize = modSize;
                    this.awake$verifiedEpoch = epoch;
                    this.awake$verifiedRev = entityRev;
                }
                return false;
            }
            // Clear cachedScale/cachedPrevScale on parent/epoch/modifier change just like ScaleData.tick() offset 0,
            // without calling invalidateCachedScales() which would bump entityRevision.
            if (!Float.isNaN(this.cachedScale)) this.cachedScale = Float.NaN;
            if (!Float.isNaN(this.cachedPrevScale)) this.cachedPrevScale = Float.NaN;
            this.awake$cachedTickRev = entityRev;
            this.awake$cachedTickEpoch = epoch;
            this.awake$cachedTickModSize = modSize;
            this.awake$verifiedPure = true;
            this.awake$verifiedModSize = modSize;
            this.awake$verifiedEpoch = epoch;
            this.awake$verifiedRev = entityRev;
        }
        if (!PehkuiClientCache.hasNoTickCallbacks(awake$getScaleTypeObj())) {
            return false;
        }
        if (RenderStats.ENABLED) {
            RenderStats.pehkuiTickSkips++;
        }
        return true;
    }

    @Unique
    private void awake$invalidateEntityScales() {
        this.awake$cachedRev = 0;
        this.awake$cachedTickRev = 0;
        this.awake$verifiedRev = 0;
        this.awake$verifiedPure = false;
        this.awake$cachedClientScale = Float.NaN;
        PehkuiClientCache.bumpEntityRevision(this.entity);
    }

    @Override
    public boolean awake$isExactScaleDataClass() {
        Class<?> exact = PehkuiClientCache.scaleDataClass();
        return exact != null && this.getClass() == exact;
    }

    @Override
    public boolean awake$isLocalSteadyState() {
        return PehkuiClientCache.isLocalSteadyState(
                this.baseScale, this.prevBaseScale, this.initialScale,
                this.targetScale, this.scaleTicks, this.shouldSync);
    }

    @Override
    public Entity awake$getOwnerEntity() {
        return this.entity;
    }

    @Override
    public SortedSet<?> awake$getBaseValueModifiers() {
        return this.baseValueModifiers;
    }

    @Override
    public Object awake$getScaleTypeObj() {
        Object cached = this.awake$scaleTypeCache;
        if (cached == null) {
            cached = PehkuiClientCache.getScaleTypeField(this);
            this.awake$scaleTypeCache = cached;
        }
        return cached;
    }
}
