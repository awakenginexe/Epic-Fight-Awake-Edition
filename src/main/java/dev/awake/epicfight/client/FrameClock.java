// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeEdition;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Frame number for transient draw slots and upload fences. */
@Mod.EventBusSubscriber(modid = AwakeEdition.ID, value = Dist.CLIENT)
public final class FrameClock {
    private static int frame;

    private FrameClock() {}

    @SubscribeEvent
    public static void onFrame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) frame++;
        else if (AwakeConfig.INSTANCE.reuseDisplayRecipes) DisplayRecipes.endFrame();
    }

    static int frame() {
        return frame;
    }

    /** Lets tests and kernels that run outside the event bus move to a new frame. */
    static void advance() {
        frame++;
    }
}
