// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.effects;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

class AfterimageDirectionsTest {
    @Test
    void reusesTheUnchangedDirectionOrder() {
        assertDoesNotThrow(() -> {
            Class<?> mixin = Class.forName("dev.awake.epicfight.mixin.client.fx.AfterimageDirectionsMixin");
            Method directions = mixin.getDeclaredMethod("awake$directions");
            directions.setAccessible(true);
            Direction[] first = (Direction[]) directions.invoke(null);
            assertArrayEquals(Direction.values(), first);
            assertSame(first, directions.invoke(null));
        });
    }
}
