// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Properties;

public final class AwakeConfig {
    public static final Logger LOGGER = LoggerFactory.getLogger("Epic Fight: Awake Edition");
    public static final AwakeConfig INSTANCE = load();

    public enum Profile { AUTO, LOW_END, BALANCED, HIGH, ORIGINAL_QUALITY, MAXIMUM_PERFORMANCE }

    /**
     * Precedence, strongest first: forceCpu (never compute), Epic Fight's own use_compute_shader=true (compute),
     * then this setting. OFF never enables compute by itself. ON enables it on any capable GPU. AUTO chooses by workload.
     */
    public enum ComputeSkinning { AUTO, ON, OFF }
    public enum TransformFeedbackSkinning { AUTO, ON, OFF }

    private final Properties values;
    public final Profile profile;
    public final boolean jointMath;
    public final boolean collisionMath;
    public final boolean cpuSkinning;
    public final boolean indexedPositions;
    public final boolean compiledSkinning;
    public final boolean bulkVertexSubmission;
    public final boolean batchedSkinning;
    public final boolean reuseSkinnedGeometry;
    public final boolean indexedTranslucentGeometry;
    public final boolean reuseTriangleOrder;
    public final boolean oculusSegmentSorting;
    public final boolean oculusOrderFastPath;
    public final boolean indigoItemQuads;
    public final boolean liveItemKeys;
    public final boolean reuseDisplayRecipes;
    public final boolean persistentUploads;
    public final boolean oculusPersistentUploads;
    public final boolean reuseArmorPasses;
    public final boolean cacheAtlasUvs;
    public final boolean cacheArmorTrims;
    public final boolean triangleSorting;
    public final boolean triangleCenterReuse;
    public final boolean jointIndex;
    public final boolean clientComposition;
    public final boolean epicFightClientTick;
    public final boolean epicFightLayerFastPath;
    public final boolean clientAnimateTickFastPath;
    public final boolean modIntegrations;
    public final boolean betterCombatSlotGuard;
    public final boolean codexSlotGuard;
    public final boolean apprenticeCodexGuards;
    public final boolean notEnoughAnimationsFreezeOrder;
    public final boolean accessoriesClientFastPath;
    public final boolean curiosIcarusClientFastPath;
    public final boolean bossesUnleashedCapabilityFix;
    public final boolean mcreatorClientTickFastPath;
    public final boolean pehkuiClientScaleCache;
    public final boolean pehkuiNegativeCache;
    public final boolean tickReflectionHandles;
    public final boolean animateTickBiomeMemo;
    public final boolean heldItemBulkQuads;
    public final boolean apoliClientTickFastPath;
    public final boolean idleLod;
    public final boolean smoothPoseLod;
    public final boolean retainedIdleGeometry;
    public final boolean distantMobRenderer;
    public final boolean gpuSafety;
    public final boolean computeUpload;
    public final boolean computePoseReuse;
    public final boolean computeUniformCache;
    public final boolean computeStateElision;
    public final boolean computeOutputCleanup;
    public final boolean trailStorage;
    public final boolean afterimageDirections;
    public final boolean particlePoseStack;
    public final boolean distantArmorTrims;
    public final boolean diagnostics;
    public final boolean incidentRecording;

    public static final int TICK_PEHKUI = 1;
    public static final int TICK_ACCESSORIES = 2;
    public static final int TICK_CURIOS_ICARUS = 4;
    public static final int TICK_APOLI = 8;
    public static final int TICK_BIOME = 16;
    public static final int TICK_EPICFIGHT = 32;
    public static final int TICK_MCREATOR_BOSSES = 64;
    public static final int TICK_CODEX = 128;
    public static final int TICK_MASK_ALL = 0xFF;

    /** Diagnostic-only in-process tick mask override; ignored unless {@link #diagnostics} is true. */
    public static volatile int diagnosticTickMask = TICK_MASK_ALL;
    /** Diagnostic-only held-item bulk quad toggle; ignored unless {@link #diagnostics} is true. */
    public static volatile boolean diagnosticHeldItemBulk;

