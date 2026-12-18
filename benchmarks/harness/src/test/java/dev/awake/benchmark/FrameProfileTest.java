// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static dev.awake.benchmark.FrameProfile.*;
import static org.junit.jupiter.api.Assertions.*;

class FrameProfileTest {
    @Test void nestedTimeIsExclusiveAndUnbalancedFramesAreMarked(@TempDir Path dir) throws Exception {
        frame(0);
        TICK.enterAt(2);
        ENTITIES.enterAt(4);
        weapon();
        ENTITIES.leaveAt(7);
        TICK.leaveAt(10);
        frame(12);
        MODEL.enterAt(14);
        TICK.leaveAt(15);
        frame(16);
        frame(24);
        write(dir);
        var rows = Files.readAllLines(dir.resolve("profile.csv"));
        assertTrue(rows.get(1).matches("1,-?[0-9]+,4,0,0,5,1,0,3,1,1,.*"));
        assertTrue(rows.get(2).startsWith("0,"));
        assertTrue(rows.get(3).matches("1,-?[0-9]+,8,0,0,.*"));
        assertEquals(4, rows.size());
    }

    @Test void rendererSubScopesRecordExclusiveTimesAndCalls(@TempDir Path dir) throws Exception {
        frame(0);
        EPIC.enterAt(1);
        PREPARE.enterAt(2);
        PREPARE.leaveAt(4);
        POSE.enterAt(4);
        POSE.leaveAt(7);
        PREPARE.enterAt(7);
        PREPARE.leaveAt(9);
        SKIN.enterAt(9);
        SKIN.leaveAt(14);
        PACK.enterAt(14);
        PACK.leaveAt(17);
        LAYERS.enterAt(17);
        ARMOR.enterAt(18);
        ARMOR.leaveAt(21);
        LAYERS.leaveAt(22);
        SORT.enterAt(22);
        SORT.leaveAt(25);
        EPIC.leaveAt(26);
        frame(30);
        write(dir);
        var rows = Files.readAllLines(dir.resolve("profile.csv"));
        assertEquals(2, rows.size());
        String[] headers = rows.get(0).split(",");
        String[] vals = rows.get(1).split(",");
        assertEquals("1", vals[0]);
        assertEquals(headers.length, vals.length);
        assertScope(headers, vals, OTHER, 5, 0);
        assertScope(headers, vals, EPIC, 2, 1);
        assertScope(headers, vals, POSE, 3, 1);
        assertScope(headers, vals, SKIN, 5, 1);
        assertScope(headers, vals, PACK, 3, 1);
        assertScope(headers, vals, SORT, 3, 1);
        assertScope(headers, vals, LAYERS, 2, 1);
        assertScope(headers, vals, ARMOR, 3, 1);
        assertScope(headers, vals, PREPARE, 4, 2);
    }

    private static void assertScope(String[] headers, String[] vals, FrameProfile scope, long expectedNs, long expectedCalls) {
        String prefix = scope.name() + "_";
        int nsIdx = -1, callsIdx = -1;
        for (int i = 0; i < headers.length; i++) {
            if (headers[i].equals(prefix + "ns")) nsIdx = i;
            else if (headers[i].equals(prefix + "calls")) callsIdx = i;
        }
        assertTrue(nsIdx >= 0 && callsIdx >= 0, "Missing columns for " + scope);
        assertEquals(Long.toString(expectedNs), vals[nsIdx], scope + " ns");
        assertEquals(Long.toString(expectedCalls), vals[callsIdx], scope + " calls");
    }
}
