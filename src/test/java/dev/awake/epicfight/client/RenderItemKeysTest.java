// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.google.common.collect.HashBiMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RenderItemKeysTest {
    @Test
    void liveReverseLookupSeesInactiveOverridesRemapsAndRemoval() throws ReflectiveOperationException {
        // The registry factory initializes the whole game in a plain JVM.
        var key = ResourceKey.class.getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
        key.setAccessible(true);
        var owner = Class.forName(ForgeRegistry.class.getName() + "$OverrideOwner");
        var make = owner.getDeclaredConstructor(String.class, ResourceKey.class);
        make.setAccessible(true);
        var field = owner.getDeclaredField("key");
        field.setAccessible(true);
        var owners = HashBiMap.create();
        var lookup = new RenderItemKeys.Reverse(owners.inverse(), field);
        var registry = new ResourceLocation("test:items");
        var first = new ResourceLocation("test:first");
        var replacement = new ResourceLocation("test:replacement");
        var initialKey = key.newInstance(registry, first);
        Object inactive = new Object(), active = new Object();
        owners.put(make.newInstance("original", initialKey), inactive);
        owners.put(make.newInstance("override", initialKey), active);
        assertSame(first, lookup.key(inactive));
        assertSame(first, lookup.key(active));
        owners.inverse().put(active, make.newInstance("override", key.newInstance(registry, replacement)));
        assertSame(replacement, lookup.key(active));
        assertSame(first, lookup.key(inactive));
        owners.clear();
        assertNull(lookup.key(active));
        assertNull(lookup.key(inactive));
        owners.put(make.newInstance("reload", initialKey), active);
        assertSame(first, lookup.key(active));
    }
}