    public static boolean diagnosticEnabled(int bit) {
        return !INSTANCE.diagnostics || (diagnosticTickMask & bit) != 0;
    }
    public final boolean forceCpu;
    public final ComputeSkinning computeSkinning;
    public final TransformFeedbackSkinning transformFeedbackSkinning;
    /** Test hook: pretend the GPU is DISCRETE, INTEGRATED, SOFTWARE or UNKNOWN. Null in normal use. */
    public final String gpuClassOverride;
    public final double targetFrameMs;

    AwakeConfig(Properties values) {
        this.values = values;
        Profile selected;
        try {
            selected = Profile.valueOf(values.getProperty("profile", "AUTO").strip().toUpperCase(Locale.ROOT)
                    .replace('-', '_').replace(' ', '_'));
        } catch (IllegalArgumentException ignored) {
            LOGGER.warn("Unknown Awake Edition profile. Using AUTO.");
            selected = Profile.AUTO;
        }
        profile = selected;
        jointMath = enabled("jointMath", true);
        collisionMath = enabled("collisionMath", true);
        cpuSkinning = profile != Profile.ORIGINAL_QUALITY && enabled("cpuSkinning", true);
        indexedPositions = cpuSkinning && enabled("indexedPositions", true);
        compiledSkinning = cpuSkinning && enabled("compiledSkinning", true);
        bulkVertexSubmission = compiledSkinning && enabled("bulkVertexSubmission", true);
        batchedSkinning = compiledSkinning && enabled("batchedSkinning", true);
        reuseSkinnedGeometry = batchedSkinning && enabled("reuseSkinnedGeometry", false);
        indexedTranslucentGeometry = bulkVertexSubmission && enabled("indexedTranslucentGeometry", false);
        reuseArmorPasses = cpuSkinning && enabled("reuseArmorPasses", true);
        cacheAtlasUvs = cpuSkinning && enabled("cacheAtlasUvs", true);
        cacheArmorTrims = profile != Profile.ORIGINAL_QUALITY && enabled("cacheArmorTrims", true);
        triangleSorting = profile != Profile.ORIGINAL_QUALITY && enabled("triangleSorting", true);
        reuseTriangleOrder = triangleSorting && !indexedTranslucentGeometry && enabled("reuseTriangleOrder", enabled("orderFreeTranslucency", true));
        oculusSegmentSorting = reuseTriangleOrder && enabled("oculusSegmentSorting", true);
        oculusOrderFastPath = profile != Profile.ORIGINAL_QUALITY && enabled("oculusOrderFastPath", true);
        indigoItemQuads = bulkVertexSubmission && enabled("indigoItemQuads", false);
        persistentUploads = profile != Profile.ORIGINAL_QUALITY && enabled("persistentUploads", true);
        oculusPersistentUploads = persistentUploads && enabled("oculusPersistentUploads", false);
        triangleCenterReuse = triangleSorting && enabled("triangleCenterReuse", false);
        jointIndex = profile != Profile.ORIGINAL_QUALITY && enabled("jointIndex", true);
        clientComposition = profile != Profile.ORIGINAL_QUALITY && enabled("clientComposition", true);
        epicFightClientTick = profile != Profile.ORIGINAL_QUALITY && enabled("epicFightClientTick", true);
        epicFightLayerFastPath = profile != Profile.ORIGINAL_QUALITY && enabled("epicFightLayerFastPath", true);
        clientAnimateTickFastPath = profile != Profile.ORIGINAL_QUALITY && enabled("clientAnimateTickFastPath", true);
        animateTickBiomeMemo = clientAnimateTickFastPath && enabled("animateTickBiomeMemo", true);
        modIntegrations = profile != Profile.ORIGINAL_QUALITY && enabled("modIntegrations", true);
        tickReflectionHandles = modIntegrations && enabled("tickReflectionHandles", true);
        heldItemBulkQuads = bulkVertexSubmission && enabled("heldItemBulkQuads", true);
        liveItemKeys = modIntegrations && enabled("liveItemKeys", false);
        reuseDisplayRecipes = modIntegrations && enabled("reuseDisplayRecipes", true);
        betterCombatSlotGuard = modIntegrations && enabled("betterCombatSlotGuard", true);
        codexSlotGuard = betterCombatSlotGuard && enabled("codexSlotGuard", false);
        apprenticeCodexGuards = modIntegrations && enabled("apprenticeCodexGuards", true);
        notEnoughAnimationsFreezeOrder = modIntegrations && enabled("notEnoughAnimationsFreezeOrder", true);
        accessoriesClientFastPath = modIntegrations && enabled("accessoriesClientFastPath", true);
        curiosIcarusClientFastPath = modIntegrations && enabled("curiosIcarusClientFastPath", true);
        bossesUnleashedCapabilityFix = modIntegrations && enabled("bossesUnleashedCapabilityFix", true);
        mcreatorClientTickFastPath = modIntegrations && enabled("mcreatorClientTickFastPath", true);
        pehkuiClientScaleCache = modIntegrations && enabled("pehkuiClientScaleCache", false);
        pehkuiNegativeCache = pehkuiClientScaleCache && enabled("pehkuiNegativeCache", true);
        apoliClientTickFastPath = modIntegrations && enabled("apoliClientTickFastPath", true);
        idleLod = profile != Profile.ORIGINAL_QUALITY && profile != Profile.HIGH && enabled("idleLod", true);
        boolean low = profile == Profile.LOW_END;
        smoothPoseLod = (low || profile == Profile.MAXIMUM_PERFORMANCE) && idleLod && enabled("smoothPoseLod", false);
        retainedIdleGeometry = (low || profile == Profile.MAXIMUM_PERFORMANCE) && idleLod && cpuSkinning
                && enabled("retainedIdleGeometry", low);
        distantMobRenderer = profile == Profile.MAXIMUM_PERFORMANCE && enabled("distantMobRenderer", false);
        gpuSafety = profile != Profile.ORIGINAL_QUALITY && enabled("gpuSafety", true);
        computeUpload = profile != Profile.ORIGINAL_QUALITY && enabled("computeUpload", true);
        computePoseReuse = computeUpload && enabled("computePoseReuse", true);
        computeUniformCache = profile != Profile.ORIGINAL_QUALITY && enabled("computeUniformCache", true);
        computeStateElision = profile != Profile.ORIGINAL_QUALITY && enabled("computeStateElision", true);
        computeOutputCleanup = profile != Profile.ORIGINAL_QUALITY && enabled("computeOutputCleanup", true);
        trailStorage = profile != Profile.ORIGINAL_QUALITY && enabled("trailStorage", true);
        afterimageDirections = profile != Profile.ORIGINAL_QUALITY && enabled("afterimageDirections", true);
        particlePoseStack = profile != Profile.ORIGINAL_QUALITY && enabled("particlePoseStack", true);
        distantArmorTrims = (low || profile == Profile.MAXIMUM_PERFORMANCE) && enabled("distantArmorTrims", true);
        diagnostics = enabled("diagnostics", false);
        incidentRecording = enabled("incidentRecording", true);
        forceCpu = gpuSafety && enabled("forceCpu", false);
        computeSkinning = gpuSafety && !forceCpu ? computeMode(values.getProperty("computeSkinning", "auto")) : ComputeSkinning.OFF;
        transformFeedbackSkinning = gpuSafety && !forceCpu
                ? feedbackMode(values.getProperty("transformFeedbackSkinning", "off")) : TransformFeedbackSkinning.OFF;
        String gpuOverride = values.getProperty("gpuClassOverride", "").strip().toUpperCase(Locale.ROOT);
        gpuClassOverride = java.util.Set.of("DISCRETE", "INTEGRATED", "SOFTWARE", "UNKNOWN").contains(gpuOverride) ? gpuOverride : null;
        targetFrameMs = frameBudget(values.getProperty("targetFrameMs", "16.67"));
    }

