// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig.Profile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdaptiveBudgetTest {
    @Test
    void rendererTierRequiresSustainedPressureAndWidensTheRadiusWhenRecovering() {
        AdaptiveBudget budget = new AdaptiveBudget(Profile.MAXIMUM_PERFORMANCE, 16.67);
        assertEquals(0, budget.distantMobDistance());
        for (int i = 0; i < 15; i++) budget.observe(22, 80, false);
        assertEquals(0, budget.distantMobDistance());
        budget.observe(22, 80, false);
        assertEquals(48, budget.distantMobDistance());
        for (int i = 0; i < 120; i++) budget.observe(16, 32, false);
        assertEquals(64, budget.distantMobDistance());
        for (int i = 0; i < 120; i++) budget.observe(8, 2, false);
        assertEquals(0, budget.distantMobDistance());
        AdaptiveBudget normal = new AdaptiveBudget(Profile.AUTO, 16.67);
        for (int i = 0; i < 80; i++) normal.observe(33, 200, true);
        assertEquals(0, normal.distantMobDistance());
    }

    @Test
    void maximumNeedsFivePredictedFramesForOptInRetention() {
        AdaptiveBudget budget = new AdaptiveBudget(Profile.MAXIMUM_PERFORMANCE, 16.67);
        for (int i = 0; i < 90; i++) budget.observe(30, 80, false);
        assertTrue(budget.hasRoomForGeometryReuse(3));
        assertTrue(budget.hasRoomForGeometryReuse(4));
        assertFalse(budget.canInterpolate());
        for (int i = 0; i < 90; i++) budget.observe(42, 80, false);
        assertFalse(budget.hasRoomForGeometryReuse(4));
        for (int i = 0; i < 90; i++) budget.observe(16, 80, false);
        assertTrue(budget.hasRoomForGeometryReuse(3));
        assertTrue(budget.hasRoomForGeometryReuse(2));
        for (int i = 0; i < 90; i++) budget.observe(85, 80, false);
        assertFalse(budget.hasRoomForGeometryReuse(4));
        budget.observe(1000, 80, false);
        assertFalse(budget.hasRoomForGeometryReuse(4));
    }

    @Test
    void autoNeedsSustainedSlowCrowdsAndRecoversWithHysteresis() {
        AdaptiveBudget budget = new AdaptiveBudget(Profile.AUTO, 16.67);
        for (int i = 0; i < 100; i++) budget.observe(30, 2, false);
        assertEquals(0, budget.maxAgeTicks());
        budget.observe(30, 80, false);
        assertEquals(0, budget.maxAgeTicks());
        for (int i = 0; i < 40; i++) budget.observe(30, 80, false);
        assertEquals(2, budget.maxAgeTicks());
        budget.observe(10, 80, false);
        assertEquals(2, budget.maxAgeTicks());
        for (int i = 0; i < 150; i++) budget.observe(10, 80, false);
        assertEquals(0, budget.maxAgeTicks());
    }

    @Test
    void lowEndRetainsDistantGeometryAndBudgetsTrimsOnlyUnderSustainedPressure() {
        AdaptiveBudget low = new AdaptiveBudget(Profile.LOW_END, 16.67);
        for (int i = 0; i < 15; i++) low.observe(30, 80, true);
        assertEquals(2, low.maxAgeTicks());
        low.observe(30, 80, true);
        assertEquals(3, low.maxAgeTicks());
        assertTrue(low.hasRoomForGeometryReuse(3));
        for (int i = 0; i < 90; i++) low.observe(24, 80, true);
        assertTrue(low.hasRoomForGeometryReuse(3));
        for (int i = 0; i < 100; i++) low.observe(9, 80, true);
        assertEquals(2, low.maxAgeTicks());
        assertTrue(low.hasRoomForGeometryReuse(2));
        low.observe(1000, 80, true);
        assertFalse(low.hasRoomForGeometryReuse(2));
    }

    @Test
    void lowEndStaysAtTwoTicksAtFiftyFpsEvenInALargeCrowd() {
        AdaptiveBudget low = new AdaptiveBudget(Profile.LOW_END, 16.67);
        AdaptiveBudget high = new AdaptiveBudget(Profile.HIGH, 16.67);
        for (int i = 0; i < 30; i++) low.observe(20, 20, false);
        assertEquals(2, low.maxAgeTicks());
        for (int i = 0; i < 20; i++) {
            high.observe(40, 80, true);
            low.observe(20, 80, false);
        }
        assertEquals(2, low.maxAgeTicks());
        assertEquals(0, high.maxAgeTicks());
        for (int i = 0; i < 100; i++) low.observe(40, 80, false);
        assertEquals(3, low.maxAgeTicks());
        assertFalse(low.hasRoomForGeometryReuse(3));
    }

    @Test
    void profileBoundsAndLongPause() {
        AdaptiveBudget laptop = new AdaptiveBudget(Profile.AUTO, 16.67);
        for (int i = 0; i < 40; i++) laptop.observe(23, 16, true);
        assertEquals(1, laptop.maxAgeTicks());
        laptop.observe(1500, 80, true);
        assertEquals(0, laptop.maxAgeTicks());
        assertEquals(2, new AdaptiveBudget(Profile.LOW_END, 16.67).maxAgeTicks());
        assertEquals(1, new AdaptiveBudget(Profile.BALANCED, 16.67).maxAgeTicks());
        assertEquals(0, new AdaptiveBudget(Profile.HIGH, 16.67).maxAgeTicks());
        assertEquals(0, new AdaptiveBudget(Profile.ORIGINAL_QUALITY, 16.67).maxAgeTicks());
    }

    @Test
    void maximumRaisesCrowdBudgetAndResetsAfterALongPause() {
        AdaptiveBudget maximum = new AdaptiveBudget(Profile.MAXIMUM_PERFORMANCE, 16.67);
        assertEquals(2, maximum.maxAgeTicks());
        for (int i = 0; i < 18; i++) maximum.observe(17, 80, true);
        assertEquals(4, maximum.maxAgeTicks());
        for (int i = 0; i < 150; i++) maximum.observe(13, 80, true);
        assertEquals(4, maximum.maxAgeTicks());
        for (int i = 0; i < 150; i++) maximum.observe(10, 80, true);
        assertEquals(3, maximum.maxAgeTicks());
        maximum.observe(500, 80, true);
        assertEquals(2, maximum.maxAgeTicks());
        for (int i = 0; i < 60; i++) maximum.observe(7, 80, false);
        assertEquals(3, maximum.maxAgeTicks());
    }
}
