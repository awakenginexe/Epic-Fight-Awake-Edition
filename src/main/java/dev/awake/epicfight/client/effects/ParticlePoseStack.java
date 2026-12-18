// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.effects;

import com.mojang.blaze3d.vertex.PoseStack;

public final class ParticlePoseStack {
    private static final ThreadLocal<PoseStack> POSES = ThreadLocal.withInitial(PoseStack::new);

    private ParticlePoseStack() {}

    public static PoseStack acquire() {
        PoseStack stack = POSES.get();
        if (!stack.clear()) {
            stack = new PoseStack();
            POSES.set(stack);
        }
        stack.setIdentity();
        return stack;
    }
}
