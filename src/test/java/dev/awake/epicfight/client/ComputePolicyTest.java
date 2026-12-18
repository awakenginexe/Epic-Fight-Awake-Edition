// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig.ComputeSkinning;
import dev.awake.epicfight.AwakeConfig.Profile;
import dev.awake.epicfight.AwakeConfig.TransformFeedbackSkinning;
import dev.awake.epicfight.client.BackendSelector.Backend;
import dev.awake.epicfight.client.ComputePolicy.GpuClass;
import org.junit.jupiter.api.Test;

import static dev.awake.epicfight.client.ComputePolicy.GpuClass.DISCRETE;
import static dev.awake.epicfight.client.ComputePolicy.GpuClass.INTEGRATED;
import static dev.awake.epicfight.client.ComputePolicy.GpuClass.SOFTWARE;
import static dev.awake.epicfight.client.ComputePolicy.GpuClass.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComputePolicyTest {
    private static ComputePolicy.Plan decide(ComputeSkinning mode, Profile profile, boolean capable, boolean iris, GpuClass gpu) {
        return ComputePolicy.decide(mode, TransformFeedbackSkinning.OFF, profile, capable, false, iris, gpu);
    }
    private static void gpu(GpuClass expected, String vendor, String renderer) {
        assertEquals(expected, ComputePolicy.classify(vendor, renderer), vendor + " / " + renderer);
    }

    @Test
    void classifiesRealDriverStrings() {
        gpu(DISCRETE, "NVIDIA Corporation", "NVIDIA GeForce RTX 4070/PCIe/SSE2");
        gpu(DISCRETE, "NVIDIA Corporation", "NVIDIA GeForce GTX 1650 with Max-Q Design/PCIe/SSE2");
        gpu(DISCRETE, "NVIDIA Corporation", "NVIDIA GeForce MX450/PCIe/SSE2");
        gpu(INTEGRATED, "NVIDIA Corporation", "NVIDIA Tegra X1 (nvgpu)/integrated");

        gpu(DISCRETE, "ATI Technologies Inc.", "AMD Radeon RX 6700 XT");
        gpu(DISCRETE, "ATI Technologies Inc.", "AMD Radeon RX 580 Series");
        gpu(DISCRETE, "ATI Technologies Inc.", "AMD Radeon RX 7600M XT");
        gpu(DISCRETE, "AMD", "AMD Radeon RX 6800 (radeonsi, navi21, LLVM 15.0.7, DRM 3.49, 6.2.0)");
        gpu(INTEGRATED, "ATI Technologies Inc.", "AMD Radeon(TM) Graphics");
        gpu(INTEGRATED, "ATI Technologies Inc.", "AMD Radeon(TM) Vega 8 Graphics");
        gpu(INTEGRATED, "ATI Technologies Inc.", "Radeon(TM) RX Vega 11 Graphics");
        gpu(INTEGRATED, "ATI Technologies Inc.", "AMD Radeon 780M Graphics");
        gpu(INTEGRATED, "AMD", "AMD Radeon Graphics (radeonsi, renoir, LLVM 15.0.7, DRM 3.49, 6.2.0)");

        gpu(INTEGRATED, "Intel", "Intel(R) UHD Graphics 620");
        gpu(INTEGRATED, "Intel", "Intel(R) Iris(R) Xe Graphics");
        gpu(INTEGRATED, "Intel", "Intel(R) Arc(TM) Graphics");
        gpu(INTEGRATED, "Intel", "Intel(R) Arc(TM) 140V GPU (16GB)");
        gpu(INTEGRATED, "Intel", "Mesa Intel(R) UHD Graphics 620 (CML GT2)");
        gpu(DISCRETE, "Intel", "Intel(R) Arc(TM) A770 Graphics");
        gpu(DISCRETE, "Intel", "Intel(R) Arc(TM) B580 Graphics");

        gpu(SOFTWARE, "Mesa", "llvmpipe (LLVM 15.0.7, 256 bits)");
        gpu(SOFTWARE, "Microsoft Corporation", "GDI Generic");
        gpu(UNKNOWN, "Microsoft Corporation", "D3D12 (NVIDIA GeForce RTX 4070)");
        gpu(UNKNOWN, "Apple", "Apple M1");
        gpu(UNKNOWN, null, null);
        gpu(UNKNOWN, "NVIDIA Corporation", "");
    }

    @Test
    void autoStartsOnTheGpuClassPriorAndCalibratesOnlyWhereComputeCanWin() {
        var discrete = decide(ComputeSkinning.AUTO, Profile.HIGH, true, false, DISCRETE);
        assertEquals(Backend.COMPUTE, discrete.prior());
        assertTrue(discrete.calibrate());
        var integrated = decide(ComputeSkinning.AUTO, Profile.HIGH, true, false, INTEGRATED);
        assertEquals(Backend.CPU, integrated.prior());
        assertTrue(integrated.calibrate());
        assertTrue(integrated.margin() > discrete.margin());
        for (GpuClass gpu : new GpuClass[] {SOFTWARE, UNKNOWN}) {
            var plan = decide(ComputeSkinning.AUTO, Profile.HIGH, true, false, gpu);
            assertEquals(Backend.CPU, plan.prior());
            assertFalse(plan.calibrate());
        }
    }

    @Test
    void autoStaysOnTheCpuWithoutCapabilityIrisOrInOriginalQuality() {
        assertEquals(Backend.CPU, decide(ComputeSkinning.AUTO, Profile.HIGH, false, false, DISCRETE).prior());
        assertEquals(Backend.CPU, decide(ComputeSkinning.AUTO, Profile.HIGH, true, true, DISCRETE).prior());
        assertEquals(Backend.CPU, decide(ComputeSkinning.AUTO, Profile.ORIGINAL_QUALITY, true, false, DISCRETE).prior());
        assertFalse(decide(ComputeSkinning.AUTO, Profile.HIGH, false, false, DISCRETE).calibrate());
    }

    @Test
    void explicitModesAreFixedAndOnStillNeedsCapability() {
        var on = decide(ComputeSkinning.ON, Profile.HIGH, true, true, INTEGRATED);
        assertEquals(Backend.COMPUTE, on.prior());
        assertFalse(on.calibrate());
        assertEquals(Backend.CPU, decide(ComputeSkinning.ON, Profile.HIGH, false, false, DISCRETE).prior());
        var off = decide(ComputeSkinning.OFF, Profile.HIGH, true, false, DISCRETE);
        assertEquals(Backend.CPU, off.prior());
        assertFalse(off.calibrate());
    }

    @Test
    void feedbackAutoComparesCpuOnlyWhenComputeIsUnavailableOrDisabled() {
        var fallback = ComputePolicy.decide(ComputeSkinning.AUTO, TransformFeedbackSkinning.AUTO,
                Profile.HIGH, false, true, false, INTEGRATED);
        assertEquals(Backend.CPU, fallback.prior());
        assertEquals(Backend.TRANSFORM_FEEDBACK, fallback.alternative());
        var compute = ComputePolicy.decide(ComputeSkinning.AUTO, TransformFeedbackSkinning.AUTO,
                Profile.HIGH, true, true, false, INTEGRATED);
        assertEquals(Backend.COMPUTE, compute.alternative());
        var disabled = ComputePolicy.decide(ComputeSkinning.OFF, TransformFeedbackSkinning.AUTO,
                Profile.HIGH, true, true, false, DISCRETE);
        assertEquals(Backend.TRANSFORM_FEEDBACK, disabled.alternative());
    }

    @Test
    void forcingFeedbackRequiresSupportAndRespectsComputeAndRendererPrecedence() {
        assertEquals(Backend.TRANSFORM_FEEDBACK, ComputePolicy.decide(ComputeSkinning.AUTO, TransformFeedbackSkinning.ON,
                Profile.HIGH, true, true, false, DISCRETE).prior());
        assertEquals(Backend.COMPUTE, ComputePolicy.decide(ComputeSkinning.ON, TransformFeedbackSkinning.ON,
                Profile.HIGH, true, true, false, DISCRETE).prior());
        assertEquals(Backend.CPU, ComputePolicy.decide(ComputeSkinning.OFF, TransformFeedbackSkinning.ON,
                Profile.HIGH, false, false, false, INTEGRATED).prior());
        assertEquals(Backend.CPU, ComputePolicy.decide(ComputeSkinning.OFF, TransformFeedbackSkinning.ON,
                Profile.HIGH, false, true, true, INTEGRATED).prior());
    }
}