    private boolean enabled(String key, boolean defaultValue) {
        String value = values.getProperty(key, Boolean.toString(defaultValue)).strip();
        if (value.equalsIgnoreCase("true")) return true;
        if (value.equalsIgnoreCase("false")) return false;
        LOGGER.warn("Invalid value for {}. Using {}.", key, defaultValue);
        return defaultValue;
    }

    static ComputeSkinning computeMode(String value) {
        // A player who types false or no means "no compute", so booleans map to off instead of the auto default.
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "auto" -> ComputeSkinning.AUTO;
            case "on", "true", "yes", "1" -> ComputeSkinning.ON;
            case "off", "false", "no", "0" -> ComputeSkinning.OFF;
            default -> {
                LOGGER.warn("computeSkinning must be auto, on or off. Using auto.");
                yield ComputeSkinning.AUTO;
            }
        };
    }

    private static TransformFeedbackSkinning feedbackMode(String value) {
        try {
            return TransformFeedbackSkinning.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            LOGGER.warn("transformFeedbackSkinning must be auto, on or off. Using off.");
            return TransformFeedbackSkinning.OFF;
        }
    }

    private static double frameBudget(String value) {
        try {
            double ms = Double.parseDouble(value);
            if (ms >= 8 && ms <= 50) return ms;
        } catch (NumberFormatException ignored) {
        }
        LOGGER.warn("targetFrameMs must be between 8 and 50. Using 16.67.");
        return 16.67;
    }

    private static AwakeConfig load() {
        Path path = Path.of("config", "epicfight_awake.properties");
        try {
            Files.createDirectories(path.getParent());
            try {
                Files.writeString(path, """
                        # Epic Fight: Awake Edition. Restart after edits.
                        # Epic Fight & rendering optimizations
                        # profile = Auto, Low-end, Balanced, High, Original Quality, or Maximum Performance
                        profile=Auto
                        jointMath=true
                        collisionMath=true
                        cpuSkinning=true
                        indexedPositions=true
                        compiledSkinning=true
                        bulkVertexSubmission=true
                        batchedSkinning=true
                        reuseSkinnedGeometry=false
                        indexedTranslucentGeometry=false
                        reuseTriangleOrder=true
                        oculusSegmentSorting=true
                        oculusOrderFastPath=true
                        indigoItemQuads=false
                        persistentUploads=true
                        oculusPersistentUploads=false
                        reuseArmorPasses=true
                        cacheAtlasUvs=true
                        cacheArmorTrims=true
                        triangleSorting=true
                        triangleCenterReuse=false
                        jointIndex=true
                        clientComposition=true
                        epicFightClientTick=true
                        epicFightLayerFastPath=true
                        clientAnimateTickFastPath=true
                        animateTickBiomeMemo=true
                        heldItemBulkQuads=true
                        idleLod=true
                        smoothPoseLod=false
                        # retainedIdleGeometry defaults to true on Low-end only
                        distantMobRenderer=false
                        gpuSafety=true
                        computeUpload=true
                        computePoseReuse=true
                        computeUniformCache=true
                        computeStateElision=true
                        computeOutputCleanup=true
                        trailStorage=true
                        afterimageDirections=true
                        particlePoseStack=true
                        distantArmorTrims=true
                        incidentRecording=true
                        diagnostics=false
                        forceCpu=false
                        # computeSkinning = auto, on, or off (Epic Fight's own setting only)
                        computeSkinning=auto
                        # Experimental OpenGL 3.3 skinning for compatible cutout draws: auto, on, or off
                        transformFeedbackSkinning=off
                        targetFrameMs=16.67

                        # Third-party mod integration optimizations (independently configurable)
                        modIntegrations=true
                        tickReflectionHandles=true
                        liveItemKeys=false
                        reuseDisplayRecipes=true
                        betterCombatSlotGuard=true
                        # Experimental Apprentice Codex 1.0.1 invoker support. Lower allocation, mixed frame times.
                        codexSlotGuard=false
                        apprenticeCodexGuards=true
                        notEnoughAnimationsFreezeOrder=true
                        accessoriesClientFastPath=true
                        curiosIcarusClientFastPath=true
                        bossesUnleashedCapabilityFix=true
                        mcreatorClientTickFastPath=true
                        pehkuiClientScaleCache=false
                        pehkuiNegativeCache=true
                        apoliClientTickFastPath=true
                        """, StandardOpenOption.CREATE_NEW);
            } catch (FileAlreadyExistsException ignored) {
            }
            Properties values = new Properties();
            try (var reader = Files.newBufferedReader(path)) {
                values.load(reader);
            }
            return new AwakeConfig(values);
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            LOGGER.warn("Unable to read {}. Using Awake Edition defaults.", path, error);
            return new AwakeConfig(new Properties());
        }
    }
}
