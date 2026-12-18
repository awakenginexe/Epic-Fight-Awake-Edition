// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.util.Map;

@Mixin(value = EntityDecorations.class, remap = false)
public interface VisualDecorationAccess {
    @Accessor("overlay") Map<?, ?> awake$overlayModifiers();
    @Accessor("colors") Map<?, ?> awake$colorModifiers();
    @Accessor("lights") Map<?, ?> awake$lightModifiers();
    @Accessor("decorationOverlays") Map<?, ?> awake$decorationOverlays();
}
