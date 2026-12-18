// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.brigadier.CommandDispatcher;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeEdition;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.CrashReportCallables;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;

@Mod.EventBusSubscriber(modid = AwakeEdition.ID, value = Dist.CLIENT)
public final class ClientDiagnostics {
    private static final IncidentHistory HISTORY = new IncidentHistory();
    private static String environment = "Renderer unavailable";
    private static boolean initialized;
    private static String baseContext = "Awake diagnostics unavailable";
    private static volatile String snapshot = "Awake diagnostics unavailable";
    private static long snapshotAt;
    private static String shader = "unknown";
    private static String backend = "unknown", lifecycle = "startup", fallback = "none";
    private static boolean loading;
    private static long fallbackCount;

    public static void computeFailure() {
        fallback = "compute setup failed, using CPU";
        fallbackCount++;
    }

    static void feedbackFailure() {
        fallback = "transform feedback disabled after failure";
        fallbackCount++;
    }

    static void transition(String event) {
        resetTiming();
        lifecycle = event;
        AwakeConfig.LOGGER.info("Awake lifecycle: {}", event);
    }

    private ClientDiagnostics() {}

    @SubscribeEvent
    public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (!initialized) {
            initialized = true;
            try { CrashReportCallables.registerCrashCallable("Awake diagnostics", () -> snapshot); }
            catch (RuntimeException | LinkageError ignored) { }
            try { environment = "OpenGL renderer: " + safe(GL11.glGetString(GL11.GL_RENDERER)) + "; OpenGL: " + safe(GL11.glGetString(GL11.GL_VERSION)); }
            catch (RuntimeException | LinkageError ignored) { }
            try { baseContext = buildContext(); } catch (RuntimeException | LinkageError ignored) { }
            refreshBackend();
            AwakeConfig.LOGGER.info("Awake session: {}", context());
        }
        long now = System.nanoTime();
        if (loading && mc.getOverlay() == null && mc.level != null) transition("loading overlay closed");
        loading = mc.getOverlay() != null;
        if (snapshotAt == 0 || now - snapshotAt >= 1_000_000_000L) {
            snapshotAt = now;
            try {
                refreshBackend();
                String state = shaderState();
                if (!state.equals(shader)) { resetTiming(); shader = state; AwakeConfig.LOGGER.info("Awake shader state: {}", shader); }
                snapshot = crashSnapshot(ClientDiagnostics::report);
            } catch (RuntimeException | LinkageError ignored) { }
        }
        boolean eligible = mc.level != null && mc.player != null && mc.screen == null && mc.getOverlay() == null && !mc.isPaused() && mc.isWindowActive();
        if (AwakeConfig.INSTANCE.incidentRecording) {
            String incident = HISTORY.frame(now, eligible, mc.options.framerateLimit().get() <= 20);
            if (incident != null) AwakeConfig.LOGGER.warn("Awake performance incident: {}; {}; {}", incident, HISTORY.summary(), context());
        }
    }

    static String crashSnapshot(java.util.function.Supplier<String> details) {
        try { return details.get(); }
        catch (RuntimeException | LinkageError ignored) { return "Awake diagnostics unavailable"; }
    }

    private static void refreshBackend() {
        try { backend = ComputePolicy.backendSummary(); }
        catch (RuntimeException | LinkageError ignored) { backend = "unknown"; }
    }

    static void resetTiming() { HISTORY.frame(0, false, false); }

    static String safe(String value) {
        if (value == null) return "unavailable";
        if (value.matches(".*[A-Za-z]:[\\\\/].*") || value.startsWith("/") || value.startsWith("\\\\")) return "unavailable";
        String user = System.getProperty("user.name", "");
        if (!user.isBlank()) value = value.replaceAll("(?i)" + java.util.regex.Pattern.quote(user), "[redacted]");
        String clean = value.replaceAll("[^a-zA-Z0-9 .(),_+-]", "?");
        return clean.substring(0, Math.min(clean.length(), 120));
    }

    private static String version(String id) {
        return ModList.get().getModContainerById(id).map(c -> safe(c.getModInfo().getVersion().toString())).orElse("not installed");
    }

    private static String shaderState() {
        if (!ModList.get().isLoaded("oculus")) return "Oculus absent";
        if (!OculusSegmentSort.irisProbeAvailable()) return "unknown";
        boolean off = OculusSegmentSort.irisShadersOff();
        return OculusSegmentSort.irisProbeAvailable() ? (off ? "off" : "active") : "unknown";
    }

    private static String context() {
        return baseContext + "; shader: " + shader + "; skinning plan: " + backend
                + "; latest lifecycle: " + lifecycle + "; renderer failures: " + fallbackCount + " (" + fallback + ")";
    }

    private static String buildContext() {
        return "Awake " + version(AwakeEdition.ID) + "; Minecraft " + SharedConstants.getCurrentVersion().getName()
                + "; Forge " + version("forge") + "; Epic Fight " + version("epicfight")
                + "; Embeddium " + version("embeddium") + "; Oculus " + version("oculus")
                + "; profile " + AwakeConfig.INSTANCE.profile + "; " + environment
                + "; integrations: " + AwakeConfig.INSTANCE.modIntegrations
                + "; Accessories hooks: " + AwakeConfig.INSTANCE.accessoriesClientFastPath
                + "; Curios/Icarus hooks: " + AwakeConfig.INSTANCE.curiosIcarusClientFastPath
                + "; Better Combat guard: " + AwakeConfig.INSTANCE.betterCombatSlotGuard
                + "; Pehkui cache: " + AwakeConfig.INSTANCE.pehkuiClientScaleCache
                + "; advanced profiling: " + AwakeConfig.INSTANCE.diagnostics
                + "; incident recording: " + AwakeConfig.INSTANCE.incidentRecording;
    }

    private static String report() {
        Runtime rt = Runtime.getRuntime();
        return "Epic Fight: Awake Edition diagnostics\n" + context() + "\nJava: " + Runtime.version().feature()
                + "\n" + (AwakeConfig.INSTANCE.incidentRecording ? HISTORY.summary() : "Incident recording disabled")
                + "\n" + (AwakeConfig.INSTANCE.incidentRecording ? HISTORY.incidents() : "Recent incidents: recording disabled")
                + "\nHeap used/max MiB: " + ((rt.totalMemory() - rt.freeMemory()) / 1048576) + "/" + (rt.maxMemory() / 1048576)
                + "\nNo automatic uploads; share this file only if you choose.\n";
    }

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("efawake")
                .then(Commands.literal("status").executes(c -> { c.getSource().sendSuccess(() -> Component.literal(
                            "Awake " + version(AwakeEdition.ID) + " / " + AwakeConfig.INSTANCE.profile + " / " + backend
                            + " / shaders " + shader + " / renderer failures " + fallbackCount + "\n" + environment
                            + "\n" + (AwakeConfig.INSTANCE.incidentRecording ? HISTORY.summary() : "Incident recording disabled")), false); return 1; }))
                .then(Commands.literal("diagnostics").executes(c -> {
                    try {
                        Path file = export(Minecraft.getInstance().gameDirectory.toPath(), report());
                        c.getSource().sendSuccess(() -> Component.literal("Awake report saved: logs/epicfight-awake/" + file.getFileName()), false);
                        return 1;
                    } catch (IOException | RuntimeException | LinkageError e) {
                        c.getSource().sendFailure(Component.literal("Awake report could not be saved (" + e.getClass().getSimpleName() + ")."));
                        return 0;
                    }
                })));
    }

    private static boolean isOwnedReport(Path path) {
        try {
            if (Files.size(path) > 65536) return false;
        } catch (IOException | SecurityException ignored) { return false; }
        try (var reader = Files.newBufferedReader(path)) {
            return "Epic Fight: Awake Edition diagnostics".equals(reader.readLine());
        } catch (IOException | SecurityException ignored) { return false; }
    }

    static Path export(Path gameDir, String content) throws IOException {
        Path dir = gameDir.resolve("logs").resolve("epicfight-awake");
        Files.createDirectories(dir);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"));
        Path file;
        for (int i = 0;; i++) {
            file = dir.resolve("diagnostics-" + stamp + "-" + i + ".txt");
            try { Files.writeString(file, content, StandardOpenOption.CREATE_NEW); break; }
            catch (java.nio.file.FileAlreadyExistsException ignored) { }
        }
        final Path created = file;
        try (var files = Files.list(dir)) {
            var owned = files.filter(p -> p.getFileName().toString().matches("diagnostics-\\d{4}-\\d{2}-\\d{2}-\\d{6}-\\d+\\.txt"))
                    .filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS) && isOwnedReport(p))
                    .sorted(Comparator.comparing((Path p) -> p.equals(created)).reversed()
                            .thenComparing(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed())).toList();
            for (int i = 10; i < owned.size(); i++) Files.deleteIfExists(owned.get(i));
        } catch (IOException | SecurityException ignored) { }
        return file;
    }
}
