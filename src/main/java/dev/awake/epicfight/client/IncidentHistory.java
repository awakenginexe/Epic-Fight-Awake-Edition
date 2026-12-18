// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import java.util.Locale;

/** Fixed-size per-second aggregates. Called only on the client render thread. */
final class IncidentHistory {
    private final int[] frames = new int[60], stalls = new int[60];
    private final long[] elapsed = new long[60], worst = new long[60];
    private int next, size, count, stallCount, lowSeconds;
    private long window, previous, max, lastWarning, eligibleSince;
    private long incidents;
    private final String[] recent = new String[8];
    private int recentNext, recentSize;

    String frame(long now, boolean eligible, boolean lowLimit) {
        if (!eligible) { previous = window = eligibleSince = 0; count = stallCount = lowSeconds = 0; max = 0; return null; }
        if (previous == 0) { previous = window = eligibleSince = now; return null; }
        if (now - eligibleSince < 3_000_000_000L) { previous = window = now; return null; }
        long delta = Math.max(0, now - previous); previous = now;
        count++; max = Math.max(max, delta);
        if (delta > 250_000_000L) stallCount++;
        if (now - window < 1_000_000_000L) return null;
        long duration = now - window;
        frames[next] = count; elapsed[next] = duration; worst[next] = max; stalls[next] = stallCount;
        next = (next + 1) % 60; size = Math.min(60, size + 1);
        lowSeconds = !lowLimit && count * 1_000_000_000.0 / duration < 20 ? Math.min(5, lowSeconds + 1) : 0;
        String warning = null;
        if ((stallCount > 0 || lowSeconds >= 5) && (lastWarning == 0 || now - lastWarning >= 30_000_000_000L)) {
            warning = stallCount > 0 ? "severe frame stall" : "sustained low FPS";
            lastWarning = now; incidents++;
            recent[recentNext] = warning + " at " + java.time.Instant.now();
            recentNext = (recentNext + 1) % recent.length; recentSize = Math.min(recentSize + 1, recent.length);
        }
        window = now; count = stallCount = 0; max = 0;
        return warning;
    }

    String incidents() {
        if (recentSize == 0) return "Recent incidents: none";
        StringBuilder out = new StringBuilder("Recent incidents:");
        for (int i = 0; i < recentSize; i++) out.append("\n- ").append(recent[(recentNext - recentSize + i + recent.length) % recent.length]);
        return out.toString();
    }

    String summary() {
        long total = 0, time = 0, peak = 0; int severe = 0;
        for (int i = 0; i < size; i++) { total += frames[i]; time += elapsed[i]; peak = Math.max(peak, worst[i]); severe += stalls[i]; }
        return String.format(Locale.ROOT, "History: %d seconds; average FPS: %s; worst frame: %.1f ms; stalls >250 ms: %d; incidents: %d",
                size, time == 0 ? "unavailable" : String.format(Locale.ROOT, "%.1f", total * 1_000_000_000.0 / time), peak / 1_000_000.0, severe, incidents);
    }
}
