// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.world.entity.LivingEntity;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

/**
 * Render-thread per-entity render scope avoiding repeated {@code isMirrorMode},
 * {@code TemplateRig.isSlim}, and {@code System.currentTimeMillis} calls within one render pass.
 */
public final class RenderEntityScope {
    public static final class Frame {
        Frame previous;
        LivingEntity entity;
        LivingEntityPatch<?> patch;
        SyncedModelLayerFastPath.BatchFrame batchAtEntry;
        boolean mirrorChecked;
        int slimState = -1;
        long nowMs;
        boolean hasNowMs;

        void reset(Frame previous, LivingEntity entity, LivingEntityPatch<?> patch) {
            this.previous = previous;
            this.entity = entity;
            this.patch = patch;
            this.batchAtEntry = SyncedModelLayerFastPath.currentBatch();
            this.mirrorChecked = false;
            this.slimState = -1;
            this.nowMs = 0L;
            this.hasNowMs = false;
        }

        void clear() {
            this.previous = null;
            this.entity = null;
            this.patch = null;
            this.batchAtEntry = null;
            this.mirrorChecked = false;
            this.slimState = -1;
            this.nowMs = 0L;
            this.hasNowMs = false;
        }
    }

    private static final int MAX_POOL = 8;
    private static final Frame[] POOL = new Frame[MAX_POOL];
    private static int poolSize;
    private static Frame current;

    static {
        ClientLifecycle.onDisconnectOrUnload(RenderEntityScope::clearAll);
    }

    private RenderEntityScope() {}

    public static Frame enter(LivingEntity entity, LivingEntityPatch<?> patch) {
        Frame previous = current;
        Frame frame = poolSize > 0 ? POOL[--poolSize] : new Frame();
        if (poolSize >= 0) POOL[poolSize] = null;
        frame.reset(previous, entity, patch);
        current = frame;
        return previous;
    }

    public static void exit(Frame previous) {
        Frame frame = current;
        current = previous;
        SyncedModelLayerFastPath.BatchFrame target = null;
        if (frame != null) {
            target = frame.batchAtEntry;
            frame.clear();
            if (poolSize < MAX_POOL) {
                POOL[poolSize++] = frame;
            }
        }
        SyncedModelLayerFastPath.unwindTo(target);
    }

    public static void clearAll() {
        current = null;
        for (int i = 0; i < poolSize; i++) {
            POOL[i] = null;
        }
        poolSize = 0;
    }

    public static boolean isMirrorChecked(LivingEntityPatch<?> patch) {
        Frame frame = current;
        return frame != null && frame.patch == patch && frame.mirrorChecked;
    }

    public static void markMirrorChecked(LivingEntityPatch<?> patch) {
        Frame frame = current;
        if (frame != null && frame.patch == patch) {
            frame.mirrorChecked = true;
        }
    }

    public static int cachedSlim(LivingEntity entity) {
        Frame frame = current;
        return frame != null && frame.entity == entity ? frame.slimState : -1;
    }

    public static void cacheSlim(LivingEntity entity, boolean slim) {
        Frame frame = current;
        if (frame != null && frame.entity == entity) {
            frame.slimState = slim ? 1 : 0;
        }
    }

    public static long nowMs() {
        Frame frame = current;
        if (frame == null) return System.currentTimeMillis();
        if (!frame.hasNowMs) {
            frame.nowMs = System.currentTimeMillis();
            frame.hasNowMs = true;
        }
        return frame.nowMs;
    }
}
