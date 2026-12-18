// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.PehkuiClientCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

import java.util.Collection;

/**
 * Stores a stable per-{@code ScaleType} ordinal and cached tick-callback collection references
 * directly on {@code ScaleType} instances to avoid map lookups and handle invocations on hot paths.
 */
@Pseudo
@Mixin(targets = "virtuoel.pehkui.api.ScaleType", remap = false)
abstract class PehkuiScaleTypeOrdinalMixin implements PehkuiClientCache.ScaleTypeAccess {
    @Unique private volatile int awake$ordinal = -1;
    @Unique private volatile Collection<?> awake$preTickRef;
    @Unique private volatile Collection<?> awake$postTickRef;

    @Override
    public int awake$getOrdinal() {
        return this.awake$ordinal;
    }

    @Override
    public void awake$setOrdinal(int ordinal) {
        this.awake$ordinal = ordinal;
    }

    @Override
    public Collection<?> awake$getPreTickRef() {
        return this.awake$preTickRef;
    }

    @Override
    public void awake$setPreTickRef(Collection<?> preTick) {
        this.awake$preTickRef = preTick;
    }

    @Override
    public Collection<?> awake$getPostTickRef() {
        return this.awake$postTickRef;
    }

    @Override
    public void awake$setPostTickRef(Collection<?> postTick) {
        this.awake$postTickRef = postTick;
    }
}
