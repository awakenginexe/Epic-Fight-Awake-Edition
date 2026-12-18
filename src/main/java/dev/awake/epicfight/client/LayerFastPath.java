// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.util.Locale;

/** Helpers for Epic Fight patched entity/armor layer dispatch and decoration fast paths. */
public final class LayerFastPath {
    private static final ClassValue<Boolean> ANONYMOUS = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            return type.isAnonymousClass();
        }
    };

    private static final class DecorationsSupport {
        static final boolean STOCK = StockRenderTypes.stockHooks(EntityDecorations.class);
    }

    public interface DecorationsAccess {
        boolean awake$hasColors();
        boolean awake$hasLights();
        boolean awake$hasOverlay();
        boolean awake$hasDecorationOverlays();
    }

    private LayerFastPath() {}

    public static boolean isAnonymous(Class<?> type) {
        return ANONYMOUS.get(type);
    }

    public static boolean stockDecorations() {
        return DecorationsSupport.STOCK;
    }

    public static String formatArmorResource(Locale locale, String format, Object[] args) {
        if (args != null) {
            if ("_%s".equals(format) && args.length == 1) {
                return "_" + args[0];
            }
            if ("%s:textures/models/armor/%s_layer_%d%s.png".equals(format) && args.length == 4) {
                return args[0] + ":textures/models/armor/" + args[1] + "_layer_" + args[2] + args[3] + ".png";
            }
        }
        return String.format(locale, format, args);
    }

    public static String formatArmorTexturePath(String format, Object[] args) {
        if ("%s/epicfight/%s".equals(format) && args != null && args.length == 2) {
            return args[0] + "/epicfight/" + args[1];
        }
        return String.format(format, args);
    }
}
