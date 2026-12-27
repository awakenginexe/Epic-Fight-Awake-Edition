// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeEdition;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import yesman.epicfight.api.client.model.rebake.ArmorRebaker;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

@Mod.EventBusSubscriber(modid = AwakeEdition.ID, value = Dist.CLIENT)
public final class ArmorTrimCache {
    private static final Entry[] ENTRIES = new Entry[32];
    private static RegistryAccess registry;

    private ArmorTrimCache() {}

    public static Optional<ArmorTrim> get(RegistryAccess access, ItemStack stack) {
        if (ArmorRebaker.isCapturing()) return Optional.empty();
        CompoundTag trim = stack.getTagElement("Trim");
        if (!canonical(trim) || !stack.is(ItemTags.TRIMMABLE_ARMOR) || !RenderSystem.isOnRenderThread() || !StockCodec.SUPPORTED) {
            return ArmorTrim.getTrim(access, stack);
        }
        String material = trim.getString("material");
        String pattern = trim.getString("pattern");
        if (material.length() > 256 || pattern.length() > 256) return ArmorTrim.getTrim(access, stack);
        if (registry != access) {
            clear();
            registry = access;
        }
        int slot = (31 * material.hashCode() + pattern.hashCode()) & (ENTRIES.length - 1);
        Entry entry = ENTRIES[slot];
        if (entry != null && entry.material.equals(material) && entry.pattern.equals(pattern)) {
            if (RenderStats.ENABLED) RenderStats.trimLookup(true);
            return entry.trim;
        }
        Optional<ArmorTrim> decoded = ArmorTrim.getTrim(access, stack);
        if (decoded.isPresent()) ENTRIES[slot] = new Entry(material, pattern, decoded);
        if (RenderStats.ENABLED) RenderStats.trimLookup(false);
        return decoded;
    }

    static boolean canonical(CompoundTag tag) {
        return tag != null && tag.size() == 2 && tag.contains("material", Tag.TAG_STRING)
                && tag.contains("pattern", Tag.TAG_STRING);
    }

    public static void clear() {
        registry = null;
        Arrays.fill(ENTRIES, null);
    }

    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        if (AwakeConfig.INSTANCE.cacheArmorTrims && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED) {
            Minecraft.getInstance().execute(ArmorTrimCache::clear);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (AwakeConfig.INSTANCE.cacheArmorTrims) Minecraft.getInstance().execute(ArmorTrimCache::clear);
    }

    private record Entry(String material, String pattern, Optional<ArmorTrim> trim) {}

    static boolean stockTrimHooks(Set<String> hooks) {
        return hooks.isEmpty() || hooks.equals(Set.of("yesman.epicfight.mixin.client.MixinArmorTrim"));
    }

    private static final class StockCodec {
        private static final boolean SUPPORTED = stockTrimHooks(StockRenderTypes.foreignHooks(ArmorTrim.class));
    }
}
