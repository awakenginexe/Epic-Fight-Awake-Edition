// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.CuriosIcarusFastPath;
import dev.awake.epicfight.client.tick.TickGuards;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Skips {@code HashMultimap.create()} in {@code CurioInventoryWrapper.clearCachedSlotModifiers} on the client
 * when all slot handlers have empty cached modifiers, fast-paths empty client Curios lookups, and stores
 * per-entity client wing/emptiness cache fields invalidated on wrapper mutations.
 */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.capability.CurioInventoryCapability$CurioInventoryWrapper", remap = false)
abstract class CuriosInventoryWrapperMixin implements CuriosIcarusFastPath.WingCacheHolder, CuriosIcarusFastPath.EmptyCacheHolder {
    @Unique private int awake$wingCacheGen;
    @Unique private ItemStack awake$cachedWing;
    @Unique private IItemHandler awake$cachedWingHandler;
    @Unique private int awake$cachedWingSlot = -1;
    @Unique private int awake$emptyCacheGen;
    @Unique private byte awake$emptyState;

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

    @Inject(method = "findFirstCurio(Lnet/minecraft/world/item/Item;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFirstCurioItem(Item item, CallbackInfoReturnable<Optional<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(Optional.empty());
        }
    }

    @Inject(method = "findFirstCurio(Ljava/util/function/Predicate;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFirstCurioPred(Predicate<ItemStack> filter, CallbackInfoReturnable<Optional<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(Optional.empty());
        }
    }

    @Inject(method = "findCurio(Ljava/lang/String;I)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFindCurio(String identifier, int index, CallbackInfoReturnable<Optional<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(Optional.empty());
        }
    }

    @Inject(method = "findCurios(Lnet/minecraft/world/item/Item;)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFindCuriosItem(Item item, CallbackInfoReturnable<List<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(new ArrayList<>(0));
        }
    }

    @Inject(method = "findCurios(Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFindCuriosPred(Predicate<ItemStack> filter, CallbackInfoReturnable<List<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(new ArrayList<>(0));
        }
    }

    @Inject(method = "findCurios([Ljava/lang/String;)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastEmptyFindCuriosIds(String[] identifiers, CallbackInfoReturnable<List<?>> cir) {
        if (CuriosIcarusFastPath.isClientEquippedEmpty(this)) {
            cir.setReturnValue(new ArrayList<>(0));
        }
    }

    @Inject(method = {"growSlotType(Ljava/lang/String;I)V", "shrinkSlotType(Ljava/lang/String;I)V"},
            at = @At("HEAD"), require = 0)
    private void awake$invalidateOnResize(String identifier, int amount, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Inject(method = "setEquippedCurio(Ljava/lang/String;ILnet/minecraft/world/item/ItemStack;)V",
            at = @At("TAIL"), require = 0)
    private void awake$invalidateOnSetEquipped(String identifier, int index, ItemStack stack, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Inject(method = "loadInventory(Lnet/minecraft/nbt/ListTag;)V", at = @At("TAIL"), require = 0)
    private void awake$invalidateOnLoadInventory(ListTag data, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Inject(method = "readTag(Lnet/minecraft/nbt/Tag;)V", at = @At("TAIL"), require = 0)
    private void awake$invalidateOnReadTag(Tag tag, CallbackInfo ci) {
        awake$clearWingCache();
    }

    @Unique
    private void awake$clearWingCache() {
        this.awake$wingCacheGen = 0;
        this.awake$cachedWing = null;
        this.awake$cachedWingHandler = null;
        this.awake$cachedWingSlot = -1;
        this.awake$emptyCacheGen = 0;
        this.awake$emptyState = 0;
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
    @Override public int awake$getEmptyCacheGen() { return this.awake$emptyCacheGen; }
    @Override public void awake$setEmptyCacheGen(int gen) { this.awake$emptyCacheGen = gen; }
    @Override public byte awake$getEmptyState() { return this.awake$emptyState; }
    @Override public void awake$setEmptyState(byte state) { this.awake$emptyState = state; }
}
