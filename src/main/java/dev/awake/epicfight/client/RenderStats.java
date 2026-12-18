// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.AwakeConfig;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Timespan;

import java.util.HashMap;
import java.util.Map;

public final class RenderStats {
    public static final boolean ENABLED = AwakeConfig.INSTANCE.diagnostics;
    static long streamDraws, streamFallbacks, geometryHits;
    static long layoutHits, layoutCaptures, layoutEvictions, layoutChanges, layoutDynamic, layoutOversize, layoutInvalid;
    static int layoutPeak;
    static long bulkUnavailable, bulkConsumer, bulkFormat;
    private static long windowStart;
    private static long skinDraws, skinNs, vertexHits, vertexMisses, paletteJoints, cpuBypasses;
    private static long fullPoses, poseNs, eligiblePoseSamples, eligiblePoseNs, reusedPoses, gpuDraws, gpuFallbacks;
    private static long walkPoseSamples, walkPoseReuses;
    private static long feedbackDraws, feedbackFallbacks, reusedSortCenters;
    private static final Map<String, long[]> SORTED_TRIANGLES = new HashMap<>();
    private static boolean loggedSorter;
    private static long skippedTrims;
    private static long uploadedMatrices, retainedMatrices, reusedPositions, reusedNormals;
    private static long reusedUniforms;
    private static long retainedBodyHits, retainedBodyBuilds, retainedBodyBypasses, retainedBodyConflicts, lightweightMobs;
    private static long armorPassHits, armorPassBuilds, armorPassBypasses, atlasUvHits, atlasUvBuilds, atlasDraws;
    private static long trimLookupHits, trimLookupMisses;
    private static long compiledSkinDraws, interpolatedPoses, bulkDraws, bulkCorners, bulkFallbacks;
    static long itemQuads, itemDelegateQuads, liveItemKeys, itemKeyLookups, itemKeySamples, itemKeyNanos;
    private static long indexedDraws, indexedVertices, indexedCorners, indexedEdges, indexedSamples, indexedFullSamples;
    private static long indexedTriangles, indexedSortKeys;
    public static long pehkuiGetHits, pehkuiGetMisses, pehkuiScaleHits, pehkuiScaleNegHits, pehkuiScaleStores, pehkuiTickSkips;
    public static long tickGuardCalls;
    public static long biomeGuardSkipped, biomeGuardSectionSkipped, biomeGuardFallthrough, biomeGuardIncompat;
    public static long heldItemBulkQuads, heldItemFallbackQuads;
    private static int limitedFrames, frames;

    private RenderStats() {}

    public static long start() { return ENABLED ? System.nanoTime() : 0; }

    static void skinDraw(long start) {
        skinDraws++;
        skinNs += System.nanoTime() - start;
    }

    static void skinVertex(boolean hit) {
        if (hit) vertexHits++;
        else vertexMisses++;
    }

    static void paletteJoint() { paletteJoints++; }
    public static void cpuBypass() { cpuBypasses++; }
    public static void gpu(boolean ready) {
        if (ready) gpuDraws++;
        else gpuFallbacks++;
    }

    public static void feedback(boolean drawn) {
        if (drawn) feedbackDraws++;
        else feedbackFallbacks++;
    }

    public static void reusedSortCenters(int count) { reusedSortCenters += count; }

    public static void observeSorter(VertexSorting sorting) {
        if (loggedSorter || sorting != VertexSorting.DISTANCE_TO_ORIGIN) return;
        loggedSorter = true;
        AwakeConfig.LOGGER.info("Origin sorter {}, immediate reuse eligible={}, builder hooks={}",
                sorting.getClass().getName(), TriangleCenter.stockBuilderHooks(),
                StockRenderTypes.foreignHooks(BufferBuilder.class));
    }

    static void indexedGeometry(int vertices, int corners, int edges, int samples, int fullSamples) {
        indexedDraws++;
        indexedVertices += vertices;
        indexedCorners += corners;
        indexedEdges += edges;
        indexedSamples += samples;
        indexedFullSamples += fullSamples;
    }

    public static void indexedSort(int triangles, int sortKeys) {
        indexedTriangles += triangles;
        indexedSortKeys += sortKeys;
    }

