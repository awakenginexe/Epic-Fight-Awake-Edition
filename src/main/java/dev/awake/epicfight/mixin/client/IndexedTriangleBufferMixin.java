// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.awake.epicfight.client.RenderStats;
import dev.awake.epicfight.client.TranslucentBatch;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;

@Mixin(value = BufferBuilder.class, remap = false)
abstract class IndexedTriangleBufferMixin implements TranslucentBatch.Buffer {
    @Accessor(value = "buffer", remap = true) abstract ByteBuffer awake$itbBuffer();
    @Accessor(value = "nextElementByte", remap = true) abstract int awake$itbNextElementByte();
    @Accessor(value = "nextElementByte", remap = true) abstract void awake$itbSetNextElementByte(int nextElementByte);
    @Accessor(value = "vertices", remap = true) abstract int awake$itbVertices();
    @Accessor(value = "vertices", remap = true) abstract void awake$itbSetVertices(int vertices);
    @Accessor(value = "format", remap = true) abstract VertexFormat awake$itbFormat();
    @Accessor(value = "renderedBufferPointer", remap = true) abstract int awake$itbRenderedBufferPointer();
    @Accessor(value = "sorting", remap = true) abstract VertexSorting awake$itbSorting();
    @Accessor(value = "sortingPoints", remap = true) abstract Vector3f[] awake$itbSortingPoints();
    @Accessor(value = "sortingPoints", remap = true) abstract void awake$itbSetSortingPoints(Vector3f[] sortingPoints);
    @Accessor(value = "indexOnly", remap = true) abstract boolean awake$itbIndexOnly();
    @Invoker(value = "ensureCapacity", remap = true) abstract void awake$itbEnsureCapacity(int bytes);

    @Unique private static final Vector3f[] AWAKE_EXPLICIT_INDICES = new Vector3f[0];
    @Unique private TranslucentBatch awake$batch;
    @Unique private boolean awake$indexAllowed;

    @Override public void awake$allowIndexedGeometry(boolean allowed) {
        awake$indexAllowed = allowed;
    }

    @Override public boolean awake$canIndexGeometry(int corners) {
        int vertices = awake$itbVertices();
        return awake$indexAllowed && !awake$itbIndexOnly() && awake$itbSortingPoints() == null
                && (awake$batch == null ? vertices <= TranslucentBatch.MAX_CORNERS - corners : awake$batch.fits(vertices, corners));
    }

    @Override public int awake$triangleCount() {
        int vertices = awake$itbVertices();
        return (awake$hasIndices() ? awake$batch.sizeWithTail(vertices) : vertices) / 3;
    }

    @Override public void awake$appendIndexedGeometry(int packed, int[] corners, int count, int[] triangleDepths) {
        if (awake$batch == null) awake$batch = new TranslucentBatch();
        awake$batch.append(awake$itbVertices() - packed, packed, corners, count, triangleDepths);
    }

    @Inject(method = "makeTrianglesSortingPoints", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$deferTriangleCenters(CallbackInfoReturnable<Vector3f[]> callback) {
        if (!awake$hasIndices()) return;
        if (awake$batch.fits(awake$itbVertices(), 0)) callback.setReturnValue(AWAKE_EXPLICIT_INDICES);
        else awake$expandIndices();
    }

    @Inject(method = {"storeRenderedBuffer", "m_231177_"}, at = @At("HEAD"))
    private void awake$prepareExplicitIndices(CallbackInfoReturnable<BufferBuilder.RenderedBuffer> callback) {
        if (!awake$hasIndices()) return;
        int vertices = awake$itbVertices();
        if (!awake$batch.fits(vertices, 0)) {
            awake$expandIndices();
            return;
        }
        awake$batch.finish(vertices);
        awake$itbSetSortingPoints(AWAKE_EXPLICIT_INDICES);
    }

    @Redirect(method = "storeRenderedBuffer", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexFormat$Mode;indexCount(I)I"), require = 0)
    private int awake$countNamedIndices(VertexFormat.Mode mode, int count) {
        return awake$hasIndices() ? awake$batch.size() : mode.indexCount(count);
    }

    @Redirect(method = "m_231177_", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexFormat$Mode;m_166958_(I)I"), require = 0)
    private int awake$countRuntimeIndices(VertexFormat.Mode mode, int count) {
        return awake$hasIndices() ? awake$batch.size() : mode.indexCount(count);
    }

    @Inject(method = "putSortedTriangleIndices", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$writeExplicitIndices(VertexFormat.IndexType type, CallbackInfo callback) {
        if (!awake$hasIndices()) return;
        int groups = awake$batch.writeIndices(awake$itbBuffer(), awake$itbRenderedBufferPointer(),
                awake$itbNextElementByte(), type, awake$itbSorting());
        if (RenderStats.ENABLED) RenderStats.indexedSort(awake$batch.size() / 3, groups);
        callback.cancel();
    }

    @Inject(method = {"getSortState", "m_166770_"}, at = @At("HEAD"))
    private void awake$expandForSavedState(CallbackInfoReturnable<BufferBuilder.SortState> callback) {
        if (awake$hasIndices()) awake$expandIndices();
    }

    @Inject(method = {"restoreSortState", "m_166775_"}, at = @At("HEAD"))
    private void awake$restoreOrdinaryState(BufferBuilder.SortState state, CallbackInfo callback) {
        awake$clearIndices();
    }

    @Inject(method = {"reset", "m_231178_", "discard", "m_85730_"}, at = @At("RETURN"))
    private void awake$resetIndices(CallbackInfo callback) {
        awake$clearIndices();
    }

    @Unique private boolean awake$hasIndices() {
        return awake$batch != null && awake$batch.size() > 0;
    }

    @Unique private void awake$expandIndices() {
        int vertices = awake$itbVertices();
        int expanded = awake$batch.sizeWithTail(vertices);
        int extra = (expanded - vertices) * awake$itbFormat().getVertexSize();
        awake$itbEnsureCapacity(extra);
        ByteBuffer buffer = awake$itbBuffer();
        int renderedBufferPointer = awake$itbRenderedBufferPointer();
        if (awake$itbSortingPoints() != null) {
            awake$itbSetSortingPoints(awake$itbSorting() == null ? null
                    : awake$batch.sortingPoints(buffer, renderedBufferPointer, vertices));
        }
        awake$batch.expand(buffer, renderedBufferPointer, vertices);
        awake$itbSetVertices(expanded);
        awake$itbSetNextElementByte(awake$itbNextElementByte() + extra);
        awake$clearIndices();
    }

    @Unique private void awake$clearIndices() {
        awake$indexAllowed = false;
        if (awake$batch != null) awake$batch.reset();
    }
}
