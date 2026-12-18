// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.AnimateTickBiomeGuard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips redundant Voronoi biome lookups inside {@code ClientLevel.doAnimateTick} when the per-tick +/-36
 * Voronoi envelope (or the block's exact Voronoi neighborhood section mask) contains zero biomes with ambient
 * particles. Priority 1500 applies after Embeddium's overwrite.
 */
@Mixin(value = ClientLevel.class, remap = false, priority = 1500)
abstract class ClientLevelAnimateTickMixin {
    @Unique private AnimateTickBiomeGuard.TickState awake$biomeGuardState;

    @Inject(method = {"animateTick", "m_104784_"}, at = @At("HEAD"))
    private void awake$beginAnimateTick(int cx, int cy, int cz, CallbackInfo ci) {
        AnimateTickBiomeGuard.TickState state = this.awake$biomeGuardState;
        if (state == null) {
            state = new AnimateTickBiomeGuard.TickState();
            this.awake$biomeGuardState = state;
        }
        AnimateTickBiomeGuard.prepareTickState((ClientLevel) (Object) this, cx, cy, cz, state);
    }

    @Inject(method = {"animateTick", "m_104784_"}, at = @At("RETURN"))
    private void awake$endAnimateTick(int cx, int cy, int cz, CallbackInfo ci) {
        AnimateTickBiomeGuard.TickState state = this.awake$biomeGuardState;
        if (state != null) {
            state.clearActive();
        }
    }

    @Redirect(method = "doAnimateTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"),
            require = 0)
    private Holder<Biome> awake$skipBiomeLookupNamed(ClientLevel level, BlockPos pos) {
        Holder<Biome> skip = AnimateTickBiomeGuard.lookupSkipBiome(this.awake$biomeGuardState, pos);
        return skip != null ? skip : level.getBiome(pos);
    }

    @Redirect(method = "m_233612_", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;m_204166_(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"),
            require = 0)
    private Holder<Biome> awake$skipBiomeLookupSrg(ClientLevel level, BlockPos pos) {
        Holder<Biome> skip = AnimateTickBiomeGuard.lookupSkipBiome(this.awake$biomeGuardState, pos);
        return skip != null ? skip : level.getBiome(pos);
    }
}
