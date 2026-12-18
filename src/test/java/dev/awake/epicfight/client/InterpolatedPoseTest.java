// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

import static org.junit.jupiter.api.Assertions.*;

class InterpolatedPoseTest {
    @Test
    void advancesSmoothlyAndKeepsUpstreamEndpointsPrivate() {
        InterpolatedPose poses = new InterpolatedPose(1);
        OpenMatrix4f[] output = {new OpenMatrix4f()};
        OpenMatrix4f[] start = {OpenMatrix4f.createTranslation(0, 4, 0)};
        OpenMatrix4f[] end = {OpenMatrix4f.createTranslation(2, 0, 0)};
        poses.start(start);
        poses.end(end);
        assertFalse(poses.constant);
        assertTrue(poses.apply(output, 0.25F));
        assertEquals(0.5F, output[0].m30);
        assertEquals(3.0F, output[0].m31);
        output[0].m30 = 20;
        poses.advance();
        poses.end(new OpenMatrix4f[]{OpenMatrix4f.createTranslation(4, 0, 0)});
        assertTrue(poses.apply(output, 0));
        assertEquals(2.0F, output[0].m30);
        assertTrue(poses.apply(output, 0.5F));
        assertEquals(3.0F, output[0].m30);
        assertTrue(poses.apply(output, 1));
        assertEquals(4.0F, output[0].m30);
    }

    @Test
    void rejectsLargeJointChangesAndNonFiniteEndpoints() {
        InterpolatedPose poses = new InterpolatedPose(1);
        OpenMatrix4f[] start = {new OpenMatrix4f()};
        poses.start(start);
        poses.end(start);
        assertTrue(poses.constant);
        assertTrue(poses.apply(new OpenMatrix4f[1], 0.5F));

        OpenMatrix4f flipped = new OpenMatrix4f();
        flipped.m00 = flipped.m11 = -1;
        poses.end(new OpenMatrix4f[]{flipped});
        assertFalse(poses.apply(new OpenMatrix4f[1], 0.5F));
        flipped.m00 = Float.NaN;
        poses.end(new OpenMatrix4f[]{flipped});
        assertFalse(poses.apply(new OpenMatrix4f[1], 0.5F));
    }

    @Test
    void applyAlwaysPopulatesFreshNonAliasedMatrices() {
        InterpolatedPose poses = new InterpolatedPose(2);
        OpenMatrix4f[] start = {OpenMatrix4f.createTranslation(1, 2, 3), OpenMatrix4f.createTranslation(4, 5, 6)};
        OpenMatrix4f[] end = {OpenMatrix4f.createTranslation(3, 2, 1), OpenMatrix4f.createTranslation(6, 5, 4)};
        poses.start(start);
        poses.end(end);

        OpenMatrix4f[] first = new OpenMatrix4f[2];
        OpenMatrix4f[] second = new OpenMatrix4f[2];
        for (float delta : new float[]{0.0F, 0.5F, 1.0F}) {
            assertTrue(poses.apply(first, delta));
            assertTrue(poses.apply(second, delta));
            for (int i = 0; i < 2; i++) {
                assertNotSame(first[i], second[i]);
                assertNotSame(start[i], first[i]);
                assertNotSame(end[i], first[i]);
                float saved = first[i].m30;
                first[i].m30 = -999;
                assertEquals(saved, second[i].m30);
            }
        }

        // Also check constant-pose branch produces fresh instances every call.
        poses.end(start);
        assertTrue(poses.constant);
        assertTrue(poses.apply(first, 0.5F));
        assertTrue(poses.apply(second, 0.5F));
        assertNotSame(first[0], second[0]);
        first[0].m30 = 777;
        assertEquals(1.0F, second[0].m30);
    }
}
