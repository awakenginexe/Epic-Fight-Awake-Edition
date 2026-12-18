// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class OriginPromptTest {
    static final class Picker extends Screen {
        String origin = "human";
        int presses;

        Picker() { super(Component.empty()); }

        public Holder<?> getCurrentOrigin() {
            // Avoid starting the game registries for a screen test.
            return (Holder<?>) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Holder.class},
                    (proxy, method, args) -> method.getName().equals("is") && ("origins:" + origin).equals(args[0].toString()));
        }

        Button addSelect() {
            return addRenderableWidget(Button.builder(Component.translatable("origins.gui.select"), b -> presses++).build());
        }
    }

    @Test
    void pressesOnlyTheVisibleHumanChoiceOnce() throws Exception {
        Picker picker = new Picker();
        OriginPrompt prompt = new OriginPrompt();
        assertThrows(IllegalStateException.class, () -> prompt.confirmHuman(picker));
        Button first = picker.addSelect();
        first.active = false;
        assertThrows(IllegalStateException.class, () -> prompt.confirmHuman(picker));
        first.active = true;
        picker.origin = "avian";
        assertThrows(IllegalStateException.class, () -> prompt.confirmHuman(picker));
        picker.origin = "human";
        Button duplicate = picker.addSelect();
        assertThrows(IllegalStateException.class, () -> prompt.confirmHuman(picker));
        assertEquals(0, picker.presses);
        duplicate.visible = false;
        prompt.confirmHuman(picker);
        prompt.confirmHuman(picker);
        assertEquals(1, picker.presses);
    }
}
