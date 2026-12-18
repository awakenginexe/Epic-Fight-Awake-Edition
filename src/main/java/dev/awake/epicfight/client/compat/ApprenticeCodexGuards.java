// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.client.StockRenderTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

/**
 * Render-thread fast-path guards for Apprentice Codex 1.0.1 equipment queries:
 * skips Scrollcaster Gauntlet offhand resolution when neither hand holds the gauntlet,
 * and skips Spellcharged Greatsword overcharge server-time resolution for non-greatswords or tagless stacks.
 */
public final class ApprenticeCodexGuards {
    private static final String MOD_ID = "apprenticecodex";
    private static final String MOD_VERSION = "1.0.1";
    private static final String GAUNTLET_BRIDGE =
            "jp.aquafactory.apprenticecodex.compat.epicfight.EpicFightScrollcasterGauntletOffhandBridge";
    private static final String GAUNTLET_ITEM =
            "jp.aquafactory.apprenticecodex.item.scrollcastergauntlet.ScrollcasterGauntlet";
    private static final String GREATSWORD_ITEM =
            "jp.aquafactory.apprenticecodex.item.spellchargedgreatsword.SpellchargedGreatsword";

    private static boolean gauntletChecked;
    private static Class<?> gauntletType;

    private static boolean greatswordChecked;
    private static Class<?> greatswordType;

    private ApprenticeCodexGuards() {}

    public static boolean skipGauntletOffhand(LivingEntityPatch<?> patch) {
        if (!gauntletChecked) {
            gauntletChecked = true;
            gauntletType = verifyGauntlet();
        }
        Class<?> type = gauntletType;
        LivingEntity entity = patch == null ? null : patch.getOriginal();
        if (type == null || entity == null) {
            return false;
        }
        ItemStack mainhand = entity.getMainHandItem();
        ItemStack offhand = entity.getOffhandItem();
        if (mainhand == null || offhand == null) return false;
        return shouldSkipGauntlet(type, mainhand.getItem(), offhand.getItem());
    }

    public static boolean skipOverchargeActive(ItemStack stack) {
        if (!greatswordChecked) {
            greatswordChecked = true;
            greatswordType = verifyGreatsword();
        }
        Class<?> type = greatswordType;
        if (type == null || stack == null) return false;
        if (stack.isEmpty()) return true;
        return shouldSkipOvercharge(type, false, stack.getItem(), stack.hasTag());
    }

    static boolean shouldSkipGauntlet(Class<?> type, Object mainhandItem, Object offhandItem) {
        return type != null && !type.isInstance(mainhandItem) && !type.isInstance(offhandItem);
    }

    static boolean shouldSkipOvercharge(Class<?> type, boolean stackEmpty, Object item, boolean hasTag) {
        return type != null && (stackEmpty || !type.isInstance(item) || !hasTag);
    }

    private static Class<?> verifyGauntlet() {
        try {
            if (!CompatGuards.version(ModList.get(), MOD_ID, MOD_VERSION)) return null;
            ClassLoader loader = ApprenticeCodexGuards.class.getClassLoader();
            Class<?> bridge = Class.forName(GAUNTLET_BRIDGE, false, loader);
            if (!StockRenderTypes.stockHooks(bridge)) return null;
            Class<?> gauntlet = Class.forName(GAUNTLET_ITEM, false, loader);
            AwakeConfig.LOGGER.info("Verified Apprentice Codex Scrollcaster Gauntlet guard");
            return gauntlet;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static Class<?> verifyGreatsword() {
        try {
            if (!CompatGuards.version(ModList.get(), MOD_ID, MOD_VERSION)) return null;
            ClassLoader loader = ApprenticeCodexGuards.class.getClassLoader();
            Class<?> greatsword = Class.forName(GREATSWORD_ITEM, false, loader);
            if (!StockRenderTypes.stockHooks(greatsword)) return null;
            AwakeConfig.LOGGER.info("Verified Apprentice Codex Spellcharged Greatsword overcharge guard");
            return greatsword;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }
}
