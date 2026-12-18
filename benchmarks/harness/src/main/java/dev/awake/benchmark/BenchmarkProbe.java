// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod("awake_benchmark")
public final class BenchmarkProbe {
    private ServerTick tick;

    public BenchmarkProbe() {
        if (FMLEnvironment.dist == Dist.CLIENT) new AwakeBenchmark();
        else MinecraftForge.EVENT_BUS.addListener(this::onTick);
    }

    private void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            tick = new ServerTick();
            tick.begin();
        } else if (tick != null) {
            tick.commit();
            tick = null;
        }
    }

    @Name("awake.ServerTick")
    @StackTrace(false)
    private static final class ServerTick extends Event {}
}
