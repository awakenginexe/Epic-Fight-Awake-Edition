// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PoseUploadTest {
    @Test
    void uploadsOnlyTheWrittenFloats() {
        assertEquals(16 * 41, PoseUpload.floatCount(0, 41, 16, 16000));
        assertEquals(16 * 3, PoseUpload.floatCount(29, 32, 16, 16000));
        assertEquals(0, PoseUpload.floatCount(29, 29, 16, 16000));
    }

    @Test
    void passesUnexpectedRangesThroughWithTheOriginalLimit() {
        assertEquals(16000, PoseUpload.floatCount(-1, 29, 16, 16000));
        assertEquals(16000, PoseUpload.floatCount(3, 2, 16, 16000));
        assertEquals(16000, PoseUpload.floatCount(999, 1001, 16, 16000));
    }
}
