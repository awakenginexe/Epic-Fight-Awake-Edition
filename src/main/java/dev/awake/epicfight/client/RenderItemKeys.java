// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.google.common.collect.HashBiMap;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistry;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;

/** Keep the live reverse lookup, including inactive overrides. No ItemStack, attribute or ID cache. */
public final class RenderItemKeys {
    private static boolean checked;
    private static Reverse reverse;

    private RenderItemKeys() {}

    public static ResourceLocation lookup(DefaultedRegistry<Item> registry, Item item) {
        if (RenderSystem.isOnRenderThread() && ComputePolicy.inWorldPass() && registry == BuiltInRegistries.ITEM) {
            if (AwakeConfig.INSTANCE.liveItemKeys && !checked) {
                checked = true;
                reverse = verify(registry);
                AwakeConfig.LOGGER.info("Better Combat live item key lookup verified={}", reverse != null);
            }
            long start = 0;
            if (RenderStats.ENABLED) {
                if ((++RenderStats.itemKeyLookups & 127) == 0) start = System.nanoTime();
            }
            ResourceLocation result = null;
            if (reverse != null) {
                try {
                    result = reverse.key(item);
                } catch (IllegalAccessException | IllegalArgumentException | ClassCastException changed) {
                    reverse = null;
                    AwakeConfig.LOGGER.warn("Keeping original Forge item lookup", changed);
                }
            }
            if (result == null) result = registry.getKey(item);
            else if (RenderStats.ENABLED) RenderStats.liveItemKeys++;
            if (start != 0) {
                RenderStats.itemKeyNanos += System.nanoTime() - start;
                RenderStats.itemKeySamples++;
            }
            return result;
        }
        return registry.getKey(item);
    }

    // Forge 47.4.28 uses owners.inverse(), including inactive overrides, then wraps the result three times.
    record Reverse(Map<?, ?> owners, Field resourceKey) {
        ResourceLocation key(Object item) throws IllegalAccessException {
            Object owner = owners.get(item);
            if (owner == null) return null;
            var key = (ResourceKey<?>) resourceKey.get(owner);
            return key == null ? null : key.location();
        }
    }

    private static Field fixedField(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        if (!Modifier.isFinal(field.getModifiers()) || !field.trySetAccessible()) throw new IllegalAccessException(name);
        return field;
    }

    private static Reverse verify(DefaultedRegistry<Item> registry) {
        try {
            var mods = ModList.get();
            Class<?> wrapper = registry.getClass();
            if (!TranslucentBatch.version(mods, "forge", "47.4.28")
                    || !TranslucentBatch.version(mods, "bettercombat", "1.9.0+1.20.1")
                    || !wrapper.getName().equals("net.minecraftforge.registries.NamespacedDefaultedWrapper")
                    || !StockRenderTypes.stockHooks(wrapper)) return null;
            for (Class<?> type : new Class<?>[]{wrapper.getSuperclass(), ForgeRegistry.class}) {
                for (String hook : StockRenderTypes.foreignHooks(type)) {
                    if (!known(mods, hook)) {
                        AwakeConfig.LOGGER.info("Keeping original registry lookup for {}", hook);
                        return null;
                    }
                }
            }
            Object delegate = fixedField(wrapper.getSuperclass(), "delegate").get(registry);
            if (delegate.getClass() != ForgeRegistry.class) return null;
            Object owners = fixedField(ForgeRegistry.class, "owners").get(delegate);
            if (!(owners instanceof HashBiMap<?, ?> map)) return null;
            Class<?> owner = Class.forName(ForgeRegistry.class.getName() + "$OverrideOwner", false,
                    ForgeRegistry.class.getClassLoader());
            if (!owner.isRecord() || !StockRenderTypes.stockHooks(owner)) return null;
            var lookup = new Reverse(map.inverse(), fixedField(owner, "key"));
            for (Item item : registry) {
                if (!registry.getKey(item).equals(lookup.key(item))) return null;
            }
            return lookup;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            AwakeConfig.LOGGER.warn("Cannot verify Forge item lookup", failure);
            return null;
        }
    }

    private static boolean known(ModList mods, String hook) {
        return switch (hook) {
            case "org.embeddedt.modernfix.common.mixin.bugfix.concurrency.NamespacedWrapperMixin",
                    "org.embeddedt.modernfix.common.mixin.perf.fast_forge_dummies.NamespacedHolderHelperMixin",
                    "org.embeddedt.modernfix.common.mixin.perf.fast_registry_validation.ForgeRegistryMixin",
                    "org.embeddedt.modernfix.common.mixin.perf.forge_registry_alloc.ForgeRegistryMixin" ->
                    TranslucentBatch.version(mods, "modernfix", "5.27.91");
            case "org.sinytra.connector.mod.mixin.registries.ForgeRegistryMixin",
                    "org.sinytra.connector.mod.mixin.registries.ClientForgeRegistryMixin",
                    "org.sinytra.connector.mod.mixin.registries.NamespacedWrapperMixin" ->
                    TranslucentBatch.version(mods, "connectormod", "1.0.0-beta.49+1.20.1");
            case "net.fabricmc.fabric.mixin.registry.sync.NamespacedWrapperMixin" ->
                    TranslucentBatch.version(mods, "fabric_registry_sync_v0", "2.3.6+1c0ea72177");
            case "net.lixir.vminus.mixins.forge.registries.ForgeRegistryMixin" ->
                    TranslucentBatch.version(mods, "vminus", "3.3.1") || TranslucentBatch.version(mods, "vminus", "3.3.2");
            default -> false;
        };
    }
}
