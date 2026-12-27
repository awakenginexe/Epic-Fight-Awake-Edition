// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArmorTrimCacheTest {
    @Test
    void onlyThePinnedCodecShapeCanBeMemoized() {
        CompoundTag trim = new CompoundTag();
        trim.putString("material", "minecraft:gold");
        assertFalse(ArmorTrimCache.canonical(trim));
        trim.putString("pattern", "minecraft:sentry");
        assertTrue(ArmorTrimCache.canonical(trim));
        trim.putString("addon", "custom");
        assertFalse(ArmorTrimCache.canonical(trim));
        trim.remove("addon");
        trim.putInt("pattern", 1);
        assertFalse(ArmorTrimCache.canonical(trim));
        assertFalse(ArmorTrimCache.canonical(null));
    }

    @Test
    void allowsUpstreamMixinArmorTrimAndRejectsUnknownHooks() {
        assertTrue(ArmorTrimCache.stockTrimHooks(Set.of()));
        assertTrue(ArmorTrimCache.stockTrimHooks(Set.of("yesman.epicfight.mixin.client.MixinArmorTrim")));
        assertFalse(ArmorTrimCache.stockTrimHooks(Set.of("yesman.epicfight.mixin.client.MixinArmorTrim", "com.example.OtherTrim")));
        assertFalse(ArmorTrimCache.stockTrimHooks(Set.of("unknown")));
    }
}
