// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * Per-tick biome ambient-particle precheck for {@link ClientLevel#animateTick(int, int, int)}.
 * Scans the exact 3D chunk-section envelope covering +/-32 animation reach plus +/-4 Voronoi biome margin,
 * clamped into build height, and verifies {@link Biomes#PLAINS} whenever any chunk in the envelope is unloaded.
 * State is never cached across ticks.
 */
public final class AnimateTickBiomeGuard {
    /** Max doAnimateTick offset is 31; +/-4 covers BiomeManager Voronoi quart rounding in every direction. */
    public static final int SCAN_RADIUS = 36;

    private static final Predicate<Holder<Biome>> HAS_AMBIENT_PARTICLE =
            AnimateTickBiomeGuard::mayHaveParticles;

    static boolean mayHaveParticles(Holder<Biome> holder) {
        if (holder == null || !holder.isBound()) return true;
        Biome biome = holder.value();
        return biome == null || biome.getClass() != Biome.class || biome.getAmbientParticle().isPresent();
    }

    private static final Set<String> VERIFIED_BIOME_MIXINS = Set.of(
            "org.embeddedt.modernfix.common.mixin.perf.remove_biome_temperature_cache.BiomeMixin",
            "net.irisshaders.iris.mixin.MixinBiome",
            "org.figuramc.figura.mixin.BiomeAccessor",
            "me.jellysquid.mods.sodium.mixin.features.world.biome.BiomeMixin",
            "io.github.apace100.apoli.mixin.BiomeMixin"
    );

    private static final Set<String> VERIFIED_BIOME_MANAGER_MIXINS = Set.of(
            "org.embeddedt.modernfix.common.mixin.perf.optimize_surface_rules.BiomeManagerAccessor"
    );

    private static final Set<String> VERIFIED_LEVEL_READER_MIXINS = Set.of(
            "com.supermartijn642.fusion.mixin.LevelReaderMixin"
    );

    private static final Set<String> VERIFIED_ANIMATE_TICK_MIXINS = Set.of(
            "me.jellysquid.mods.sodium.mixin.features.render.world.ClientLevelMixin"
    );

    private static volatile int compatibilityState;
    private static volatile String incompatReason;
    private static final AtomicBoolean LOGGED_INCOMPAT = new AtomicBoolean(false);

    private AnimateTickBiomeGuard() {}

    public record ScanBounds(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ,
                             int clampedMinY, int clampedMaxY) {}

    public interface SectionSource {
        /** Returns section indices/status: null if chunk is unloaded; otherwise true if any section in [minSec..maxSec] has ambient particles. */
        Boolean chunkHasAmbientParticles(int chunkX, int chunkZ, int minSection, int maxSection);
    }

    @FunctionalInterface
    public interface SectionStateSource {
        /** Returns null if chunk is unloaded; otherwise true if that section may contain any biome with ambient particles. */
        Boolean sectionHasAmbientParticles(int chunkX, int chunkZ, int sectionIndex);
    }

    /**
     * Reusable zero-allocation 3D chunk-section occupancy mask for a single {@code animateTick} envelope.
     * Supports exact Voronoi neighborhood queries against flagged sections.
     */
    public static final class SectionMask {
        private int minChunkX;
        private int maxChunkX;
        private int minChunkZ;
        private int maxChunkZ;
        private int widthZ;
        private int minSecIndex;
        private int maxSecIndex;
        private int secCount;
        private int minWorldSec;
        private int maxValidSecIndex;
        private boolean[] flagged = new boolean[256];
        private boolean anyFlagged;

        public void configure(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ,
                              int minSecIndex, int maxSecIndex, int minWorldSec, int maxValidSecIndex) {
            this.minChunkX = minChunkX;
            this.maxChunkX = maxChunkX;
            this.minChunkZ = minChunkZ;
            this.maxChunkZ = maxChunkZ;
            this.widthZ = maxChunkZ - minChunkZ + 1;
            this.minSecIndex = minSecIndex;
            this.maxSecIndex = maxSecIndex;
            this.secCount = maxSecIndex - minSecIndex + 1;
            this.minWorldSec = minWorldSec;
            this.maxValidSecIndex = maxValidSecIndex;
            int widthX = maxChunkX - minChunkX + 1;
            int needed = Math.max(0, widthX * this.widthZ * this.secCount);
            if (this.flagged.length < needed) {
                this.flagged = new boolean[needed];
            } else if (needed > 0) {
                Arrays.fill(this.flagged, 0, needed, false);
            }
            this.anyFlagged = false;
        }

        public void markFlagged(int chunkX, int chunkZ, int secIndex) {
            if (chunkX < minChunkX || chunkX > maxChunkX
                    || chunkZ < minChunkZ || chunkZ > maxChunkZ
                    || secIndex < minSecIndex || secIndex > maxSecIndex) {
                return;
            }
            int idx = ((chunkX - minChunkX) * widthZ + (chunkZ - minChunkZ)) * secCount + (secIndex - minSecIndex);
            flagged[idx] = true;
            anyFlagged = true;
        }

        public boolean hasAnyFlagged() {
            return anyFlagged;
        }

        public boolean isWithinVoronoiBounds(int x, int y, int z) {
            int cMinX = (x - 2) >> 4;
            int cMaxX = (x + 2) >> 4;
            int cMinZ = (z - 2) >> 4;
            int cMaxZ = (z + 2) >> 4;
            if (cMinX < minChunkX || cMaxX > maxChunkX || cMinZ < minChunkZ || cMaxZ > maxChunkZ) {
                return false;
            }
            int sMin = Math.max(0, Math.min(maxValidSecIndex, ((y - 2) >> 4) - minWorldSec));
            int sMax = Math.max(0, Math.min(maxValidSecIndex, ((y + 2) >> 4) - minWorldSec));
            return sMin >= minSecIndex && sMax <= maxSecIndex;
        }

        public boolean isBlockSafeToSkip(int x, int y, int z) {
            int cMinX = (x - 2) >> 4;
            int cMaxX = (x + 2) >> 4;
            int cMinZ = (z - 2) >> 4;
            int cMaxZ = (z + 2) >> 4;
            if (cMinX < minChunkX || cMaxX > maxChunkX || cMinZ < minChunkZ || cMaxZ > maxChunkZ) {
                return false;
            }
            int sMin = Math.max(0, Math.min(maxValidSecIndex, ((y - 2) >> 4) - minWorldSec));
            int sMax = Math.max(0, Math.min(maxValidSecIndex, ((y + 2) >> 4) - minWorldSec));
            if (sMin < minSecIndex || sMax > maxSecIndex) {
                return false;
            }
            if (!anyFlagged) {
                return true;
            }
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                int xBase = (cx - minChunkX) * widthZ;
                for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                    int xzBase = (xBase + (cz - minChunkZ)) * secCount;
                    for (int s = sMin; s <= sMax; s++) {
                        if (flagged[xzBase + (s - minSecIndex)]) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }
    }

    public static final class TickState {
        boolean active;
        boolean allSkip;
        Holder<Biome> plainsHolder;
        final SectionMask mask = new SectionMask();

        public void clearActive() {
            this.active = false;
            this.allSkip = false;
            this.plainsHolder = null;
        }
    }

    public static String incompatReason() {
        return incompatReason;
    }

    public static boolean isCompatible() {
        int state = compatibilityState;
        if (state == 0) {
            state = probeCompatibility() ? 1 : -1;
            compatibilityState = state;
        }
        return state == 1;
    }

    private static boolean probeCompatibility() {
        if (TickGuards.isModLoaded("embeddium") && !TickGuards.modVersionMatches("embeddium", "0.3.31")) {
            return failCompat("embeddium version=" + TickGuards.modVersion("embeddium"));
        }
        if (!TickGuards.foreignHooksAllowed(Biome.class, VERIFIED_BIOME_MIXINS)) {
            return failCompat("Biome foreignHooks=" + StockRenderTypes.foreignHooks(Biome.class));
        }
        if (!TickGuards.methodNotHookedByForeign(Biome.class, Set.of(), "getAmbientParticle", "m_47562_")) {
            return failCompat("Biome.getAmbientParticle foreignHooks=" + StockRenderTypes.foreignHooks(Biome.class));
        }
        if (!TickGuards.foreignHooksAllowed(BiomeManager.class, VERIFIED_BIOME_MANAGER_MIXINS)) {
            return failCompat("BiomeManager foreignHooks=" + StockRenderTypes.foreignHooks(BiomeManager.class));
        }
        if (!TickGuards.foreignHooksAllowed(LevelReader.class, VERIFIED_LEVEL_READER_MIXINS)) {
            return failCompat("LevelReader foreignHooks=" + StockRenderTypes.foreignHooks(LevelReader.class));
        }
        if (!TickGuards.methodNotHookedByForeign(LevelReader.class, Set.of(),
                "getBiome", "m_204166_", "getUncachedNoiseBiome", "m_203675_", "getNoiseBiome", "m_203495_")) {
            return failCompat("LevelReader.getBiome/getNoiseBiome foreignHooks=" + StockRenderTypes.foreignHooks(LevelReader.class));
        }
        if (!TickGuards.methodNotHookedByForeign(ClientLevel.class, Set.of(),
                "getBiome", "m_204166_", "getUncachedNoiseBiome", "m_203675_", "getNoiseBiome", "m_203495_")) {
            return failCompat("ClientLevel.getBiome/getNoiseBiome foreignHooks=" + StockRenderTypes.foreignHooks(ClientLevel.class));
        }
        if (!TickGuards.methodNotHookedByForeign(ClientLevel.class, VERIFIED_ANIMATE_TICK_MIXINS,
                "doAnimateTick", "m_233612_")) {
            return failCompat("ClientLevel.doAnimateTick foreignHooks=" + StockRenderTypes.foreignHooks(ClientLevel.class));
        }
        return true;
    }

    private static boolean failCompat(String reason) {
        incompatReason = reason;
        if (AwakeConfig.INSTANCE.diagnostics && LOGGED_INCOMPAT.compareAndSet(false, true)) {
            AwakeConfig.LOGGER.info("AnimateTickBiomeGuard incompatible: {}", reason);
        }
        return false;
    }

    public static ScanBounds computeBounds(int cx, int cy, int cz, int minBuildHeight, int maxBuildHeight) {
        int topY = Math.max(minBuildHeight, maxBuildHeight - 1);
        int clampedMinY = Math.max(minBuildHeight, Math.min(topY, cy - SCAN_RADIUS));
        int clampedMaxY = Math.max(minBuildHeight, Math.min(topY, cy + SCAN_RADIUS));
        return new ScanBounds(
                (cx - SCAN_RADIUS) >> 4,
                (cx + SCAN_RADIUS) >> 4,
                (cz - SCAN_RADIUS) >> 4,
                (cz + SCAN_RADIUS) >> 4,
                clampedMinY,
                clampedMaxY
        );
    }

    /**
     * Pure decision kernel for unit/fuzz testing.
     * Returns true iff NO biome reachable in the Voronoi envelope (including unloaded chunks -> Biomes.PLAINS) has ambient particles.
     */
    public static boolean canSkipAmbientBiomeLookup(int cx, int cy, int cz, int minBuildHeight, int maxBuildHeight,
                                                    boolean plainsHasAmbientParticle, SectionSource source) {
        if (source == null || maxBuildHeight <= minBuildHeight) return false;
        ScanBounds bounds = computeBounds(cx, cy, cz, minBuildHeight, maxBuildHeight);
        int minSection = (bounds.clampedMinY() >> 4) - (minBuildHeight >> 4);
        int maxSection = (bounds.clampedMaxY() >> 4) - (minBuildHeight >> 4);
        for (int chunkX = bounds.minChunkX(); chunkX <= bounds.maxChunkX(); chunkX++) {
            for (int chunkZ = bounds.minChunkZ(); chunkZ <= bounds.maxChunkZ(); chunkZ++) {
                Boolean chunkHas = source.chunkHasAmbientParticles(chunkX, chunkZ, minSection, maxSection);
                if (chunkHas == null) {
                    if (plainsHasAmbientParticle) return false;
                } else if (chunkHas) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Populates a {@link SectionMask} for unit/fuzz testing without Minecraft registry bootstrap.
     * Unloaded chunks ({@code sectionHasAmbientParticles == null}) fall back to {@code plainsHasAmbientParticle}.
     */
    public static boolean populateSectionMask(SectionMask mask, int cx, int cy, int cz,
                                              int minBuildHeight, int maxBuildHeight,
                                              boolean plainsHasAmbientParticle,
                                              SectionStateSource source) {
        if (mask == null || source == null || maxBuildHeight <= minBuildHeight) return false;
        ScanBounds bounds = computeBounds(cx, cy, cz, minBuildHeight, maxBuildHeight);
        int minWorldSec = minBuildHeight >> 4;
        int maxValidSecIndex = ((maxBuildHeight - 1) >> 4) - minWorldSec;
        int minSec = Math.max(0, (bounds.clampedMinY() >> 4) - minWorldSec);
        int maxSec = Math.min(maxValidSecIndex, (bounds.clampedMaxY() >> 4) - minWorldSec);
        mask.configure(bounds.minChunkX(), bounds.maxChunkX(), bounds.minChunkZ(), bounds.maxChunkZ(),
                minSec, maxSec, minWorldSec, maxValidSecIndex);
        for (int chunkX = bounds.minChunkX(); chunkX <= bounds.maxChunkX(); chunkX++) {
            for (int chunkZ = bounds.minChunkZ(); chunkZ <= bounds.maxChunkZ(); chunkZ++) {
                for (int s = minSec; s <= maxSec; s++) {
                    Boolean has = source.sectionHasAmbientParticles(chunkX, chunkZ, s);
                    if (has == null) {
                        if (plainsHasAmbientParticle) {
                            mask.markFlagged(chunkX, chunkZ, s);
                        }
                    } else if (has) {
                        mask.markFlagged(chunkX, chunkZ, s);
                    }
                }
            }
        }
        return true;
    }

    /**
     * Populates {@code state} once at HEAD of {@link ClientLevel#animateTick(int, int, int)}.
     * Supports both whole-tick skip (when zero sections have ambient particles) and section-granular exact skip
     * (when {@link AwakeConfig#animateTickBiomeMemo} is enabled and some sections are particle-free).
     */
    public static void prepareTickState(ClientLevel level, int cx, int cy, int cz, TickState state) {
        if (state == null) return;
        state.clearActive();
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_BIOME) || !TickGuards.isClientRenderThread(level) || level.getClass() != ClientLevel.class) {
            return;
        }
        if (!isCompatible()) {
            if (RenderStats.ENABLED) RenderStats.biomeGuardIncompat++;
            return;
        }
        int minBuildHeight = level.getMinBuildHeight();
        int maxBuildHeight = level.getMaxBuildHeight();
        if (maxBuildHeight <= minBuildHeight) return;

        Registry<Biome> biomeRegistry = level.registryAccess().registry(Registries.BIOME).orElse(null);
        if (biomeRegistry == null) return;
        Optional<Holder.Reference<Biome>> plainsOpt = biomeRegistry.getHolder(Biomes.PLAINS);
        if (plainsOpt.isEmpty()) return;
        Holder.Reference<Biome> plainsHolder = plainsOpt.get();
        if (mayHaveParticles(plainsHolder)) {
            // Also guarantees our dummy skip-return holder has Optional.empty() ambient particles.
            return;
        }

        ScanBounds bounds = computeBounds(cx, cy, cz, minBuildHeight, maxBuildHeight);
        int minWorldSec = minBuildHeight >> 4;
        int maxValidSecIndex = ((maxBuildHeight - 1) >> 4) - minWorldSec;
        int minSection = Math.max(0, level.getSectionIndex(bounds.clampedMinY()));
        int maxSection = Math.min(maxValidSecIndex, level.getSectionIndex(bounds.clampedMaxY()));
        ClientChunkCache chunkSource = level.getChunkSource();

        boolean sectionMemo = AwakeConfig.INSTANCE.animateTickBiomeMemo;
        state.mask.configure(bounds.minChunkX(), bounds.maxChunkX(), bounds.minChunkZ(), bounds.maxChunkZ(),
                minSection, maxSection, minWorldSec, maxValidSecIndex);

        for (int chunkX = bounds.minChunkX(); chunkX <= bounds.maxChunkX(); chunkX++) {
            for (int chunkZ = bounds.minChunkZ(); chunkZ <= bounds.maxChunkZ(); chunkZ++) {
                LevelChunk chunk = chunkSource.getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    // Unloaded chunks fall back to Biomes.PLAINS, already verified particle-free above.
                    continue;
                }
                LevelChunkSection[] sections = chunk.getSections();
                int sMin = Math.max(0, minSection);
                int sMax = Math.min(sections.length - 1, maxSection);
                for (int s = sMin; s <= sMax; s++) {
                    LevelChunkSection section = sections[s];
                    if (section == null || section.getBiomes().maybeHas(HAS_AMBIENT_PARTICLE)) {
                        if (!sectionMemo) {
                            if (RenderStats.ENABLED) RenderStats.biomeGuardFallthrough++;
                            return;
                        }
                        state.mask.markFlagged(chunkX, chunkZ, s);
                    }
                }
            }
        }

        state.plainsHolder = plainsHolder;
        state.allSkip = !state.mask.hasAnyFlagged();
        state.active = true;
        if (RenderStats.ENABLED) {
            if (state.allSkip) {
                RenderStats.biomeGuardSkipped++;
            } else {
                RenderStats.biomeGuardFallthrough++;
            }
        }
    }

    public static Holder<Biome> lookupSkipBiome(TickState state, BlockPos pos) {
        if (state == null || !state.active || pos == null) return null;
        if (state.allSkip) {
            return state.mask.isWithinVoronoiBounds(pos.getX(), pos.getY(), pos.getZ()) ? state.plainsHolder : null;
        }
        if (state.mask.isBlockSafeToSkip(pos.getX(), pos.getY(), pos.getZ())) {
            if (RenderStats.ENABLED) RenderStats.biomeGuardSectionSkipped++;
            return state.plainsHolder;
        }
        return null;
    }

    /**
     * Runs once at HEAD of {@link ClientLevel#animateTick(int, int, int)}.
     * Returns a dummy particle-free {@link Holder} (Biomes.PLAINS) if every reachable biome has no ambient particle,
     * or {@code null} to execute the normal per-sample biome lookup.
     */
    public static Holder<Biome> beginAnimateTick(ClientLevel level, int cx, int cy, int cz) {
        if (!AwakeConfig.diagnosticEnabled(AwakeConfig.TICK_BIOME) || !TickGuards.isClientRenderThread(level) || level.getClass() != ClientLevel.class) {
            return null;
        }
        if (!isCompatible()) {
            if (RenderStats.ENABLED) RenderStats.biomeGuardIncompat++;
            return null;
        }
        int minBuildHeight = level.getMinBuildHeight();
        int maxBuildHeight = level.getMaxBuildHeight();
        if (maxBuildHeight <= minBuildHeight) return null;

        Registry<Biome> biomeRegistry = level.registryAccess().registry(Registries.BIOME).orElse(null);
        if (biomeRegistry == null) return null;
        Optional<Holder.Reference<Biome>> plainsOpt = biomeRegistry.getHolder(Biomes.PLAINS);
        if (plainsOpt.isEmpty()) return null;
        Holder.Reference<Biome> plainsHolder = plainsOpt.get();
        if (mayHaveParticles(plainsHolder)) {
            // Also guarantees our dummy skip-return holder has Optional.empty() ambient particles.
            return null;
        }

        ScanBounds bounds = computeBounds(cx, cy, cz, minBuildHeight, maxBuildHeight);
        int minSection = level.getSectionIndex(bounds.clampedMinY());
        int maxSection = level.getSectionIndex(bounds.clampedMaxY());
        ClientChunkCache chunkSource = level.getChunkSource();

        for (int chunkX = bounds.minChunkX(); chunkX <= bounds.maxChunkX(); chunkX++) {
            for (int chunkZ = bounds.minChunkZ(); chunkZ <= bounds.maxChunkZ(); chunkZ++) {
                LevelChunk chunk = chunkSource.getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    // Unloaded chunks fall back to Biomes.PLAINS, already verified particle-free above.
                    continue;
                }
                LevelChunkSection[] sections = chunk.getSections();
                int sMin = Math.max(0, minSection);
                int sMax = Math.min(sections.length - 1, maxSection);
                for (int s = sMin; s <= sMax; s++) {
                    LevelChunkSection section = sections[s];
                    if (section == null || section.getBiomes().maybeHas(HAS_AMBIENT_PARTICLE)) {
                        return null;
                    }
                }
            }
        }
        return plainsHolder;
    }

    static void resetForTest() {
        compatibilityState = 0;
        incompatReason = null;
        LOGGED_INCOMPAT.set(false);
    }
}
