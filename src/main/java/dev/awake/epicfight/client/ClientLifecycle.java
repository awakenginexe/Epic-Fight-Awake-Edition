// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.LevelEvent;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Coordinates client-side cache invalidation on disconnect and client level unload. */
public final class ClientLifecycle {
    private static final CopyOnWriteArrayList<Runnable> ACTIONS = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private ClientLifecycle() {}

    /** Register a callback to run on the render thread when disconnecting or unloading a client level. */
    public static void onDisconnectOrUnload(Runnable action) {
        if (action != null) ACTIONS.addIfAbsent(action);
    }

    /** Register Forge bus listeners once on the client distribution. */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) return;
        MinecraftForge.EVENT_BUS.addListener(ClientLifecycle::onClone);
        MinecraftForge.EVENT_BUS.addListener(ClientLifecycle::onLoggingOut);
        MinecraftForge.EVENT_BUS.addListener(ClientLifecycle::onLoggingIn);
        MinecraftForge.EVENT_BUS.addListener(ClientLifecycle::onLevelUnload);
    }

    private static void onClone(ClientPlayerNetworkEvent.Clone event) {
        ClientDiagnostics.transition(event.getOldPlayer().level() == event.getNewPlayer().level()
                ? "player replaced in world" : "dimension changed");
    }

    private static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        OculusOrderFastPath.restoreTrimPhase();
        ClientDiagnostics.transition("joined a world");
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientDiagnostics.transition("left a world");
        dispatchClear();
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) dispatchClear();
    }

    private static void dispatchClear() {
        if (RenderSystem.isOnRenderThread()) {
            runAll();
        } else {
            Minecraft.getInstance().execute(ClientLifecycle::runAll);
        }
    }

    private static void runAll() {
        ClientDiagnostics.resetTiming();
        for (Runnable action : ACTIONS) action.run();
    }

    /** Invoke all registered cleanup callbacks directly in headless unit tests. */
    public static void clearNowForTest() {
        runAll();
    }
}