    public static void sortedTriangles(String type, int triangles) {
        if (SORTED_TRIANGLES.size() >= 32 && !SORTED_TRIANGLES.containsKey(type)) type = "other";
        long[] counts = SORTED_TRIANGLES.computeIfAbsent(type, key -> new long[2]);
        counts[0]++;
        counts[1] += triangles;
    }

    static void pose(long start, boolean eligible, boolean walk) {
        long ns = System.nanoTime() - start;
        fullPoses++;
        poseNs += ns;
        if (eligible) {
            eligiblePoseSamples++;
            eligiblePoseNs += ns;
            if (walk) walkPoseSamples++;
        }
    }

    static void poseReuse(boolean walk) {
        reusedPoses++;
        if (walk) walkPoseReuses++;
    }
    static void positionReuse() { reusedPositions++; }
    static void layoutReuse(int positions, int normals) {
        reusedPositions += positions;
        reusedNormals += normals;
    }
    public static void skippedTrim() { skippedTrims++; }
    public static void uniformReused() { reusedUniforms++; }
    static void retainedBody(boolean hit) {
        if (hit) retainedBodyHits++;
        else retainedBodyBuilds++;
    }
    static void retainedBodyBypass() { retainedBodyBypasses++; }
    static void retainedBodyConflict() { retainedBodyConflicts++; }
    static void lightweightMob() { lightweightMobs++; }
    static void armorPass(boolean hit) {
        if (hit) armorPassHits++;
        else armorPassBuilds++;
    }
    static void armorPassBypass() { armorPassBypasses++; }
    static void atlasUv(boolean hit) {
        if (hit) atlasUvHits++;
        else atlasUvBuilds++;
    }
    static void atlasDraw() { atlasDraws++; }
    static void compiledSkinning() { compiledSkinDraws++; }
    static void interpolatedPose() { interpolatedPoses++; }
    static void bulkSubmit(int corners) {
        bulkDraws++;
        bulkCorners += corners;
    }
    static void bulkFallback() { bulkFallbacks++; }
    static void trimLookup(boolean hit) {
        if (hit) trimLookupHits++;
        else trimLookupMisses++;
    }
    public static void computeOutputReleased(boolean liveBefore, boolean liveAfter) {
        ComputeOutputRelease event = new ComputeOutputRelease();
        event.liveBefore = liveBefore;
        event.liveAfter = liveAfter;
        event.commit();
    }

    static void poseUpload(int uploaded, int requested) {
        uploadedMatrices += uploaded;
        retainedMatrices += requested - uploaded;
    }

