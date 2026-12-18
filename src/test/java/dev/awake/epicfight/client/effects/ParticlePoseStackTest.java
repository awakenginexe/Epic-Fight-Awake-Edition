// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.effects;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParticlePoseStackTest {
    @Test
    void resetsTransformsAndProtectsAnActiveStack() {
        PoseStack first = ParticlePoseStack.acquire();
        first.translate(1, 2, 3);
        assertSame(first, ParticlePoseStack.acquire());
        assertEquals(new Matrix4f(), first.last().pose());
        first.pushPose();
        first.translate(4, 0, 0);
        PoseStack nested = ParticlePoseStack.acquire();
        assertNotSame(first, nested);
        assertEquals(4, first.last().pose().m30());
        assertEquals(new Matrix4f(), nested.last().pose());
    }
}
