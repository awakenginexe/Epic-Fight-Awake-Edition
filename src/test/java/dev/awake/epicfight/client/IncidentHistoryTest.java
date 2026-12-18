// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IncidentHistoryTest {
    @Test void historyIsBoundedAndExcludesInterruptions() {
        IncidentHistory history = new IncidentHistory();
        assertTrue(history.summary().contains("0 seconds"));
        long now = 1;
        history.frame(now, true, false);
        for (int i = 0; i < 70; i++) { now += 1_000_000_000L; history.frame(now, true, true); }
        assertTrue(history.summary().contains("60 seconds"));
        history.frame(now + 10_000_000_000L, false, false);
        history.frame(now + 20_000_000_000L, true, false);
        assertTrue(history.summary().contains("60 seconds"));
    }

    @Test void warningsAreRateLimitedAndRespectFrameLimit() {
        IncidentHistory history = new IncidentHistory();
        long now = 1;
        history.frame(now, true, true);
        for (int i = 0; i < 5; i++) { now += 1_000_000_000L; history.frame(now, true, true); }
        assertTrue(history.summary().contains("incidents: 1")); // severe stalls are independent of the FPS cap
        assertNull(history.frame(now + 1_000_000_000L, true, false));
        assertTrue(history.summary().contains("incidents: 1"));
    }
    @Test void sustainedLowFpsWarnsOnlyWithoutAnIntentionalLimit() {
        IncidentHistory limited = new IncidentHistory(), unlimited = new IncidentHistory();
        long now = 1;
        limited.frame(now, true, true); unlimited.frame(now, true, false);
        String warning = null;
        for (int i = 0; i < 200; i++) {
            now += 60_000_000L;
            assertNull(limited.frame(now, true, true));
            String found = unlimited.frame(now, true, false);
            if (found != null) warning = found;
        }
        assertEquals("sustained low FPS", warning);
        assertTrue(limited.summary().contains("incidents: 0"));
    }

    @Test void oldStallExpiresAndCooldownRecoversAcrossWorldChanges() {
        IncidentHistory history = new IncidentHistory();
        long now = 5_000_000_000_000_000L;
        for (int i = 0; i < 400; i++) history.frame(now += 10_000_000, true, false);
        history.frame(now += 300_000_000, true, false);
        for (int i = 0; i < 100; i++) history.frame(now += 10_000_000, true, false);
        assertTrue(history.summary().contains("worst frame: 300.0"));
        history.frame(now, false, false);
        now += 20_000_000_000L;
        for (int i = 0; i < 6600; i++) history.frame(now += 10_000_000, true, false);
        assertTrue(history.summary().contains("average FPS: 100.0"));
        assertTrue(history.summary().contains("worst frame: 10.0"));
        assertEquals("severe frame stall", history.frame(now + 1_000_000_000, true, false));
        assertTrue(history.summary().contains("incidents: 2"));
    }
}