    static void endFrame(long now, int level) {
        if (windowStart == 0) windowStart = now;
        frames++;
        if (level > 0) limitedFrames++;
        if (now - windowStart < 1_000_000_000L) return;
        RenderWork event = new RenderWork();
        if (event.isEnabled()) {
            event.windowNanos = now - windowStart;
            event.streamDraws = streamDraws;
            event.streamFallbacks = streamFallbacks;
            event.geometryHits = geometryHits;
            event.layoutPeak = layoutPeak;
            event.layoutHits = layoutHits;
            event.layoutCaptures = layoutCaptures;
            event.layoutEvictions = layoutEvictions;
            event.layoutChanges = layoutChanges;
            event.layoutDynamic = layoutDynamic;
            event.layoutOversize = layoutOversize;
            event.layoutInvalid = layoutInvalid;
            event.bulkUnavailable = bulkUnavailable;
            event.bulkConsumer = bulkConsumer;
            event.bulkFormat = bulkFormat;
            event.frames = frames;
            event.limitedFrames = limitedFrames;
            event.skinDraws = skinDraws;
            event.skinNanos = skinNs;
            event.vertexHits = vertexHits;
            event.vertexMisses = vertexMisses;
            event.paletteJoints = paletteJoints;
            event.cpuBypasses = cpuBypasses;
            event.fullPoses = fullPoses;
            event.poseNanos = poseNs;
            event.eligiblePoseSamples = eligiblePoseSamples;
            event.eligiblePoseNanos = eligiblePoseNs;
            event.reusedPoses = reusedPoses;
            event.walkPoseSamples = walkPoseSamples;
            event.walkPoseReuses = walkPoseReuses;
            event.gpuDraws = gpuDraws;
            event.gpuFallbacks = gpuFallbacks;
            event.feedbackDraws = feedbackDraws;
            event.feedbackFallbacks = feedbackFallbacks;
            event.reusedSortCenters = reusedSortCenters;
            event.skippedTrims = skippedTrims;
            event.uploadedMatrices = uploadedMatrices;
            event.retainedMatrices = retainedMatrices;
            event.reusedPositions = reusedPositions;
            event.reusedNormals = reusedNormals;
            event.reusedUniforms = reusedUniforms;
            event.retainedBodyHits = retainedBodyHits;
            event.retainedBodyBuilds = retainedBodyBuilds;
            event.retainedBodyBypasses = retainedBodyBypasses;
            event.retainedBodyConflicts = retainedBodyConflicts;
            event.lightweightMobs = lightweightMobs;
            event.armorPassHits = armorPassHits;
            event.armorPassBuilds = armorPassBuilds;
            event.armorPassBypasses = armorPassBypasses;
            event.atlasUvHits = atlasUvHits;
            event.atlasUvBuilds = atlasUvBuilds;
            event.atlasDraws = atlasDraws;
            event.trimLookupHits = trimLookupHits;
            event.trimLookupMisses = trimLookupMisses;
            event.compiledSkinDraws = compiledSkinDraws;
            event.interpolatedPoses = interpolatedPoses;
            event.bulkDraws = bulkDraws;
            event.bulkCorners = bulkCorners;
            event.bulkFallbacks = bulkFallbacks;
            event.itemQuads = itemQuads;
            event.itemDelegateQuads = itemDelegateQuads;
            event.liveItemKeys = liveItemKeys;
            event.itemKeyLookups = itemKeyLookups;
            event.itemKeySamples = itemKeySamples;
            event.itemKeyNanos = itemKeyNanos;
            event.indexedDraws = indexedDraws;
            event.indexedVertices = indexedVertices;
            event.indexedCorners = indexedCorners;
            event.indexedEdges = indexedEdges;
            event.indexedSamples = indexedSamples;
            event.indexedFullSamples = indexedFullSamples;
            event.indexedTriangles = indexedTriangles;
            event.indexedSortKeys = indexedSortKeys;
            event.pehkuiGetHits = pehkuiGetHits;
            event.pehkuiGetMisses = pehkuiGetMisses;
            event.pehkuiScaleHits = pehkuiScaleHits;
            event.pehkuiScaleNegHits = pehkuiScaleNegHits;
            event.pehkuiScaleStores = pehkuiScaleStores;
            event.pehkuiTickSkips = pehkuiTickSkips;
            event.tickGuardCalls = tickGuardCalls;
            event.biomeGuardSkipped = biomeGuardSkipped;
            event.biomeGuardSectionSkipped = biomeGuardSectionSkipped;
            event.biomeGuardFallthrough = biomeGuardFallthrough;
            event.biomeGuardIncompat = biomeGuardIncompat;
            event.heldItemBulkQuads = heldItemBulkQuads;
            event.heldItemFallbackQuads = heldItemFallbackQuads;
            event.commit();
        }
        SORTED_TRIANGLES.forEach((type, counts) -> {
            SortedTriangles batch = new SortedTriangles();
            batch.renderType = type;
            batch.batches = counts[0];
            batch.triangles = counts[1];
            batch.windowNanos = now - windowStart;
            batch.commit();
        });
        SORTED_TRIANGLES.clear();
        windowStart = now;
        frames = limitedFrames = 0;
        streamDraws = streamFallbacks = geometryHits = 0;
        layoutPeak = 0;
        layoutHits = layoutCaptures = layoutEvictions = layoutChanges = layoutDynamic = layoutOversize = layoutInvalid = 0;
        bulkUnavailable = bulkConsumer = bulkFormat = 0;
        skinDraws = skinNs = vertexHits = vertexMisses = paletteJoints = cpuBypasses = 0;
        fullPoses = poseNs = eligiblePoseSamples = eligiblePoseNs = reusedPoses = gpuDraws = gpuFallbacks = 0;
        feedbackDraws = feedbackFallbacks = reusedSortCenters = 0;
        walkPoseSamples = walkPoseReuses = 0;
        skippedTrims = uploadedMatrices = retainedMatrices = reusedPositions = reusedNormals = reusedUniforms = 0;
        retainedBodyHits = retainedBodyBuilds = retainedBodyBypasses = retainedBodyConflicts = lightweightMobs = 0;
        armorPassHits = armorPassBuilds = armorPassBypasses = atlasUvHits = atlasUvBuilds = atlasDraws = 0;
        trimLookupHits = trimLookupMisses = 0;
        compiledSkinDraws = interpolatedPoses = bulkDraws = bulkCorners = bulkFallbacks = 0;
        itemQuads = itemDelegateQuads = liveItemKeys = 0;
        itemKeyLookups = itemKeySamples = itemKeyNanos = 0;
        indexedDraws = indexedVertices = indexedCorners = indexedEdges = indexedSamples = indexedFullSamples = 0;
        indexedTriangles = indexedSortKeys = 0;
        pehkuiGetHits = pehkuiGetMisses = pehkuiScaleHits = pehkuiScaleNegHits = pehkuiScaleStores = pehkuiTickSkips = 0;
        tickGuardCalls = 0;
        biomeGuardSkipped = biomeGuardSectionSkipped = biomeGuardFallthrough = biomeGuardIncompat = 0;
        heldItemBulkQuads = heldItemFallbackQuads = 0;
    }

