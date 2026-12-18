// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;

final class OriginPrompt {
    private long deadline;
    boolean requested;

    boolean waiting(Minecraft mc) throws ReflectiveOperationException {
        if (deadline == 0) deadline = System.nanoTime() + 30_000_000_000L;
        if (System.nanoTime() > deadline) throw new IllegalStateException("Origins selection did not finish");
        if (requested) return false;
        if (mc.hasSingleplayerServer() && mc.getOverlay() == null && mc.screen != null
                && mc.screen.getClass().getName().equals("io.github.apace100.origins.screen.ChooseOriginScreen")) {
            confirmHuman(mc.screen);
            System.out.println("[awakebench] requested origins:human");
        }
        return true;
    }

    void confirmHuman(Screen screen) throws ReflectiveOperationException {
        if (requested) return;
        Object origin = screen.getClass().getMethod("getCurrentOrigin").invoke(screen);
        if (!(origin instanceof Holder<?> holder) || !holder.is(ResourceLocation.fromNamespaceAndPath("origins", "human"))) {
            throw new IllegalStateException("Origins did not offer Human as the current selection");
        }
        Button select = null;
        for (var child : screen.children()) {
            if (child instanceof Button button && button.active && button.visible
                    && button.getMessage().getContents() instanceof TranslatableContents label
                    && label.getKey().equals("origins.gui.select")) {
                if (select != null) throw new IllegalStateException("Ambiguous Origins select button");
                select = button;
            }
        }
        if (select == null) throw new IllegalStateException("Missing Origins select button");
        requested = true;
        select.onPress();
    }
}
