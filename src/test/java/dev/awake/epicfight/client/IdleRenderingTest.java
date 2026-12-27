// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdleRenderingTest {
    @Test
    void retentionNeedsFiveDrawsAndACompleteUninterruptedWindow() {
        assertFalse(IdleRendering.retainAfter(4, 3, 3));
        assertFalse(IdleRendering.retainAfter(8, 2, 3));
        assertFalse(IdleRendering.retainAfter(8, 6, 3));
        assertTrue(IdleRendering.retainAfter(5, 3, 3));
    }

    @Test
    void staggersPoseRefreshAcrossIndividuals() {
        assertTrue(IdleRendering.sameSamplingWindow(10, 11, 2, 0));
        assertFalse(IdleRendering.sameSamplingWindow(10, 11, 2, 1));
        assertTrue(IdleRendering.sameSamplingWindow(10, 11, 4, 0));
        assertFalse(IdleRendering.sameSamplingWindow(10, 11, 4, 1));
        assertTrue(IdleRendering.sameSamplingWindow(11, 12, 4, 3));
    }

    @Test
    void invalidatesOnPlaybackResetOrExpiry() {
        assertTrue(IdleRendering.reuseWithin(30, 30, 1, 0.25F, 0.25F));
        assertTrue(IdleRendering.reuseWithin(31, 30, 2, 0.30F, 0.25F));
        assertFalse(IdleRendering.reuseWithin(31, 30, 1, 0.30F, 0.25F));
        assertFalse(IdleRendering.reuseWithin(32, 30, 2, 0.35F, 0.25F));
        assertFalse(IdleRendering.reuseWithin(31, 30, 2, 0.01F, 0.25F));
        assertFalse(IdleRendering.reuseWithin(29, 30, 2, 0.35F, 0.25F));
    }

    @Test
    void poseAndDistantMobGuardsUseForeignHooksAndScreenAllShaderRenderers() {
        assertNull(IdleRendering.foreignPoseHook(Set.of()));
        assertNull(IdleRendering.foreignPoseHook(Set.of("yesman.epicfight.mixin.client.MixinLivingEntityRenderer")));
        assertEquals("com.example.ForeignPoseMixin", IdleRendering.foreignPoseHook(Set.of("com.example.ForeignPoseMixin")));
        assertEquals("unknown", IdleRendering.foreignPoseHook(Set.of("unknown")));

        assertNull(DistantMobCompatibility.foreignHookReason(Set.of("yesman.epicfight.mixin.client.MixinEntityRenderer")));
        assertEquals("renderer mixin unknown", DistantMobCompatibility.foreignHookReason(Set.of("unknown")));

        assertFalse(DistantMobCompatibility.hasUnvalidatedRenderer(id -> false, false));
        assertTrue(DistantMobCompatibility.hasUnvalidatedRenderer(id -> id.equals("oculus"), false));
        assertTrue(DistantMobCompatibility.hasUnvalidatedRenderer(id -> id.equals("iris"), false));
        assertTrue(DistantMobCompatibility.hasUnvalidatedRenderer(id -> id.equals("vulkanmod"), false));
        assertTrue(DistantMobCompatibility.hasUnvalidatedRenderer(id -> id.equals("optifine"), false));
        assertTrue(DistantMobCompatibility.hasUnvalidatedRenderer(id -> false, true));
    }

    @Test
    void invalidatesIdleReuseOnMirrorModeChangeOrHandSwitch() {
        assertTrue(IdleRendering.sameMirrorState(false, false));
        assertTrue(IdleRendering.sameMirrorState(true, true));
        assertFalse(IdleRendering.sameMirrorState(false, true));
        assertFalse(IdleRendering.sameMirrorState(true, false));

        assertTrue(IdleRendering.eligibleAnimatorState(false));
        assertFalse(IdleRendering.eligibleAnimatorState(true));
    }
}
