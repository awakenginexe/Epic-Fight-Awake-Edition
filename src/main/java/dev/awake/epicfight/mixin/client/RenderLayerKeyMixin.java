// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = RenderLayer.class, remap = true)
abstract class RenderLayerKeyMixin implements SyncedModelLayerFastPath.KeyCache {
    @Unique private String awake$baseKey;
    @Unique private String awake$slimKey;

    @Override
    public String awake$baseKey() {
        return awake$baseKey;
    }

    @Override
    public void awake$setBaseKey(String key) {
        awake$baseKey = key;
    }

    @Override
    public String awake$slimKey() {
        return awake$slimKey;
    }

    @Override
    public void awake$setSlimKey(String key) {
        awake$slimKey = key;
    }
}
