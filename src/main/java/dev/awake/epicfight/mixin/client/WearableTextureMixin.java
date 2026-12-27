// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.LayerFastPath;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;

import java.util.Locale;

@Mixin(value = WearableItemLayer.class, remap = false)
abstract class WearableTextureMixin {
    @Redirect(method = "getArmorResource", at = @At(value = "INVOKE",
            target = "Ljava/lang/String;format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"))
    private static String awake$formatArmorResource(Locale locale, String format, Object[] args) {
        return LayerFastPath.formatArmorResource(locale, format, args);
    }

    @Redirect(method = "withEpicFightOverride", at = @At(value = "INVOKE",
            target = "Ljava/lang/String;format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"))
    private static String awake$formatArmorTexture(String format, Object[] args) {
        return LayerFastPath.formatArmorTexturePath(format, args);
    }
}
