// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Skips {@code HashMultimap.create()} in {@code CurioInventoryWrapper.clearCachedSlotModifiers} on the client
 * when all slot handlers have empty cached modifiers, and stores per-entity client wing-cache fields invalidated
 * on wrapper mutations.
 */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.capability.CurioInventoryCapability$CurioInventoryWrapper", remap = false)
abstract class CuriosInventoryWrapperMixin implements CuriosIcarusFastPath.WingCacheHolder {
    @Unique private int awake$wingCacheGen;
    @Unique private ItemStack awake$cachedWing;
    @Unique private IItemHandler awake$cachedWingHandler;
    @Unique private int awake$cachedWingSlot = -1;

    @Inject(method = "clearCachedSlotModifiers()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$skipEmptyCachedSlotModifiers(CallbackInfo ci) {
        if (CuriosIcarusFastPath.canSkipClearCachedSlotModifiers(this)) {
            ci.cancel();
        }
    }

    @Inject(method = "reset()V", at = @At("HEAD"), require = 0)
    private void awake$invalidateOnReset(CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Inject(method = "setCurios(Ljava/util/Map;)V", at = @At("HEAD"), require = 0)
    private void awake$invalidateOnSetCurios(Map<?, ?> curios, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Inject(method = {"growSlotType(Ljava/lang/String;I)V", "shrinkSlotType(Ljava/lang/String;I)V"},
            at = @At("HEAD"), require = 0)
    private void awake$invalidateOnResize(String identifier, int amount, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Unique
    private void awake$clearWingCache() {
        this.awake$wingCacheGen = 0;
        this.awake$cachedWing = null;
        this.awake$cachedWingHandler = null;
        this.awake$cachedWingSlot = -1;
        if (TickGuards.isOnRenderThread()) {
            CuriosIcarusFastPath.bumpGeneration();
        }
    }

    @Override public int awake$getWingCacheGen() { return this.awake$wingCacheGen; }
    @Override public void awake$setWingCacheGen(int gen) { this.awake$wingCacheGen = gen; }
    @Override public ItemStack awake$getCachedWing() { return this.awake$cachedWing; }
    @Override public void awake$setCachedWing(ItemStack stack) { this.awake$cachedWing = stack; }
    @Override public IItemHandler awake$getCachedWingHandler() { return this.awake$cachedWingHandler; }
    @Override public void awake$setCachedWingHandler(IItemHandler handler) { this.awake$cachedWingHandler = handler; }
    @Override public int awake$getCachedWingSlot() { return this.awake$cachedWingSlot; }
    @Override public void awake$setCachedWingSlot(int slot) { this.awake$cachedWingSlot = slot; }
}
