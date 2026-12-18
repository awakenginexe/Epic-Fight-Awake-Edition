// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;

import java.util.List;
import java.util.Map;

@Mixin(value = PatchedLivingEntityRenderer.class, remap = false)
public interface PatchedLayersAccess {
    @Accessor("patchedLayers") Map<Class<?>, ?> awake$patchedLayers();
    @Accessor("customLayers") List<?> awake$customLayers();
}
