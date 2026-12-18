// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

public final class PoseUpload {
    private PoseUpload() {}

    public static int floatCount(int first, int end, int components, int limit) {
        if (first < 0 || end < first || components <= 0 || end > limit / components) return limit;
        return (end - first) * components;
    }
}
