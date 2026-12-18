// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig.Profile;

final class AdaptiveBudget {
    private final Profile profile;
    private final double targetMs;
    private double filteredMs;
    private int level;
    private int slow;
    private int recovery;

    AdaptiveBudget(Profile profile, double targetMs) {
        this.profile = profile;
        this.targetMs = targetMs;
    }

    void observe(double frameMs, int animatedRenders, boolean constrainedHardware) {
        boolean maximum = profile == Profile.MAXIMUM_PERFORMANCE;
        if (profile != Profile.AUTO && profile != Profile.LOW_END && !maximum) return;
        if (!(frameMs > 0) || frameMs > 250) {
            filteredMs = 0;
            level = slow = recovery = 0;
            return;
        }
        filteredMs = filteredMs == 0 ? frameMs : filteredMs + (frameMs - filteredMs) * 0.125;
        int crowd = constrainedHardware ? 12 : 20;
        int requested = 0;
        if (maximum) {
            if (animatedRenders >= crowd * 2) {
                double threshold = targetMs * (level == 2 ? 0.70 : 0.80);
                requested = filteredMs > threshold ? 2 : 1;
            } else if (animatedRenders >= crowd && filteredMs > targetMs * (level >= 1 ? 0.90 : 1.00)) {
                requested = 1;
            }
        } else if (animatedRenders >= crowd && filteredMs > targetMs * 1.08) {
            requested = animatedRenders >= crowd * 2 && filteredMs > targetMs * 1.5 ? 2 : 1;
        }
        slow = requested > level ? slow + 1 : 0;
        recovery = requested < level ? recovery + 1 : 0;
        if (slow >= 16) {
            level = requested;
            slow = 0;
        } else if (recovery >= 75) {
            level = requested;
            recovery = 0;
        }
    }

    int maxAgeTicks() {
        return switch (profile) {
            case AUTO -> level;
            case MAXIMUM_PERFORMANCE -> 2 + level;
            case LOW_END -> level == 2 ? 3 : 2;
            case BALANCED -> 1;
            case HIGH, ORIGINAL_QUALITY -> 0;
        };
    }

    int distantMobDistance() {
        if (profile != Profile.MAXIMUM_PERFORMANCE) return 0;
        return switch (level) {
            case 1 -> 64;
            case 2 -> 48;
            default -> 0;
        };
    }

    boolean hasRoomForGeometryReuse(int age) {
        return age >= 2 && filteredMs > 0 && filteredMs * 5 <= age * 50.0;
    }

    boolean canInterpolate() { return level > 0 && filteredMs > 0 && filteredMs <= 25.0; }
}
