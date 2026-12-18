// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeConfig.ComputeSkinning;
import dev.awake.epicfight.AwakeConfig.Profile;
import dev.awake.epicfight.AwakeConfig.TransformFeedbackSkinning;
import dev.awake.epicfight.AwakeEdition;
import dev.awake.epicfight.client.BackendSelector.Backend;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11C;
import yesman.epicfight.client.renderer.shader.compute.loader.ComputeShaderProvider;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Decides which skinning backend Awake uses. Compatibility checks and the GPU class pick a starting backend.
 * In auto mode {@link BackendSelector} then confirms it against measured frame times.
 * Epic Fight's own {@code use_compute_shader} flag is never written: Epic Fight saves that static
 * back to its config file, so an override there would become the player's setting.
 */
@Mod.EventBusSubscriber(modid = AwakeEdition.ID, value = Dist.CLIENT)
public final class ComputePolicy {
    public enum GpuClass { DISCRETE, INTEGRATED, SOFTWARE, UNKNOWN }

    /** Starting backend, whether to calibrate it, and how much faster the alternative must be to replace it. */
    public record Plan(Backend prior, Backend alternative, double margin, String reason) {
        public boolean calibrate() { return prior != alternative; }
    }

    // Radeon RX 5xx-7xxx and Pro W/WX cards. APUs ("Radeon Graphics", "Vega 8", "780M") never match.
    private static final Pattern AMD_DISCRETE = Pattern.compile("\\brx\\s*\\d{3,4}|radeon\\s+pro\\s+w", Pattern.CASE_INSENSITIVE);
    private static final Pattern AMD_INTEGRATED = Pattern.compile("graphics|vega|\\b\\d{3}m\\b", Pattern.CASE_INSENSITIVE);
    // Arc A/B-series cards. "Arc(TM) Graphics" and "Arc(TM) 140V" are integrated.
    private static final Pattern INTEL_DISCRETE = Pattern.compile("\\barc(\\(tm\\))?\\s+(pro\\s+)?[ab]\\d{2,3}\\b", Pattern.CASE_INSENSITIVE);

    /** True only while the world is rendering, so GUI entity previews and the first-person hand stay on the CPU path. */
    private static boolean levelPass;
    private static boolean loggedEpicFightFlag;
    private static BackendSelector selector; // null until the first world draw. Render thread only.
    private static long lastFrame;
    private static int draws;

    private ComputePolicy() {}

    public static boolean inWorldPass() { return levelPass; }

    /** Render thread only. */
    public static Backend backend(boolean epicFightFlag) {
        var config = AwakeConfig.INSTANCE;
        if (config.forceCpu) return Backend.CPU;
        if (epicFightFlag) {
            if (!loggedEpicFightFlag) {
                loggedEpicFightFlag = true;
                AwakeConfig.LOGGER.info("Skinning backend: Epic Fight's own compute option takes precedence.");
            }
            return Backend.COMPUTE;
        }
        if (!levelPass || (config.computeSkinning == ComputeSkinning.OFF
                && config.transformFeedbackSkinning == TransformFeedbackSkinning.OFF)) return Backend.CPU;
        if (selector == null) selector = plan(config);
        return selector.current();
    }

    // Read the existing plan without creating a selector or probing GPU capabilities.
    static String backendSummary() {
        var config = AwakeConfig.INSTANCE;
        if (!config.gpuSafety) return "Epic Fight managed";
        if (config.forceCpu) return "CPU (forced)";
        if (yesman.epicfight.config.ClientConfig.activateComputeShader) return "Epic Fight compute requested";
        if (selector != null) return selector.current().name();
        if (config.computeSkinning == ComputeSkinning.OFF
                && config.transformFeedbackSkinning == TransformFeedbackSkinning.OFF) return "CPU (GPU paths off)";
        return "pending world draw";
    }

    public static boolean comparesBackends() {
        return levelPass && selector != null && selector.comparesBackends();
    }

    public static void recordDraw() {
        if (selector != null && levelPass) draws++;
    }

