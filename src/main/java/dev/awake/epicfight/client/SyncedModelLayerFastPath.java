// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import yesman.epicfight.api.client.model.rebake.VanillaPartCapture;
import yesman.epicfight.api.client.model.rebake.VanillaPoseSync;

import java.util.Deque;
import java.util.List;

/**
 * Zero-allocation helpers for {@code SyncedModelLayer}: per-layer identity key caching,
 * fast {@code WornRebaker} status checks, and batched vanilla part-space {@code PoseStack} pushes.
 */
public final class SyncedModelLayerFastPath {
    public enum Status {
        SKIP,
        NEED_BAKE,
        CACHED
    }

    @FunctionalInterface
    public interface StatusLookup {
        Status check(String key, long nowMs);
    }

    public interface KeyCache {
        String awake$baseKey();
        void awake$setBaseKey(String key);
        String awake$slimKey();
        void awake$setSlimKey(String key);
    }

    public interface PoseStackDepth {
        Deque<PoseStack.Pose> awake$poseStack();
    }

    public static final class BatchFrame {
        BatchFrame previous;
        PoseStack stack;
        List<? extends RenderLayer<?, ?>> renderLayers;
        boolean active;
        int savedDepth;
        final Matrix4f origPose = new Matrix4f();
        final Matrix3f origNormal = new Matrix3f();
        final Matrix4f savedPose = new Matrix4f();
        final Matrix3f savedNormal = new Matrix3f();

        void reset(BatchFrame previous, PoseStack stack, List<? extends RenderLayer<?, ?>> renderLayers) {
            this.previous = previous;
            this.stack = stack;
            this.renderLayers = renderLayers;
            this.active = false;
            this.savedDepth = 0;
        }

        void clear() {
            this.previous = null;
            this.stack = null;
            this.renderLayers = null;
            this.active = false;
            this.savedDepth = 0;
        }
    }

    private static volatile StatusLookup statusLookup;
    private static final int MAX_POOL = 8;
    private static final BatchFrame[] POOL = new BatchFrame[MAX_POOL];
    private static int poolSize;
    private static BatchFrame current;

    static {
        ClientLifecycle.onDisconnectOrUnload(SyncedModelLayerFastPath::resetBatches);
    }

    private SyncedModelLayerFastPath() {}

    public static void registerLookup(StatusLookup lookup) {
        statusLookup = lookup;
    }

    public static boolean hasLookup() {
        return statusLookup != null;
    }

    public static Status lookup(String key, long nowMs) {
        StatusLookup fn = statusLookup;
        return fn == null ? Status.NEED_BAKE : fn.check(key, nowMs);
    }

    public static String layerKey(RenderLayer<?, ?> layer, boolean slim) {
        if ((Object) layer instanceof KeyCache cache) {
            String base = cache.awake$baseKey();
            if (base == null) {
                base = formatBaseKey(layer.getClass().getName(), System.identityHashCode(layer));
                cache.awake$setBaseKey(base);
            }
            if (!slim) return base;
            String slimKey = cache.awake$slimKey();
            if (slimKey == null) {
                slimKey = base + "#slim";
                cache.awake$setSlimKey(slimKey);
            }
            return slimKey;
        }
        String base = formatBaseKey(layer.getClass().getName(), System.identityHashCode(layer));
        return slim ? base + "#slim" : base;
    }

    static String formatBaseKey(String className, int identityHash) {
        return "layer/" + className + "@" + Integer.toHexString(identityHash);
    }

    public static BatchFrame currentBatch() {
        return current;
    }

    public static List<? extends RenderLayer<?, ?>> currentRenderLayers() {
        return current != null ? current.renderLayers : null;
    }

    public static BatchFrame beginBatch(PoseStack stack) {
        return beginBatch(stack, null);
    }

    public static BatchFrame beginBatch(PoseStack stack, List<? extends RenderLayer<?, ?>> renderLayers) {
        BatchFrame prev = current;
        BatchFrame frame = poolSize > 0 ? POOL[--poolSize] : new BatchFrame();
        if (poolSize >= 0) POOL[poolSize] = null;
        frame.reset(prev, stack, renderLayers);
        current = frame;
        return prev;
    }

    public static boolean enterPartSpace(PoseStack stack) {
        BatchFrame frame = current;
        if (frame == null || frame.stack != stack) {
            stack.pushPose();
            VanillaPoseSync.pushPartSpace(stack);
            return false;
        }
        if (!frame.active) {
            PoseStack.Pose last = stack.last();
            frame.origPose.set(last.pose());
            frame.origNormal.set(last.normal());
            last.pose().translate(0.0F, VanillaPartCapture.MODEL_Y_OFFSET, 0.0F);
            last.pose().scale(-1.0F, -1.0F, 1.0F);
            last.normal().scale(-1.0F, -1.0F, 1.0F);
            frame.savedDepth = stackDepth(stack);
            frame.savedPose.set(last.pose());
            frame.savedNormal.set(last.normal());
            frame.active = true;
        }
        return true;
    }

    public static void restoreAfterFallback(PoseStack stack, boolean batched) {
        if (!batched) {
            stack.popPose();
            return;
        }
        BatchFrame frame = current;
        if (frame == null || frame.stack != stack || !frame.active) {
            return;
        }
        int depth = stackDepth(stack);
        if (depth >= 0) {
            while (depth > frame.savedDepth) {
                stack.popPose();
                depth--;
            }
            if (depth < frame.savedDepth) {
                frame.active = false;
                return;
            }
        }
        PoseStack.Pose last = stack.last();
        last.pose().set(frame.savedPose);
        last.normal().set(frame.savedNormal);
    }

    public static void flushBatch(PoseStack stack) {
        BatchFrame frame = current;
        if (frame == null || frame.stack != stack || !frame.active) {
            return;
        }
        flushFrame(frame);
    }

    public static void endCurrentBatch() {
        BatchFrame frame = current;
        if (frame == null) {
            return;
        }
        current = frame.previous;
        if (frame.active) {
            flushFrame(frame);
        }
        frame.clear();
        if (poolSize < MAX_POOL) {
            POOL[poolSize++] = frame;
        }
    }

    public static void endBatch(BatchFrame previous) {
        unwindTo(previous);
    }

    public static void unwindTo(BatchFrame target) {
        if (current == target) {
            return;
        }
        if (target != null) {
            BatchFrame probe = current;
            while (probe != null && probe != target) {
                probe = probe.previous;
            }
            if (probe != target) {
                return;
            }
        }
        while (current != target) {
            endCurrentBatch();
        }
    }

    public static void unwindIncluding(BatchFrame owned) {
        if (owned == null) {
            return;
        }
        BatchFrame probe = current;
        while (probe != null) {
            if (probe == owned) {
                unwindTo(owned.previous);
                return;
            }
            probe = probe.previous;
        }
    }

    public static void resetBatches() {
        current = null;
        for (int i = 0; i < poolSize; i++) {
            POOL[i] = null;
        }
        poolSize = 0;
    }

    private static void flushFrame(BatchFrame frame) {
        PoseStack stack = frame.stack;
        frame.active = false;
        int depth = stackDepth(stack);
        if (depth >= 0) {
            while (depth > frame.savedDepth) {
                stack.popPose();
                depth--;
            }
            if (depth < frame.savedDepth) {
                return;
            }
        }
        PoseStack.Pose last = stack.last();
        last.pose().set(frame.origPose);
        last.normal().set(frame.origNormal);
    }

    private static int stackDepth(PoseStack stack) {
        return (Object) stack instanceof PoseStackDepth depth ? depth.awake$poseStack().size() : -1;
    }
}
