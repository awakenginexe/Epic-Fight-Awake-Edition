// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.client.BackendSelector.Backend;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendSelectorTest {
    private static final long MS = 1_000_000L;
    private static final int SETTLED = BackendSelector.STEADY_FRAMES + 400;

    /** Drives the selector with a synthetic frame time per backend plus noise. Returns frames spent per backend. */
    private static final class Rig {
        final BackendSelector selector;
        final Random noise = new Random(7);
        final int[] frames = new int[2];
        double cpuMs, computeMs, jitter = 0.03, drift;
        int draws = 80;
        boolean eligible = true;
        int frame;

        Rig(Backend prior, boolean calibrate, double margin, double cpuMs, double computeMs) {
            Backend alternative = prior == Backend.CPU ? Backend.COMPUTE : Backend.CPU;
            selector = new BackendSelector(prior, calibrate ? alternative : prior, margin);
            this.cpuMs = cpuMs;
            this.computeMs = computeMs;
        }

        String run(int count) {
            String last = null;
            for (int i = 0; i < count; i++) {
                Backend used = selector.current();
                frames[used.ordinal()]++;
                double base = used == Backend.CPU ? cpuMs : computeMs;
                double ms = base * (1 + drift * frame++) * (1 + jitter * (noise.nextDouble() * 2 - 1));
                String message = selector.onFrame((long) (ms * MS), draws, eligible);
                if (message != null) last = message;
            }
            return last;
        }
    }

    @Test
    void fixedCpuDoesNotNeedWorkloadClassification() {
        assertFalse(new BackendSelector(Backend.CPU, Backend.CPU, 0).comparesBackends());
        assertTrue(new BackendSelector(Backend.COMPUTE, Backend.CPU, 0.05).comparesBackends());
    }

    @Test
    void adoptsTheFasterAlternativeAndStaysThere() {
        Rig rig = new Rig(Backend.CPU, true, 0.10, 9.6, 6.9);
        assertNotNull(rig.run(SETTLED));
        assertEquals(Backend.COMPUTE, rig.selector.current());
        rig.run(5000);
        assertEquals(Backend.COMPUTE, rig.selector.current());
        assertTrue(rig.frames[Backend.CPU.ordinal()] < BackendSelector.STEADY_FRAMES + 2 * BackendSelector.BLOCK + 20, "CPU frames before and during calibration");
    }

    @Test
    void keepsThePriorWhenTheAlternativeIsSlower() {
        Rig rig = new Rig(Backend.COMPUTE, true, 0.05, 8.0, 11.0);
        assertNotNull(rig.run(SETTLED));
        assertEquals(Backend.CPU, rig.selector.current());
        assertTrue(rig.selector.decision().startsWith("CPU"));
    }

    @Test
    void switchesAwayFromAWeakPriorOnlyPastTheMargin() {
        Rig tie = new Rig(Backend.CPU, true, 0.10, 10.0, 9.5);
        tie.run(SETTLED);
        assertEquals(Backend.CPU, tie.selector.current(), "a 5% gain is inside a 10% margin");
        Rig win = new Rig(Backend.CPU, true, 0.10, 10.0, 8.5);
        win.run(SETTLED);
        assertEquals(Backend.COMPUTE, win.selector.current());
    }

    @Test
    void aSteadyDriftInFrameTimeDoesNotFakeAWin() {
        Rig rig = new Rig(Backend.CPU, true, 0.05, 10.0, 10.0);
        rig.drift = 0.0006;
        rig.run(SETTLED + 500);
        assertEquals(Backend.CPU, rig.selector.current());
    }

    @Test
    void doesNotCalibrateBelowTheWorkloadThreshold() {
        Rig rig = new Rig(Backend.CPU, true, 0.10, 9.6, 6.9);
        rig.draws = BackendSelector.MIN_DRAWS - 1;
        assertNull(rig.run(2000));
        assertEquals(Backend.CPU, rig.selector.current());
        assertEquals(0, rig.frames[Backend.COMPUTE.ordinal()]);
    }

    @Test
    void aFixedSelectorNeverMoves() {
        Rig rig = new Rig(Backend.COMPUTE, false, 0, 4.0, 12.0);
        assertNull(rig.run(3000));
        assertEquals(Backend.COMPUTE, rig.selector.current());
    }

    @Test
    void leavingTheWorldAbandonsTheCalibrationAndRestoresThePrior() {
        Rig rig = new Rig(Backend.CPU, true, 0.10, 9.6, 6.9);
        rig.run(BackendSelector.STEADY_FRAMES + BackendSelector.BLOCK + BackendSelector.SKIP + 5);
        assertTrue(rig.selector.calibrating());
        assertEquals(Backend.COMPUTE, rig.selector.current());
        rig.eligible = false;
        String message = rig.run(1);
        assertNotNull(message);
        assertFalse(rig.selector.calibrating());
        assertEquals(Backend.CPU, rig.selector.current());
        rig.eligible = true;
        rig.run(2000);
        assertEquals(Backend.COMPUTE, rig.selector.current(), "tries again after the short cool-down");
    }

    @Test
    void aLoadingHitchAbandonsTheBlock() {
        BackendSelector selector = new BackendSelector(Backend.CPU, Backend.COMPUTE, 0.10);
        for (int i = 0; i < BackendSelector.STEADY_FRAMES + 20; i++) selector.onFrame(9 * MS, 80, true);
        assertTrue(selector.calibrating());
        assertNotNull(selector.onFrame(400 * MS, 80, true));
        assertFalse(selector.calibrating());
    }

    @Test
    void remeasuresOnlyAfterTheCooldownAndALargeWorkloadChange() {
        Rig rig = new Rig(Backend.CPU, true, 0.10, 9.6, 6.9);
        rig.run(SETTLED);
        assertEquals(Backend.COMPUTE, rig.selector.current());
        // Workload doubles, but the cool-down has not elapsed, so nothing happens.
        rig.draws = 200;
        rig.run(1000);
        assertFalse(rig.selector.calibrating());
        // After the cool-down the doubled load triggers one new calibration, which now finds the CPU faster.
        rig.cpuMs = 5.0;
        rig.run(BackendSelector.COOLDOWN_FRAMES);
        rig.run(SETTLED);
        assertEquals(Backend.CPU, rig.selector.current());
    }

    @Test
    void calibrationCostIsBounded() {
        Rig rig = new Rig(Backend.COMPUTE, true, 0.05, 20.0, 8.0);
        rig.run(SETTLED + 1000);
        assertTrue(rig.frames[Backend.CPU.ordinal()] <= 2 * BackendSelector.BLOCK, "frames on the slow alternative");
    }

    @Test
    void calibratesTheEligibleFeedbackBackendWithoutSamplingCompute() {
        BackendSelector selector = new BackendSelector(Backend.CPU, Backend.TRANSFORM_FEEDBACK, 0.10);
        for (int i = 0; i < SETTLED; i++) {
            Backend backend = selector.current();
            assertTrue(backend == Backend.CPU || backend == Backend.TRANSFORM_FEEDBACK);
            selector.onFrame((backend == Backend.CPU ? 11 : 8) * MS, 80, true);
        }
        assertEquals(Backend.TRANSFORM_FEEDBACK, selector.current());
    }
}
