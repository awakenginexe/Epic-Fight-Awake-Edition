// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.LayerFastPath;
import dev.awake.epicfight.client.RebakedMeshAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import yesman.epicfight.api.client.model.SkinnedMesh;

@Mixin(value = SkinnedMesh.class, remap = false)
abstract class RebakedMeshAccessMixin implements RebakedMeshAccess {
    @Unique private byte awake$dynamicParts;

    @Override
    public boolean awake$hasDynamicParts() {
        byte state = this.awake$dynamicParts;
        if (state != 0) return state == 2;
        boolean dynamic = LayerFastPath.hasDynamicParts((SkinnedMesh) (Object) this);
        this.awake$dynamicParts = dynamic ? (byte) 2 : (byte) 1;
        return dynamic;
    }
}
