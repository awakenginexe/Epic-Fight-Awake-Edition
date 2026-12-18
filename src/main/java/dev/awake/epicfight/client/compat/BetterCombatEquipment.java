// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Render-thread entry guard for Better Combat 1.9.0's {@code getEquippedStack_Pre}.
 * Eliminates redundant weapon-attribute lookups for non-offhand slots and canonical empty offhand
 * stacks while preserving live weapon-attribute queries (zero attribute or stack caching).
 */
public final class BetterCombatEquipment {
    static final String APPRENTICE_CODEX_HOOK =
            "jp.aquafactory.apprenticecodex.mixin.BetterCombatWeaponRegistryMixin";
    // 1.0.1 exposes the ResourceLocation overload via @Invoker without changing the stack lookup.
    static final String APPRENTICE_CODEX_ACCESSOR =
            "jp.aquafactory.apprenticecodex.mixin.BetterCombatWeaponRegistryAccessor";
    static final String BENCHMARK_PROBE_HOOK =
            "dev.awake.benchmark.mixin.WeaponRegistryProbe";
    static final String QUICK_SKIN_HOOK =
            "com.quickskin.mod.mixin.PreviewEquipmentMixin";
    static final String IRONS_LIB_HOOK =
            "io.redspace.ironslib.internal.mixin.ClientPlayerMixin";
    static final Set<String> PLAYER_SLOT_NAMES = Set.of("getItemBySlot", "m_6844_");

    private static boolean checked;
    private static State state;

    private BetterCombatEquipment() {}

    /**
     * Returns {@code true} when the call has been fully handled and Better Combat's original
     * {@code getEquippedStack_Pre} body must return immediately, or {@code false} to fall through.
     */
    public static boolean handlePre(Player player, EquipmentSlot slot, CallbackInfoReturnable<ItemStack> cir) {
        if (!RenderSystem.isOnRenderThread()) return false;
        if (!checked) {
            checked = true;
            state = verify();
        }
        State current = state;
        if (current == null || player == null || cir == null) return false;
        if (slot != EquipmentSlot.OFFHAND) return true;
        Inventory inventory = player.getInventory();
        if (inventory == null || inventory.offhand == null || inventory.offhand.isEmpty()) return false;
        ItemStack offHand = inventory.offhand.get(0);
        if (current.allowEmptyOffhandSkip && offHand == ItemStack.EMPTY) return true;
        ItemStack mainHand = inventory.getSelected();
        try {
            if (current.isTwoHanded(mainHand) || current.isTwoHanded(offHand)) {
                cir.setReturnValue(ItemStack.EMPTY);
                cir.cancel();
            }
            return true;
        } catch (RuntimeException | Error propagate) {
            throw propagate;
        } catch (Throwable unavailable) {
            state = null;
            AwakeConfig.LOGGER.warn("Disabling Better Combat slot guard after unexpected failure", unavailable);
            return false;
        }
    }

    /**
     * Pure testable mirror of the render-thread decision logic without Minecraft static bootstrap.
     * {@code canonicalEmpty} is {@code ItemStack.EMPTY} in production and an injected sentinel in tests.
     */
    static <S> boolean evaluate(EquipmentSlot slot, boolean allowEmptyOffhandSkip, S canonicalEmpty,
                                Supplier<S> mainHandSupplier, Supplier<S> offHandSupplier,
                                Predicate<S> twoHandedLookup, CallbackInfoReturnable<S> cir) {
        if (slot != EquipmentSlot.OFFHAND) return true;
        S offHand = offHandSupplier.get();
        if (allowEmptyOffhandSkip && offHand == canonicalEmpty) return true;
        S mainHand = mainHandSupplier.get();
        if (twoHandedLookup.test(mainHand) || twoHandedLookup.test(offHand)) {
            cir.setReturnValue(canonicalEmpty);
            cir.cancel();
        }
        return true;
    }

