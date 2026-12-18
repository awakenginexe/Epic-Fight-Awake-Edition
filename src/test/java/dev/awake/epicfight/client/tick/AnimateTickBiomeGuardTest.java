// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AnimateTickBiomeGuardTest {
    @Test
    void unknownBiomeCannotProveParticleAbsence() {
        assertTrue(AnimateTickBiomeGuard.mayHaveParticles(null));
        var state = new AnimateTickBiomeGuard.TickState();
        state.active = state.allSkip = true;
        state.clearActive();
        assertFalse(state.active);
        assertFalse(state.allSkip);
        assertNull(state.plainsHolder);
    }

    @Test
    void voronoiEnvelopeCoversEveryReachableQuartAcross500RandomPositions() {
        Random rng = new Random(0xA1B2C3D4L);
        int minBuildHeight = -64;
        int maxBuildHeight = 320;
        int minSecIdx = minBuildHeight >> 4;
        int maxSecIdx = (maxBuildHeight >> 4) - 1;

        for (int trial = 0; trial < 500; trial++) {
            int cx = rng.nextInt(2000) - 1000;
            int cy = rng.nextInt(500) - 120; // Includes below-void and above-sky positions.
            int cz = rng.nextInt(2000) - 1000;

            AnimateTickBiomeGuard.ScanBounds bounds = AnimateTickBiomeGuard.computeBounds(cx, cy, cz, minBuildHeight, maxBuildHeight);
            int scanMinSec = (bounds.clampedMinY() >> 4) - minSecIdx;
            int scanMaxSec = (bounds.clampedMaxY() >> 4) - minSecIdx;
            assertTrue(scanMinSec <= scanMaxSec);

            // Sample 100 random animateTick offsets (radius 32 => offset in [-31..+31]) and check all 8 Voronoi corners.
            for (int sample = 0; sample < 100; sample++) {
                int px = cx + rng.nextInt(32) - rng.nextInt(32);
                int py = cy + rng.nextInt(32) - rng.nextInt(32);
                int pz = cz + rng.nextInt(32) - rng.nextInt(32);

                int qxBase = (px - 2) >> 2;
                int qyBase = (py - 2) >> 2;
                int qzBase = (pz - 2) >> 2;

                for (int dx = 0; dx <= 1; dx++) {
                    for (int dy = 0; dy <= 1; dy++) {
                        for (int dz = 0; dz <= 1; dz++) {
                            int qx = qxBase + dx;
                            int qy = qyBase + dy;
                            int qz = qzBase + dz;

                            int chunkX = qx >> 2; // 4 quarts per chunk
                            int chunkZ = qz >> 2;
                            // LevelChunk.getNoiseBiome clamps quart Y into [minSecIdx*4, maxSecIdx*4 + 3].
                            int clampedQy = Math.max(minSecIdx * 4, Math.min(maxSecIdx * 4 + 3, qy));
                            int sectionIdx = (clampedQy >> 2) - minSecIdx;

                            assertTrue(chunkX >= bounds.minChunkX() && chunkX <= bounds.maxChunkX(),
                                    "ChunkX out of bounds for cx=" + cx + " px=" + px + " qx=" + qx);
                            assertTrue(chunkZ >= bounds.minChunkZ() && chunkZ <= bounds.maxChunkZ(),
                                    "ChunkZ out of bounds for cz=" + cz + " pz=" + pz + " qz=" + qz);
                            assertTrue(sectionIdx >= scanMinSec && sectionIdx <= scanMaxSec,
                                    "Section out of bounds for cy=" + cy + " py=" + py + " sec=" + sectionIdx);
                        }
                    }
                }
            }
        }
    }

    @Test
    void yClampHandlesMinMaxVoidAndSkyExtremes() {
        AnimateTickBiomeGuard.ScanBounds belowVoid = AnimateTickBiomeGuard.computeBounds(0, -400, 0, -64, 320);
        assertEquals(-64, belowVoid.clampedMinY());
        assertEquals(-64, belowVoid.clampedMaxY());

        AnimateTickBiomeGuard.ScanBounds aboveSky = AnimateTickBiomeGuard.computeBounds(0, 800, 0, -64, 320);
        assertEquals(319, aboveSky.clampedMinY());
        assertEquals(319, aboveSky.clampedMaxY());

        AnimateTickBiomeGuard.ScanBounds midWorld = AnimateTickBiomeGuard.computeBounds(16, 64, -16, -64, 320);
        assertEquals(28, midWorld.clampedMinY());
        assertEquals(100, midWorld.clampedMaxY());
    }

    @Test
    void unloadedChunkChecksPlainsAmbientParticleAndNeverCachesAcrossTicks() {
        Map<Long, Boolean> loadedChunks = new HashMap<>();
        AnimateTickBiomeGuard.SectionSource source = (cx, cz, minSec, maxSec) -> {
            long key = (((long) cx) << 32) ^ (cz & 0xffffffffL);
            return loadedChunks.get(key); // null => unloaded
        };

        // All chunks unloaded, PLAINS has no ambient particle -> skip allowed.
        assertTrue(AnimateTickBiomeGuard.canSkipAmbientBiomeLookup(0, 64, 0, -64, 320, false, source));

        // Same position, PLAINS has ambient particle (datapack) -> skip MUST be refused!
        assertFalse(AnimateTickBiomeGuard.canSkipAmbientBiomeLookup(0, 64, 0, -64, 320, true, source));

        // Load clean chunks in the whole envelope; PLAINS has ambient particle, but 0 unloaded chunks -> skip allowed!
        AnimateTickBiomeGuard.ScanBounds b = AnimateTickBiomeGuard.computeBounds(0, 64, 0, -64, 320);
        for (int cx = b.minChunkX(); cx <= b.maxChunkX(); cx++) {
            for (int cz = b.minChunkZ(); cz <= b.maxChunkZ(); cz++) {
                loadedChunks.put((((long) cx) << 32) ^ (cz & 0xffffffffL), Boolean.FALSE);
            }
        }
        assertTrue(AnimateTickBiomeGuard.canSkipAmbientBiomeLookup(0, 64, 0, -64, 320, true, source));

        // Next tick: single edge chunk at Voronoi boundary gains an ambient-particle biome -> immediately refuses skip!
        long edgeKey = (((long) b.maxChunkX()) << 32) ^ (b.minChunkZ() & 0xffffffffL);
        loadedChunks.put(edgeKey, Boolean.TRUE);
        assertFalse(AnimateTickBiomeGuard.canSkipAmbientBiomeLookup(0, 64, 0, -64, 320, false, source));

        // Next tick: reverts to clean -> immediately skips again (no stale cross-tick cache).
        loadedChunks.put(edgeKey, Boolean.FALSE);
        assertTrue(AnimateTickBiomeGuard.canSkipAmbientBiomeLookup(0, 64, 0, -64, 320, false, source));
    }

    @Test
    void sectionMaskExactSkipMatchesVoronoiGroundTruthAcrossBoundariesAndNegativeCoords() {
        Random rng = new Random(0x5EC710AL);
        int minBuildHeight = -64;
        int maxBuildHeight = 320;
        int minWorldSec = minBuildHeight >> 4;
        int maxValidSec = ((maxBuildHeight - 1) >> 4) - minWorldSec;

        AnimateTickBiomeGuard.SectionMask mask = new AnimateTickBiomeGuard.SectionMask();
        int[] interestingCentersY = {-100, -64, -48, 0, 16, 64, 319, 400};

        for (int trial = 0; trial < 300; trial++) {
            int cx = (trial % 3 == 0) ? rng.nextInt(40) - 20 : rng.nextInt(4000) - 2000;
            int cy = (trial < interestingCentersY.length)
                    ? interestingCentersY[trial]
                    : rng.nextInt(520) - 120;
            int cz = (trial % 3 == 0) ? rng.nextInt(40) - 20 : rng.nextInt(4000) - 2000;

            boolean plainsHasParticle = (trial % 7 == 0);
            long seed = rng.nextLong();
            int mode = trial % 4; // 0: all clean, 1: sparse sections, 2: boundary section, 3: mixed unloaded

            AnimateTickBiomeGuard.SectionStateSource source = (chunkX, chunkZ, sec) -> {
                if (mode == 0) return Boolean.FALSE;
                long h = (chunkX * 341873128712L) ^ (chunkZ * 132897987541L) ^ (sec * 0x9E3779B97F4A7C15L) ^ seed;
                if (mode == 3 && (h & 7L) == 0L) return null; // unloaded chunk
                if (mode == 2) {
                    // Only flag section at boundary of center chunk/section.
                    return chunkX == (cx >> 4) && chunkZ == (cz >> 4) && sec == Math.max(0, Math.min(maxValidSec, (cy >> 4) - minWorldSec));
                }
                return (h & 15L) == 0L;
            };

            assertTrue(AnimateTickBiomeGuard.populateSectionMask(
                    mask, cx, cy, cz, minBuildHeight, maxBuildHeight, plainsHasParticle, source));

            if (mode == 0) {
                assertFalse(mask.hasAnyFlagged(), "Clean world must yield all-skip mask");
            }

            // Verify 120 random animateTick samples + exact boundary samples around cx, cy, cz.
            for (int s = 0; s < 120; s++) {
                int px;
                int py;
                int pz;
                if (s < 16) {
                    // Explicitly probe section/chunk boundaries (y = -49,-48,-47,-46, 15,16,17, x = -1,0,15,16).
                    px = ((cx >> 4) << 4) + (s % 4) - 1;
                    py = Math.max(minBuildHeight - 10, Math.min(maxBuildHeight + 10, ((cy >> 4) << 4) + (s % 4) - 2));
                    pz = ((cz >> 4) << 4) + (s % 4) - 1;
                } else {
                    px = cx + rng.nextInt(32) - rng.nextInt(32);
                    py = cy + rng.nextInt(32) - rng.nextInt(32);
                    pz = cz + rng.nextInt(32) - rng.nextInt(32);
                }

                // Ground-truth: check all 8 BiomeManager Voronoi corners (px +/- 2, py +/- 2, pz +/- 2).
                boolean groundTruthAnyParticle = false;
                int qxBase = (px - 2) >> 2;
                int qyBase = (py - 2) >> 2;
                int qzBase = (pz - 2) >> 2;
                for (int dx = 0; dx <= 1 && !groundTruthAnyParticle; dx++) {
                    for (int dy = 0; dy <= 1 && !groundTruthAnyParticle; dy++) {
                        for (int dz = 0; dz <= 1 && !groundTruthAnyParticle; dz++) {
                            int qx = qxBase + dx;
                            int qy = qyBase + dy;
                            int qz = qzBase + dz;
                            int chunkX = qx >> 2;
                            int chunkZ = qz >> 2;
                            int clampedQy = Math.max(minWorldSec * 4, Math.min((minWorldSec + maxValidSec) * 4 + 3, qy));
                            int secIdx = (clampedQy >> 2) - minWorldSec;
                            Boolean has = source.sectionHasAmbientParticles(chunkX, chunkZ, secIdx);
                            if (has == null ? plainsHasParticle : has) {
                                groundTruthAnyParticle = true;
                            }
                        }
                    }
                }

                boolean safeToSkip = mask.isBlockSafeToSkip(px, py, pz);
                assertEquals(!groundTruthAnyParticle, safeToSkip,
                        "Mismatch at trial=" + trial + " center=(" + cx + "," + cy + "," + cz + ") pos=(" + px + "," + py + "," + pz + ")");
                assertTrue(mask.isWithinVoronoiBounds(px, py, pz));
            }

            // Out-of-bounds block must never be skipped!
            assertFalse(mask.isBlockSafeToSkip(cx + 100, cy, cz));
            assertFalse(mask.isWithinVoronoiBounds(cx + 100, cy, cz));
        }

        // Verify reusing the same SectionMask clears all flags when the next tick is clean.
        assertTrue(AnimateTickBiomeGuard.populateSectionMask(
                mask, 0, 64, 0, minBuildHeight, maxBuildHeight, false, (x, z, s) -> x == 0 && z == 0 && s == 8));
        assertTrue(mask.hasAnyFlagged());
        assertFalse(mask.isBlockSafeToSkip(4, 64, 4));  // sec 8 -> hit
        assertTrue(mask.isBlockSafeToSkip(4, 96, 4));   // sec 10 -> section-skip!

        assertTrue(AnimateTickBiomeGuard.populateSectionMask(
                mask, 0, 64, 0, minBuildHeight, maxBuildHeight, false, (x, z, s) -> false));
        assertFalse(mask.hasAnyFlagged());
        assertTrue(mask.isBlockSafeToSkip(4, 64, 4));   // stale flag cleared -> all-skip!
    }

    @Test
    void verifiedBiomeMixinsIncludeSagiEmbeddiumAndApoliHooks() throws Exception {
        var field = AnimateTickBiomeGuard.class.getDeclaredField("VERIFIED_BIOME_MIXINS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var allowed = (java.util.Set<String>) field.get(null);
        assertTrue(allowed.contains("me.jellysquid.mods.sodium.mixin.features.world.biome.BiomeMixin"));
        assertTrue(allowed.contains("io.github.apace100.apoli.mixin.BiomeMixin"));
    }
}
