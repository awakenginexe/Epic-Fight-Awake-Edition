// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeEdition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import yesman.epicfight.client.ClientEngine;
import yesman.epicfight.client.world.capabilites.entitypatch.player.LocalPlayerPatch;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.api.animation.LivingMotions;

import java.util.Locale;

@Mod.EventBusSubscriber(modid = AwakeEdition.ID, value = Dist.CLIENT)
public final class RenderBudget {
    private static final AwakeConfig CONFIG = AwakeConfig.INSTANCE;
    private static final boolean TRACK_BUDGET = CONFIG.idleLod || CONFIG.distantArmorTrims || CONFIG.distantMobRenderer;
    private static final AdaptiveBudget BUDGET = new AdaptiveBudget(CONFIG.profile, CONFIG.targetFrameMs);
    private static ClientLevel world;
    private static Entity lockedTarget;
    private static boolean rendering;
    private static Boolean constrained;
    private static long lastFrame;
    private static int renders;

    private RenderBudget() {}

    @SubscribeEvent
    public static void onFrame(TickEvent.RenderTickEvent event) {
        if (!TRACK_BUDGET && !RenderStats.ENABLED) return;
        if (event.phase == TickEvent.Phase.END) {
            if (RenderStats.ENABLED && rendering) RenderStats.endFrame(System.nanoTime(), BUDGET.maxAgeTicks());
            rendering = false;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        boolean inWorld = mc.level != null && mc.player != null && mc.screen == null && mc.getOverlay() == null && !mc.isPaused();
        if (world != mc.level || (!inWorld && lastFrame != 0)) {
            world = mc.level;
            IdleRendering.clear();
            if (CONFIG.retainedIdleGeometry) CpuSkinning.clearRetainedGeometry();
            BUDGET.observe(0, 0, false);
            lastFrame = 0;
        }
        rendering = inWorld;
        lockedTarget = null;
        if (rendering && TRACK_BUDGET) {
            if (constrained == null) constrained = detectHardware();
            int previousAge = BUDGET.maxAgeTicks();
            double frameMs = lastFrame == 0 ? 0 : (now - lastFrame) * 1e-6;
            BUDGET.observe(frameMs, renders, constrained);
            if (previousAge != BUDGET.maxAgeTicks()) {
                AwakeConfig.LOGGER.debug("Idle pose budget changed to {} ticks at {} patched renders",
                        BUDGET.maxAgeTicks(), renders);
            }
            if (BUDGET.maxAgeTicks() > 0) {
                LocalPlayerPatch local = EpicFightCapabilities.getEntityPatch(mc.player, LocalPlayerPatch.class);
                if (local != null) lockedTarget = local.getTarget();
            }
        }
        renders = 0;
        lastFrame = rendering ? now : 0;
    }

    static int poseAge(Entity entity) {
        if (!TRACK_BUDGET || frameFor(entity) == 0) return 0;
        renders++;
        return CONFIG.idleLod ? BUDGET.maxAgeTicks() : 0;
    }

    static long frameFor(Entity entity) {
        return rendering && entity.level() == world ? lastFrame : 0;
    }

    static long geometryFrame(Entity entity, int age) {
        return BUDGET.hasRoomForGeometryReuse(age) ? frameFor(entity) : 0;
    }

    static boolean canInterpolate() { return BUDGET.canInterpolate(); }

    static int distantMobDistance(Entity entity) {
        return frameFor(entity) == 0 ? 0 : BUDGET.distantMobDistance();
    }

    static void lightweightMobDraw() {
        renders++;
        if (RenderStats.ENABLED) RenderStats.lightweightMob();
    }

    static boolean focused(Entity entity) {
        return entity == lockedTarget || entity == Minecraft.getInstance().crosshairPickEntity;
    }

    static boolean distant(Entity entity, double blocks) {
        Minecraft mc = Minecraft.getInstance();
        double radius = blocks * blocks;
        return mc.player != entity && mc.player.distanceToSqr(entity) >= radius
                && mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(entity.getX(), entity.getY(), entity.getZ()) >= radius;
    }

    public static boolean omitArmorTrim(LivingEntity entity, LivingEntityPatch<?> patch) {
        if (entity instanceof Player) return false;
        int age = BUDGET.maxAgeTicks();
        if (frameFor(entity) == 0 || age < 3 || !distant(entity, age == 4 ? 24 : 32)) return false;
        var renderer = ClientEngine.getInstance().renderEngine.getEntityRenderer(entity);
        return renderer != null && IdleRendering.eligibleClip(renderer.getClass(), patch, entity, age,
                patch.currentLivingMotion == LivingMotions.WALK) != null;
    }

    private static boolean detectHardware() {
        boolean limited = Runtime.getRuntime().availableProcessors() <= 6 || Runtime.getRuntime().maxMemory() <= 2_200_000_000L;
        try {
            String name = GL11C.glGetString(GL11C.GL_RENDERER);
            String gpu = name == null ? "" : name.toLowerCase(Locale.ROOT);
            limited |= !GL.getCapabilities().OpenGL43 || gpu.contains("llvmpipe") || gpu.contains("uhd graphics")
                    || gpu.contains("iris") && gpu.contains("intel") || gpu.contains("vega 8") || gpu.contains("radeon(tm) graphics");
            AwakeConfig.LOGGER.info("Adaptive idle rendering GPU={}, constrained hardware={}", name, limited);
        } catch (IllegalStateException error) {
            AwakeConfig.LOGGER.debug("No GL capabilities available for the render budget", error);
        }
        return limited;
    }
}
