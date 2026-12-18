// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import yesman.epicfight.api.client.model.MeshPart;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import java.util.function.Supplier;

@Mixin(value = MeshPart.class, remap = false)
public interface VanillaPartAccess {
    @Accessor("vanillaPartTracer") Supplier<OpenMatrix4f> awake$vanillaPartTracer();
}
