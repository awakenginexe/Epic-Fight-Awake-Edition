// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

/** Exposes Epic Fight 20.15.5 hand-switch transition state on {@code ClientAnimator}. */
public interface ClientAnimatorAccess {
    boolean awake$isSwitchingHands();
}
