// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

/** Cached dynamic-part check for {@code SkinnedMesh} / {@code RebakedMesh} instances. */
public interface RebakedMeshAccess {
    boolean awake$hasDynamicParts();
}
