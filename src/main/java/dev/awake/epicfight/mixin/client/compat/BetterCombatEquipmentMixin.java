// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.compat;

import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/**
 * High-priority client anchor on {@code Player} so {@code AwakeMixins.postApply} runs after
 * Better Combat, Quick Skin, and Iron's Lib have merged their {@code getItemBySlot} hooks.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class BetterCombatEquipmentMixin {
}
