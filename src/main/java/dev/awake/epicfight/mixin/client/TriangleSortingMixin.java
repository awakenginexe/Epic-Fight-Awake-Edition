// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.TriangleCenter;
import dev.awake.epicfight.client.TriangleOrder;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

@Mixin(value = BufferBuilder.class, remap = false, priority = 1100)
abstract class TriangleSortingMixin implements TriangleCenter.SortScope {
    @Accessor(value = "buffer", remap = true) abstract ByteBuffer awake$tsBuffer();
    @Accessor(value = "nextElementByte", remap = true) abstract int awake$tsNextElementByte();
    @Accessor(value = "vertices", remap = true) abstract int awake$tsVertices();
    @Accessor(value = "format", remap = true) abstract VertexFormat awake$tsFormat();
    @Accessor(value = "mode", remap = true) abstract VertexFormat.Mode awake$tsMode();
    @Accessor(value = "renderedBufferPointer", remap = true) abstract int awake$tsRenderedBufferPointer();
    @Accessor(value = "sortingPoints", remap = true) abstract Vector3f[] awake$tsSortingPoints();
    @Accessor(value = "sortingPoints", remap = true) abstract void awake$tsSetSortingPoints(Vector3f[] points);
    @Accessor(value = "sorting", remap = true) abstract VertexSorting awake$tsSorting();
    @Accessor(value = "sorting", remap = true) abstract void awake$tsSetSorting(VertexSorting sorting);
    @Accessor(value = "indexOnly", remap = true) abstract boolean awake$tsIndexOnly();

    @Unique private static final Vector3f[] AWAKE_DIRECT_SORT = new Vector3f[0];
    @Unique private TriangleCenter.Scratch awake$centers;
    @Unique private boolean awake$withinStockSort;
    @Unique private boolean awake$directSort;

    @Inject(method = {"setQuadSorting", "m_277127_"}, at = @At("HEAD"))
    private void awake$keepPointsForCustomSort(VertexSorting nextSorting, CallbackInfo callback) {
        if (RenderStats.ENABLED) RenderStats.observeSorter(nextSorting);
        if (awake$directSort && nextSorting != awake$tsSorting() && !(nextSorting instanceof TriangleOrder)) {
            awake$materializeDirectPoints(false);
        }
        if (awake$centers != null && nextSorting != VertexSorting.DISTANCE_TO_ORIGIN && !(nextSorting instanceof TriangleOrder)) {
            awake$centers.detach();
        }
    }

    @Override public void awake$beginSortCenters() {
        if (awake$centers == null) awake$centers = new TriangleCenter.Scratch();
        awake$centers.begin();
        awake$withinStockSort = true;
    }

    @Override public void awake$endSortCenters() {
        if (RenderStats.ENABLED) RenderStats.reusedSortCenters(awake$centers.reused());
        awake$withinStockSort = false;
    }

    @Inject(method = "makeTrianglesSortingPoints()[Lorg/joml/Vector3f;", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$deferDirectTriangleCenters(CallbackInfoReturnable<Vector3f[]> callback) {
        VertexFormat format = awake$tsFormat();
        ByteBuffer buffer = awake$tsBuffer();
        if (!awake$withinStockSort || !(awake$tsSorting() instanceof TriangleOrder) || awake$tsIndexOnly()
                || awake$tsMode() != VertexFormat.Mode.TRIANGLES || format != DefaultVertexFormat.NEW_ENTITY
                || buffer == null || !buffer.isDirect() || buffer.order() != ByteOrder.nativeOrder()) {
            return;
        }
        int stride = format.getVertexSize();
        int count = awake$tsVertices() / 3;
        if (stride >= 12 && (stride & 3) == 0 && count >= 0 && count <= TriangleOrder.MAX_TRIANGLES
                && (long) awake$tsRenderedBufferPointer() + (long) count * 3L * stride <= buffer.capacity()) {
            awake$directSort = true;
            callback.setReturnValue(AWAKE_DIRECT_SORT);
        }
    }

    @Inject(method = "putSortedTriangleIndices", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$writeDirectTriangleIndices(VertexFormat.IndexType indexType, CallbackInfo callback) {
        Vector3f[] sortingPoints = awake$tsSortingPoints();
        if (!awake$directSort && sortingPoints != AWAKE_DIRECT_SORT) return;
        awake$directSort = false;
        if (sortingPoints == AWAKE_DIRECT_SORT) {
            VertexFormat format = awake$tsFormat();
            ByteBuffer buffer = awake$tsBuffer();
            if (awake$tsSorting() instanceof TriangleOrder order && !awake$tsIndexOnly()
                    && awake$tsMode() == VertexFormat.Mode.TRIANGLES && format == DefaultVertexFormat.NEW_ENTITY
                    && buffer != null && buffer.isDirect()
                    && order.sortAndWriteDirect(buffer, awake$tsRenderedBufferPointer(), awake$tsNextElementByte(),
                            awake$tsVertices() / 3, format.getVertexSize(), indexType)) {
                callback.cancel();
                return;
            }
            // Non-finite depth or unexpected layout: materialize real centers and fall back to DISTANCE_TO_ORIGIN.
            awake$materializeDirectPoints(true);
        }
    }

    @Inject(method = {"getSortState", "m_166770_"}, at = @At("HEAD"))
    private void awake$keepSavedPoints(CallbackInfoReturnable<BufferBuilder.SortState> callback) {
        if (awake$centers != null) awake$centers.detach();
        if (awake$directSort || awake$tsSortingPoints() == AWAKE_DIRECT_SORT) {
            awake$materializeDirectPoints(true);
        }
    }

    @Inject(method = {"restoreSortState", "m_166775_"}, at = @At("HEAD"))
    private void awake$clearDirectOnRestore(BufferBuilder.SortState state, CallbackInfo callback) {
        awake$directSort = false;
    }

    @Inject(method = {"reset", "m_231178_", "discard", "m_85730_"}, at = @At("RETURN"))
    private void awake$clearDirectOnReset(CallbackInfo callback) {
        awake$directSort = false;
    }

    // This method is added to BufferBuilder by Epic Fight's MixinBufferBuilder.
    @Redirect(method = "makeTrianglesSortingPoints()[Lorg/joml/Vector3f;", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;getOriginQuadCenter(FFFFFFFFF)Lorg/joml/Vector3f;"), require = 0)
    private Vector3f awake$sortCenter(BufferBuilder builder, float x0, float y0, float z0,
                                      float x1, float y1, float z1, float x2, float y2, float z2) {
        Vector3f point = awake$withinStockSort ? awake$centers.take() : new Vector3f();
        return TriangleCenter.sortingPoint(point, x0, y0, z0, x1, y1, z1, x2, y2, z2);
    }

    @Unique private void awake$materializeDirectPoints(boolean resetSorter) {
        awake$directSort = false;
        if (awake$tsSortingPoints() == AWAKE_DIRECT_SORT) {
            ByteBuffer buffer = awake$tsBuffer();
            VertexFormat format = awake$tsFormat();
            if (!awake$tsIndexOnly() && buffer != null && buffer.isDirect() && format != null) {
                awake$tsSetSortingPoints(TriangleOrder.materializeCenters(buffer, awake$tsRenderedBufferPointer(),
                        awake$tsVertices() / 3, format.getVertexSize()));
            } else {
                awake$tsSetSortingPoints(null);
            }
        }
        if (resetSorter && awake$tsSorting() instanceof TriangleOrder) {
            awake$tsSetSorting(VertexSorting.DISTANCE_TO_ORIGIN);
        }
    }
}
