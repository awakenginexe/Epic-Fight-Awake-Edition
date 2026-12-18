// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderConfigTest {
    @Test
    void disablingIncidentsDoesNotChangeAdvancedProfiling() {
        Properties values = new Properties();
        AwakeConfig defaults = new AwakeConfig(values);
        assertTrue(defaults.incidentRecording);
        assertFalse(defaults.diagnostics);
        values.setProperty("incidentRecording", "false");
        AwakeConfig disabled = new AwakeConfig(values);
        assertFalse(disabled.incidentRecording);
        assertFalse(disabled.diagnostics);
        values.setProperty("diagnostics", "true");
        assertTrue(new AwakeConfig(values).diagnostics);
        assertFalse(new AwakeConfig(values).incidentRecording);
    }

    @Test
    void addonLookupsAndModIntegrationsRespectMasterAndOriginalQualityGates() {
        Properties values = new Properties();
        AwakeConfig defaults = new AwakeConfig(values);
        assertFalse(defaults.liveItemKeys);
        assertTrue(defaults.reuseDisplayRecipes);
        assertTrue(defaults.oculusSegmentSorting);
        assertTrue(defaults.oculusOrderFastPath);
        assertFalse(defaults.oculusPersistentUploads);
        assertTrue(defaults.epicFightClientTick);
        assertTrue(defaults.epicFightLayerFastPath);
        assertTrue(defaults.clientAnimateTickFastPath);
        assertTrue(defaults.animateTickBiomeMemo);
        assertTrue(defaults.modIntegrations);
        assertTrue(defaults.tickReflectionHandles);
        assertTrue(defaults.heldItemBulkQuads);
        assertTrue(defaults.betterCombatSlotGuard);
        assertFalse(defaults.codexSlotGuard);
        assertTrue(defaults.apprenticeCodexGuards);
        assertTrue(defaults.notEnoughAnimationsFreezeOrder);
        assertTrue(defaults.accessoriesClientFastPath);
        assertTrue(defaults.curiosIcarusClientFastPath);
        assertTrue(defaults.bossesUnleashedCapabilityFix);
        assertTrue(defaults.mcreatorClientTickFastPath);
        assertFalse(defaults.pehkuiClientScaleCache);
        assertFalse(defaults.pehkuiNegativeCache);
        assertTrue(defaults.apoliClientTickFastPath);

        values.setProperty("pehkuiClientScaleCache", "true");
        assertTrue(new AwakeConfig(values).pehkuiClientScaleCache);
        assertTrue(new AwakeConfig(values).pehkuiNegativeCache);
        values.remove("pehkuiClientScaleCache");
        values.setProperty("heldItemBulkQuads", "false");
        assertFalse(new AwakeConfig(values).heldItemBulkQuads);
        values.remove("heldItemBulkQuads");

        values.setProperty("codexSlotGuard", "true");
        assertTrue(new AwakeConfig(values).codexSlotGuard);
        values.setProperty("betterCombatSlotGuard", "false");
        assertFalse(new AwakeConfig(values).codexSlotGuard);
        values.remove("betterCombatSlotGuard");
        values.setProperty("liveItemKeys", "true");
        assertTrue(new AwakeConfig(values).liveItemKeys);

        // Disabling modIntegrations disables all third-party mod flags without disabling Epic Fight core flags.
        values.setProperty("modIntegrations", "false");
        AwakeConfig coreOnly = new AwakeConfig(values);
        assertFalse(coreOnly.modIntegrations);
        assertFalse(coreOnly.reuseDisplayRecipes);
        assertFalse(coreOnly.betterCombatSlotGuard);
        assertFalse(coreOnly.codexSlotGuard);
        assertFalse(coreOnly.apprenticeCodexGuards);
        assertFalse(coreOnly.notEnoughAnimationsFreezeOrder);
        assertFalse(coreOnly.accessoriesClientFastPath);
        assertFalse(coreOnly.curiosIcarusClientFastPath);
        assertFalse(coreOnly.bossesUnleashedCapabilityFix);
        assertFalse(coreOnly.mcreatorClientTickFastPath);
        assertFalse(coreOnly.pehkuiClientScaleCache);
        assertFalse(coreOnly.apoliClientTickFastPath);
        assertFalse(coreOnly.liveItemKeys);
        assertTrue(coreOnly.oculusSegmentSorting);
        assertTrue(coreOnly.oculusOrderFastPath);
        assertTrue(coreOnly.epicFightClientTick);
        assertTrue(coreOnly.epicFightLayerFastPath);
        assertTrue(coreOnly.clientAnimateTickFastPath);

        values.setProperty("modIntegrations", "true");
        values.setProperty("reuseDisplayRecipes", "false");
        assertFalse(new AwakeConfig(values).reuseDisplayRecipes);

        values.setProperty("reuseDisplayRecipes", "true");
        values.setProperty("profile", "Original Quality");
        AwakeConfig orig = new AwakeConfig(values);
        assertFalse(orig.liveItemKeys);
        assertFalse(orig.reuseDisplayRecipes);
        assertFalse(orig.oculusSegmentSorting);
        assertFalse(orig.oculusOrderFastPath);
        assertFalse(orig.oculusPersistentUploads);
        assertFalse(orig.epicFightClientTick);
        assertFalse(orig.epicFightLayerFastPath);
        assertFalse(orig.clientAnimateTickFastPath);
        assertFalse(orig.modIntegrations);
        assertFalse(orig.betterCombatSlotGuard);
        assertFalse(orig.pehkuiClientScaleCache);
        assertFalse(orig.apoliClientTickFastPath);
    }

    @Test
    void indigoItemWriterRequiresCompatibleBulkPath() {
        Properties values = new Properties();
        assertFalse(new AwakeConfig(values).indigoItemQuads);
        values.setProperty("indigoItemQuads", "true");
        assertTrue(new AwakeConfig(values).indigoItemQuads);
        values.setProperty("bulkVertexSubmission", "false");
        assertFalse(new AwakeConfig(values).indigoItemQuads);
        values.setProperty("profile", "Original Quality");
        values.setProperty("bulkVertexSubmission", "true");
        assertFalse(new AwakeConfig(values).indigoItemQuads);
    }

    @Test
    void feedbackIsIndependentOptInAndRespectsCpuOnlyMode() {
        Properties values = new Properties();
        assertEquals(AwakeConfig.TransformFeedbackSkinning.OFF, new AwakeConfig(values).transformFeedbackSkinning);
        values.setProperty("computeSkinning", "off");
        values.setProperty("transformFeedbackSkinning", " auto ");
        assertEquals(AwakeConfig.TransformFeedbackSkinning.AUTO, new AwakeConfig(values).transformFeedbackSkinning);
        values.setProperty("forceCpu", "true");
        assertEquals(AwakeConfig.TransformFeedbackSkinning.OFF, new AwakeConfig(values).transformFeedbackSkinning);
        values.setProperty("forceCpu", "false");
        values.setProperty("profile", "Original Quality");
        assertEquals(AwakeConfig.TransformFeedbackSkinning.OFF, new AwakeConfig(values).transformFeedbackSkinning);
    }
    @Test
    void computeSkinningDefaultsToAutoAndRespectsSafetySwitches() {
        Properties values = new Properties();
        assertEquals(AwakeConfig.ComputeSkinning.AUTO, new AwakeConfig(values).computeSkinning);
        values.setProperty("computeSkinning", " On ");
        assertEquals(AwakeConfig.ComputeSkinning.ON, new AwakeConfig(values).computeSkinning);
        values.setProperty("computeSkinning", "sometimes");
        assertEquals(AwakeConfig.ComputeSkinning.AUTO, new AwakeConfig(values).computeSkinning);
        for (String off : new String[] {"false", "No", "0", "OFF"}) {
            values.setProperty("computeSkinning", off);
            assertEquals(AwakeConfig.ComputeSkinning.OFF, new AwakeConfig(values).computeSkinning, off);
        }
        for (String on : new String[] {"true", "yes", "1"}) {
            values.setProperty("computeSkinning", on);
            assertEquals(AwakeConfig.ComputeSkinning.ON, new AwakeConfig(values).computeSkinning, on);
        }
        values.setProperty("computeSkinning", "on");
        values.setProperty("forceCpu", "true");
        assertEquals(AwakeConfig.ComputeSkinning.OFF, new AwakeConfig(values).computeSkinning);
        values.setProperty("forceCpu", "false");
        values.setProperty("profile", "Original Quality");
        assertEquals(AwakeConfig.ComputeSkinning.OFF, new AwakeConfig(values).computeSkinning);
    }

    @Test
    void mappedBuffersRespectExplicitOptOutAndLegacySortOptOutSurvives() {
        Properties values = new Properties();
        assertTrue(new AwakeConfig(values).persistentUploads);
        values.setProperty("persistentUploads", "false");
        assertFalse(new AwakeConfig(values).persistentUploads);
        assertFalse(new AwakeConfig(values).reuseSkinnedGeometry);
        values.setProperty("reuseSkinnedGeometry", "true");
        assertTrue(new AwakeConfig(values).reuseSkinnedGeometry);
        assertTrue(new AwakeConfig(values).reuseTriangleOrder);
        values.setProperty("orderFreeTranslucency", "false");
        values.setProperty("persistentUploads", "true");
        assertFalse(new AwakeConfig(values).reuseTriangleOrder);
        assertTrue(new AwakeConfig(values).persistentUploads);
        values.setProperty("profile", "Original Quality");
        assertFalse(new AwakeConfig(values).persistentUploads);
        assertFalse(new AwakeConfig(values).reuseTriangleOrder);
        assertFalse(new AwakeConfig(values).reuseSkinnedGeometry);
    }

    @Test
    void lowEndAllowsGuardedReuseAndTrimBudgetButHighNeverDoes() {
        Properties values = new Properties();
        values.setProperty("profile", "Low-end");
        AwakeConfig low = new AwakeConfig(values);
        assertTrue(low.retainedIdleGeometry);
        assertTrue(low.distantArmorTrims);
        assertFalse(low.distantMobRenderer);
        assertFalse(low.smoothPoseLod);
        values.setProperty("smoothPoseLod", "true");
        assertTrue(new AwakeConfig(values).smoothPoseLod);
        values.setProperty("profile", "High");
        values.setProperty("retainedIdleGeometry", "true");
        values.setProperty("distantArmorTrims", "true");
        AwakeConfig high = new AwakeConfig(values);
        assertFalse(high.retainedIdleGeometry);
        assertFalse(high.distantArmorTrims);
        assertFalse(high.idleLod);
        assertFalse(high.smoothPoseLod);
    }

    @Test
    void experimentalRenderersRequireOptInAndMaximumPerformance() {
        Properties values = new Properties();
        values.setProperty("profile", "Maximum Performance");
        assertFalse(new AwakeConfig(values).retainedIdleGeometry);
        assertFalse(new AwakeConfig(values).distantMobRenderer);
        assertFalse(new AwakeConfig(values).smoothPoseLod);

        values.setProperty("retainedIdleGeometry", "true");
        values.setProperty("distantMobRenderer", "true");
        values.setProperty("smoothPoseLod", "true");
        AwakeConfig selected = new AwakeConfig(values);
        assertTrue(selected.retainedIdleGeometry);
        assertTrue(selected.distantMobRenderer);
        assertTrue(selected.smoothPoseLod);

        values.setProperty("cpuSkinning", "false");
        assertFalse(new AwakeConfig(values).retainedIdleGeometry);
        assertTrue(new AwakeConfig(values).distantMobRenderer);
        values.setProperty("cpuSkinning", "true");
        values.setProperty("idleLod", "false");
        assertFalse(new AwakeConfig(values).retainedIdleGeometry);
        assertFalse(new AwakeConfig(values).smoothPoseLod);

        values.setProperty("idleLod", "true");
        values.setProperty("profile", "High");
        assertFalse(new AwakeConfig(values).retainedIdleGeometry);
        assertFalse(new AwakeConfig(values).distantMobRenderer);
        assertFalse(new AwakeConfig(values).smoothPoseLod);
    }
}
