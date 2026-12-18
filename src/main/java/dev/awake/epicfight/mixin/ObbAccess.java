// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import yesman.epicfight.api.collider.OBBCollider;

@Mixin(value = OBBCollider.class, remap = false)
public interface ObbAccess {
    @Accessor("rotatedVertices")
    Vec3[] awake$getRotatedVertices();
}