    private static State verify() {
        try {
            if (!BetterCombatEquipmentPatcher.isPatched()) {
                AwakeConfig.LOGGER.info("Keeping original Better Combat slot handler: patch state unavailable");
                return null;
            }
            ModList mods = ModList.get();
            if (!CompatGuards.version(mods, "bettercombat", "1.9.0+1.20.1")) return null;
            ClassLoader loader = BetterCombatEquipment.class.getClassLoader();
            Class<?> weaponRegistry = Class.forName("net.bettercombat.logic.WeaponRegistry", false, loader);
            Class<?> weaponAttributes = Class.forName("net.bettercombat.api.WeaponAttributes", false, loader);
            var registryHooks = StockRenderTypes.foreignHooks(weaponRegistry);
            var attributeHooks = StockRenderTypes.foreignHooks(weaponAttributes);
            if (!verifyWeaponRegistryHooks(registryHooks, attributeHooks,
                    CompatGuards.version(mods, "apprenticecodex", "1.0.1"), AwakeConfig.INSTANCE.codexSlotGuard)) {
                AwakeConfig.LOGGER.info("Keeping original Better Combat slot handler: registry={}, attributes={}",
                        registryHooks, attributeHooks);
                return null;
            }
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle getAttributes = lookup.findStatic(weaponRegistry, "getAttributes",
                            MethodType.methodType(weaponAttributes, ItemStack.class))
                    .asType(MethodType.methodType(Object.class, ItemStack.class));
            MethodHandle isTwoHanded = lookup.findVirtual(weaponAttributes, "isTwoHanded",
                            MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            boolean quickSkin400 = CompatGuards.version(mods, "quickskin", "4.0.0");
            boolean ironsLib230 = CompatGuards.version(mods, "irons_lib", "1.20.1-2.3.0");
            boolean allowEmptyOffhandSkip = verifySlotHooks(
                    BetterCombatEquipmentPatcher.slotHookMixins(), quickSkin400, ironsLib230)
                    && verifyRuntimeSlotHooks(
                    StockRenderTypes.foreignHooks(Player.class), quickSkin400, ironsLib230,
                    hook -> CompatGuards.mixinTargetsMethod(loader, hook, PLAYER_SLOT_NAMES));
            AwakeConfig.LOGGER.info("Verified Better Combat slot guard (emptyOffhandSkip={})", allowEmptyOffhandSkip);
            return new State(getAttributes, isTwoHanded, allowEmptyOffhandSkip);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            AwakeConfig.LOGGER.warn("Keeping original Better Combat slot handler", unavailable);
            return null;
        }
    }

    static boolean verifyWeaponRegistryHooks(Set<String> registryHooks, Set<String> attributesHooks,
                                             boolean apprenticeCodex101, boolean allowCodexInvoker) {
        if (registryHooks == null || attributesHooks == null || !attributesHooks.isEmpty()) return false;
        for (String hook : registryHooks) {
            if (BENCHMARK_PROBE_HOOK.equals(hook)) continue;
            if (apprenticeCodex101 && (APPRENTICE_CODEX_HOOK.equals(hook) || (allowCodexInvoker && APPRENTICE_CODEX_ACCESSOR.equals(hook)))) continue;
            return false;
        }
        return true;
    }

    static boolean verifySlotHooks(Set<String> slotHooks, boolean quickSkin400, boolean ironsLib230) {
        if (slotHooks == null) return false;
        for (String hook : slotHooks) {
            if (BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN.equals(hook)) continue;
            if (QUICK_SKIN_HOOK.equals(hook) && quickSkin400) continue;
            if (IRONS_LIB_HOOK.equals(hook) && ironsLib230) continue;
            return false;
        }
        return true;
    }

    static boolean verifyRuntimeSlotHooks(Set<String> playerMixins, boolean quickSkin400, boolean ironsLib230,
                                          java.util.function.Function<String, Boolean> targetInspector) {
        if (playerMixins == null || targetInspector == null) return false;
        for (String hook : playerMixins) {
            if (hook.startsWith("dev.awake.benchmark.mixin.")) continue;
            if (BetterCombatEquipmentPatcher.BETTER_COMBAT_MIXIN.equals(hook)) continue;
            if (QUICK_SKIN_HOOK.equals(hook) && quickSkin400) continue;
            if (IRONS_LIB_HOOK.equals(hook) && ironsLib230) continue;
            Boolean hitsSlot = targetInspector.apply(hook);
            if (hitsSlot == null || hitsSlot) return false;
        }
        return true;
    }

    private record State(MethodHandle getAttributes, MethodHandle isTwoHanded, boolean allowEmptyOffhandSkip) {
        boolean isTwoHanded(ItemStack stack) throws Throwable {
            Object attributes = getAttributes.invokeExact(stack);
            return attributes != null && (boolean) isTwoHanded.invokeExact(attributes);
        }
    }
}