    @Name("awake.RenderWork")
    @Category("Epic Fight Awake")
    @StackTrace(false)
    private static final class RenderWork extends Event {
        @Timespan long windowNanos;
        int frames;
        int limitedFrames;
        long streamDraws;
        long streamFallbacks;
        long geometryHits;
        int layoutPeak;
        long layoutHits, layoutCaptures, layoutEvictions, layoutChanges, layoutDynamic, layoutOversize, layoutInvalid;
        long bulkUnavailable, bulkConsumer, bulkFormat;
        long skinDraws;
        @Timespan long skinNanos;
        long vertexHits;
        long vertexMisses;
        long paletteJoints;
        long cpuBypasses;
        long fullPoses;
        @Timespan long poseNanos;
        long eligiblePoseSamples;
        @Timespan long eligiblePoseNanos;
        long reusedPoses;
        long walkPoseSamples;
        long walkPoseReuses;
        long gpuDraws;
        long gpuFallbacks;
        long feedbackDraws;
        long feedbackFallbacks;
        long reusedSortCenters;
        long skippedTrims;
        long uploadedMatrices;
        long retainedMatrices;
        long reusedPositions;
        long reusedNormals;
        long reusedUniforms;
        long retainedBodyHits;
        long retainedBodyBuilds;
        long retainedBodyBypasses;
        long retainedBodyConflicts;
        long lightweightMobs;
        long armorPassHits;
        long armorPassBuilds;
        long armorPassBypasses;
        long atlasUvHits;
        long atlasUvBuilds;
        long atlasDraws;
        long trimLookupHits;
        long trimLookupMisses;
        long compiledSkinDraws;
        long interpolatedPoses;
        long bulkDraws;
        long bulkCorners;
        long bulkFallbacks;
        long itemQuads;
        long itemDelegateQuads;
        long liveItemKeys;
        long itemKeyLookups;
        long itemKeySamples;
        @Timespan long itemKeyNanos;
        long indexedDraws;
        long indexedVertices;
        long indexedCorners;
        long indexedEdges;
        long indexedSamples;
        long indexedFullSamples;
        long indexedTriangles;
        long indexedSortKeys;
        long pehkuiGetHits, pehkuiGetMisses, pehkuiScaleHits, pehkuiScaleNegHits, pehkuiScaleStores, pehkuiTickSkips;
        long tickGuardCalls;
        long biomeGuardSkipped, biomeGuardSectionSkipped, biomeGuardFallthrough, biomeGuardIncompat;
        long heldItemBulkQuads, heldItemFallbackQuads;
    }

    @Name("awake.SortedTriangles")
    @Category("Epic Fight Awake")
    @StackTrace(false)
    private static final class SortedTriangles extends Event {
        String renderType;
        long batches;
        long triangles;
        @Timespan long windowNanos;
    }

    @Name("awake.ComputeOutputRelease")
    @Category("Epic Fight Awake")
    @StackTrace(false)
    private static final class ComputeOutputRelease extends Event {
        boolean liveBefore;
        boolean liveAfter;
    }
}