    public static void reset() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(ComputePolicy::reset);
            return;
        }
        selector = null;
        lastFrame = 0;
        draws = 0;
    }

    @SubscribeEvent
    public static void onFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        levelPass = false;
        if (selector == null) return;
        long now = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        if (lastFrame != 0) {
            boolean eligible = mc.level != null && mc.screen == null && !mc.isPaused() && mc.getOverlay() == null;
            String message = selector.onFrame(now - lastFrame, draws, eligible);
            if (message != null) AwakeConfig.LOGGER.info("Skinning backend: {}", message);
        }
        lastFrame = now;
        draws = 0;
    }

    @SubscribeEvent
    public static void onLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) levelPass = true;
        else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) levelPass = false;
    }

    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Pre event) {
        levelPass = false;
    }

    private static BackendSelector plan(AwakeConfig config) {
        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
        GpuClass gpu = classify(vendor, renderer);
        String forced = config.gpuClassOverride;
        if (forced != null) gpu = GpuClass.valueOf(forced.toUpperCase(Locale.ROOT));
        boolean iris = ComputeShaderProvider.irisLoaded();
        boolean compute = ComputeShaderProvider.supportComputeShader() && ComputeShaderProvider.meshComputeVanilla != null
                && (!iris || ComputeShaderProvider.meshComputeIris != null);
        boolean feedback = config.transformFeedbackSkinning != TransformFeedbackSkinning.OFF && FeedbackSkinning.available();
        Plan plan = decide(config.computeSkinning, config.transformFeedbackSkinning, config.profile, compute, feedback, iris, gpu);
        AwakeConfig.LOGGER.info("Skinning backend plan: start {}, {} ({}). GPU: {} / {}", plan.prior(),
                plan.calibrate() ? "measured" : "fixed", plan.reason(), vendor, renderer);
        return new BackendSelector(plan.prior(), plan.alternative(), plan.margin());
    }

    static Plan decide(ComputeSkinning mode, TransformFeedbackSkinning feedbackMode, Profile profile,
                       boolean compute, boolean feedback, boolean iris, GpuClass gpu) {
        if (profile == Profile.ORIGINAL_QUALITY) return fixed(Backend.CPU, "Original Quality profile");
        if (mode == ComputeSkinning.ON && compute) return fixed(Backend.COMPUTE, "computeSkinning=on");
        if (iris) return fixed(Backend.CPU, "Iris or Oculus loaded");
        if (feedbackMode == TransformFeedbackSkinning.ON) {
            return feedback && gpu != GpuClass.SOFTWARE
                    ? fixed(Backend.TRANSFORM_FEEDBACK, "transformFeedbackSkinning=on")
                    : fixed(Backend.CPU, "transform feedback unavailable");
        }
        if (gpu == GpuClass.SOFTWARE || gpu == GpuClass.UNKNOWN) return fixed(Backend.CPU, "unclassified or software GPU");
        if (mode == ComputeSkinning.AUTO && compute) {
            return gpu == GpuClass.DISCRETE ? new Plan(Backend.COMPUTE, Backend.CPU, 0.05, "discrete GPU")
                    : new Plan(Backend.CPU, Backend.COMPUTE, 0.10, "integrated GPU");
        }
        if (feedbackMode == TransformFeedbackSkinning.AUTO && feedback) {
            return new Plan(Backend.CPU, Backend.TRANSFORM_FEEDBACK, 0.10, "compute disabled or unavailable");
        }
        return fixed(Backend.CPU, "no enabled GPU skinning backend available");
    }

    private static Plan fixed(Backend backend, String reason) {
        return new Plan(backend, backend, 0, reason);
    }

    public static GpuClass classify(String vendor, String renderer) {
        String v = vendor == null ? "" : vendor.toLowerCase(Locale.ROOT);
        String r = renderer == null ? "" : renderer.toLowerCase(Locale.ROOT);
        if (r.isBlank()) return GpuClass.UNKNOWN;
        String both = v + ' ' + r;
        for (String software : new String[] {"llvmpipe", "softpipe", "swrast", "software", "gdi generic", "basic render"}) {
            if (both.contains(software)) return GpuClass.SOFTWARE;
        }
        if (r.startsWith("d3d12")) return GpuClass.UNKNOWN;
        if (both.contains("nvidia")) return r.contains("tegra") ? GpuClass.INTEGRATED : GpuClass.DISCRETE;
        if (both.contains("intel")) return INTEL_DISCRETE.matcher(r).find() ? GpuClass.DISCRETE : GpuClass.INTEGRATED;
        if (both.contains("ati technologies") || both.contains("advanced micro devices") || both.contains("amd") || r.contains("radeon")) {
            if (AMD_DISCRETE.matcher(r).find()) return GpuClass.DISCRETE;
            return AMD_INTEGRATED.matcher(r).find() ? GpuClass.INTEGRATED : GpuClass.UNKNOWN;
        }
        return GpuClass.UNKNOWN;
    }
}
