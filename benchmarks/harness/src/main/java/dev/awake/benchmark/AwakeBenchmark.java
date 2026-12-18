// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.armortrim.TrimMaterials;
import net.minecraft.world.item.armortrim.TrimPatterns;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

public final class AwakeBenchmark {
    private static final List<EntityType<? extends Mob>> MIXED_TYPES = List.of(
            EntityType.ZOMBIE, EntityType.SKELETON, EntityType.WITHER_SKELETON, EntityType.SPIDER, EntityType.IRON_GOLEM);
    private static final int VALIDATION_NEAR = 16;
    private static final List<String> VALIDATION_GROUPS = List.of("near", "distant_protected", "distant_plain");
    private static final boolean TICK_ALTERNATION = Boolean.getBoolean("awakebench.tickAlternation");
    private static final AlternationBlock[] ALTERNATION_BLOCKS = {
            new AlternationBlock("ALL", 0xFF, false),
            new AlternationBlock("NO_PEHKUI", 0xFF & ~1, false),
            new AlternationBlock("NO_ACCESSORIES", 0xFF & ~2, false),
            new AlternationBlock("NO_CURIOS", 0xFF & ~4, false),
            new AlternationBlock("NO_APOLI", 0xFF & ~8, false),
            new AlternationBlock("NO_BIOME", 0xFF & ~16, false),
            new AlternationBlock("ALL_OFF", 0x00, false),
            new AlternationBlock("HELD_BULK_ON", 0xFF, true),
            new AlternationBlock("HELD_BULK_ON", 0xFF, true),
            new AlternationBlock("ALL_OFF", 0x00, false),
            new AlternationBlock("NO_BIOME", 0xFF & ~16, false),
            new AlternationBlock("NO_APOLI", 0xFF & ~8, false),
            new AlternationBlock("NO_CURIOS", 0xFF & ~4, false),
            new AlternationBlock("NO_ACCESSORIES", 0xFF & ~2, false),
            new AlternationBlock("NO_PEHKUI", 0xFF & ~1, false),
            new AlternationBlock("ALL", 0xFF, false)
    };
    private final Path dir;
    private final Path multiplayerDir;
    private final Properties config = new Properties();
    private final LongArrayList frameEnds = new LongArrayList();
    private final IntArrayList frameBlockIds = new IntArrayList();
    private final List<String> frameMaskNames = new ArrayList<>();
    private final IntArrayList frameTransitions = new IntArrayList();
    private int blockSeconds = 8;
    private Field tickMaskField;
    private Field heldBulkField;
    private Method pehkuiBumpEpoch;
    private Method curiosBumpGen;
    private volatile int currentBlock = -1;
    private volatile String currentLabel = ALTERNATION_BLOCKS[0].label();
    private volatile long blockStartNanos;
    private final List<Double> ticks = new ArrayList<>();
    private final List<String> focusTransitions = new ArrayList<>();
    private int lastWindowState = -1;
    private final List<Encounter> encounters = new ArrayList<>();
    private final List<RemotePlayer> players = new ArrayList<>();
    private final Set<Integer> seenPlayers = new HashSet<>();
    private final BitSet framePlayers = new BitSet();
    private static AwakeBenchmark active;
    private final BitSet frameBodies = new BitSet();
    private boolean requireBodies, vanillaPlayers;
    private int minBodies = Integer.MAX_VALUE, bodySubmissions;
    private String bodyProvider, reloadProvider;
    private Double reloadMs;
    private long reloadVisibleAt;
    private int reloadFrames, reloadBodies;
    private int minPlayerDraws = Integer.MAX_VALUE, maxPlayerDraws;
    private boolean screenshotTaken;
    private boolean playerCaptureFrame;
    private int capturedPlayers;
    private int playerRenderEvents, playerReplacedRenderEvents, playerTicks;
    private final Set<Integer> seenMobs = new HashSet<>();
    private final Map<EntityType<?>, Set<Integer>> seenMixed = new LinkedHashMap<>();
    private final List<Set<Integer>> seenValidation = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
    private final int[] validationDraws = new int[VALIDATION_GROUPS.size()];
    private final int[] validationReplaced = new int[VALIDATION_GROUPS.size()];
    private String scenario;
    private GameplayScenario gameplay;
    private int entities, warmup, sample, crowdStart;
    private long seed, tickStart, startNanos, sampleStartEpochMs, sampleEndEpochMs;
    private volatile long sampleStart, sampleEnd, attackScreenshotAfter;
    private boolean inventoryCheck, inventoryShot;
    private int inventoryStage;
    private long inventoryAt, inventoryFrameBase, renderFrames;
    private double inventoryOpenFps, inventoryPostFps;
    private volatile boolean ready, done;
    private volatile boolean requested;
    private boolean sampleFrame;
    private boolean timeResourceReload;
    private boolean armorTrims;
    private boolean playerLocomotion;
    private boolean closeup;
    private volatile boolean combatIdleShot;
    private boolean combatRecoveryShot;
    private boolean controlled;
    private OriginPrompt originPrompt;
    private int unobstructedTicks;
    private long focusRequestNanos, compilationAtWarmup, compilationAtSample = -1;
    private long compilationAtExit;
    private int cameraCorrections;
    private int sampleCap = -1;
    private boolean sampleVsync, capChanged;
    private LocalPlayer fixedViewPlayer;
    private final Input stationaryInput = new Input();
    private Item fixtureWeapon;
    private boolean connecting;
    private Object combatControls;
    private Method attackAction;
    private int spawned, renderedEntities;
    private volatile int damageEvents, attackWaves, attacks;
    private long worldReadyEpochMs;
    private String vendor, renderer, version;
    private Map<String, Boolean> glCapabilities;
    private final String started = Instant.now().toString();

    public AwakeBenchmark() {
        String path = System.getProperty("awakebench.dir");
        dir = path == null ? null : Path.of(path).toAbsolutePath();
        String shared = System.getProperty("awakebench.multiplayer");
        multiplayerDir = shared == null ? null : Path.of(shared).toAbsolutePath();
        if (dir != null) {
            active = this;
            MinecraftForge.EVENT_BUS.register(this);
            long ownerPid = Long.getLong("awakebench.ownerPid", 0L);
            if (ownerPid > 0) {
                var owner = ProcessHandle.of(ownerPid);
                if (owner.isEmpty()) exitOrphanedProbe();
                else owner.get().onExit().thenRun(AwakeBenchmark::exitOrphanedProbe);
            }
            Thread watchdog = new Thread(() -> {
                long stopAt = Long.getLong("awakebench.stopAt", System.currentTimeMillis() + 600_000);
                try { Thread.sleep(Math.max(0, stopAt - System.currentTimeMillis())); } catch (InterruptedException ignored) { return; }
                Minecraft.getInstance().execute(() -> {
                    if (active != null) publish(Minecraft.getInstance(), new IllegalStateException("probe watchdog timed out"), null);
                });
            }, "awake-benchmark-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }
    }

    private static void exitOrphanedProbe() {
        System.err.println("[awakebench] Benchmark launcher exited. Closing the isolated client.");
        Runtime.getRuntime().halt(1);
    }

    @SubscribeEvent
    public void preventPause(ScreenEvent.Opening event) {
        if (ready && !done && event.getNewScreen() instanceof PauseScreen) event.setCanceled(true);
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (done) return;
        Minecraft mc = Minecraft.getInstance();
        if (event.phase == TickEvent.Phase.START) {
            if (TICK_ALTERNATION && sampleStart != 0) {
                long now = System.nanoTime();
                if (now >= sampleStart && now < sampleEnd) {
                    int blockIdx = Math.min(ALTERNATION_BLOCKS.length - 1,
                            (int) ((now - sampleStart) / (blockSeconds * 1_000_000_000L)));
                    if (blockIdx != currentBlock) {
                        try {
                            applyAlternationBlock(blockIdx, now);
                        } catch (Exception e) {
                            finish(mc, e);
                        }
                    }
                }
            }
            if (multiplayerDir == null && requested && gameplay == null && !scenario.equals("mobs") && mc.player != null) {
                if (mc.player != fixedViewPlayer) {
                    fixedViewPlayer = mc.player;
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                }
                if (fixedViewPlayer.input != stationaryInput) fixedViewPlayer.input = stationaryInput;
            }
            return;
        }
        if (multiplayerDir != null) {
            multiplayerTick(mc);
            return;
        }
        try {
            if (inventoryStage > 0) { inventoryTick(mc); return; }
            if (!requested && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
                loadConfig();
                requested = true;
                mc.options.pauseOnLostFocus = false;
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(gameplay == null ? 260 : 120);
                if (gameplay != null) {
                    mc.options.renderDistance().set(5);
                    mc.options.simulationDistance().set(5);
                }
                if (scenario.equals("render-validation")) {
                    mc.options.renderDistance().set(8);
                    mc.options.simulationDistance().set(8);
                    mc.options.entityDistanceScaling().set(2.0);
                }
                mc.getWindow().updateVsync(false);
                vendor = GL11.glGetString(GL11.GL_VENDOR);
                renderer = GL11.glGetString(GL11.GL_RENDERER);
                version = GL11.glGetString(GL11.GL_VERSION);
                var gl = GL.getCapabilities();
                glCapabilities = Map.of("OpenGL33", gl.OpenGL33, "OpenGL43", gl.OpenGL43, "OpenGL44", gl.OpenGL44,
                        "compute_shader", gl.OpenGL43 || gl.GL_ARB_compute_shader,
                        "shader_storage_buffer", gl.OpenGL43 || gl.GL_ARB_shader_storage_buffer_object,
                        "buffer_storage", gl.OpenGL44 || gl.GL_ARB_buffer_storage);
                System.out.println("[awakebench] GL " + vendor + " / " + renderer + " / " + version + " " + glCapabilities);
                GameRules rules = new GameRules();
                rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
                rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
                if (gameplay != null) rules.getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, null);
                LevelSettings settings = new LevelSettings("Awake Benchmark", GameType.SURVIVAL, false,
                        Difficulty.NORMAL, true, rules, WorldDataConfiguration.DEFAULT);
                System.out.println("[awakebench] creating flat world: " + scenario);
                mc.createWorldOpenFlows().createFreshLevel("awake-benchmark", settings,
                        new WorldOptions(seed, false, false),
                        registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                .getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }
            if (gameplay != null) {
                if (ready && (originPrompt == null || originPrompt.requested || !originPrompt.waiting(mc)) && gameplay.tick(mc)) finish(mc, null);
                return;
            }
            if (ready && originPrompt != null && startNanos == 0 && originPrompt.waiting(mc)) return;
            if (ready && mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null
                    && GLFW.glfwGetWindowAttrib(mc.getWindow().getWindow(), GLFW.GLFW_ICONIFIED) == GLFW.GLFW_FALSE) {
                if (controlled && startNanos == 0 && GLFW.glfwGetWindowAttrib(mc.getWindow().getWindow(), GLFW.GLFW_FOCUSED) == GLFW.GLFW_FALSE) {
                    if (focusRequestNanos == 0) {
                        focusRequestNanos = System.nanoTime();
                        GLFW.glfwFocusWindow(mc.getWindow().getWindow());
                    } else if (System.nanoTime() - focusRequestNanos > 12_000_000_000L) {
                        throw new IllegalStateException("Benchmark window failed to acquire focus");
                    }
                    return;
                }
                // Origins can open its first-join screen a few ticks after the world becomes visible.
                if (controlled && startNanos == 0 && scenario.equals("players")) {
                    unobstructedTicks = mc.isPaused() ? 0 : unobstructedTicks + 1;
                    if (unobstructedTicks < 20) return;
                }
                if (scenario.equals("players") && players.isEmpty()) { if (closeup) createCloseups(mc); else createPlayers(mc); }
                if (closeup) holdCloseups();
                else if (scenario.equals("players") && screenshotTaken) movePlayers();
                if (startNanos == 0) {
                    long anchorMs = System.currentTimeMillis();
                    startNanos = System.nanoTime();
                    worldReadyEpochMs = anchorMs;
                    sampleStartEpochMs = anchorMs + warmup * 1000L;
                    sampleEndEpochMs = sampleStartEpochMs + sample * 1000L;
                    sampleEnd = startNanos + (warmup + sample) * 1_000_000_000L;
                    sampleStart = startNanos + warmup * 1_000_000_000L;
                    if (controlled) compilationAtWarmup = compilationTime();
                    System.out.println("[awakebench] warmup started");
                }
                long now = System.nanoTime();
                if (scenario.equals("mobs")) {
                    mc.player.setYRot((float) ((now - startNanos) / 1_000_000_000.0 * 15));
                    mc.options.keyUp.setDown((now - startNanos) / 5_000_000_000L % 2 == 0);
                }
                if (now >= sampleEnd) { if (inventoryCheck) inventoryStage = 1; else finish(mc, null); }
            } else if (startNanos == 0) {
                unobstructedTicks = 0;
            }
        } catch (Exception e) { finish(mc, e); }
    }

    // Opens the inventory after the sample, shoots it, closes it and measures the frame rate that follows.
    private void inventoryTick(Minecraft mc) {
        long now = System.nanoTime();
        if (inventoryStage == 1) {
            mc.setScreen(new InventoryScreen(mc.player));
            inventoryAt = now; inventoryFrameBase = renderFrames; inventoryStage = 2;
        } else if (inventoryStage == 2 && inventoryShot) {
            inventoryOpenFps = (renderFrames - inventoryFrameBase) * 1e9 / (now - inventoryAt);
            mc.setScreen(null);
            inventoryAt = now; inventoryFrameBase = renderFrames; inventoryStage = 3;
        } else if (inventoryStage == 3 && now - inventoryAt > 6_000_000_000L) {
            inventoryPostFps = (renderFrames - inventoryFrameBase) * 1e9 / (now - inventoryAt);
            inventoryStage = 4;
            finish(mc, null);
        }
    }

    private void multiplayerTick(Minecraft mc) {
        try {
            if (!connecting && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
                connecting = true;
                mc.options.pauseOnLostFocus = false;
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(60);
                mc.getWindow().updateVsync(false);
                String address = "127.0.0.1:" + Integer.getInteger("awakebench.multiplayer.port", 25595);
                ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                        new ServerData("Awake local benchmark", address, false), false);
                return;
            }
            if (mc.player == null || mc.level == null || mc.screen != null) return;
            if (!requested) {
                if (mc.hasSingleplayerServer()) throw new IllegalStateException("Expected a dedicated connection");
                Class<?> engine = Class.forName("yesman.epicfight.client.ClientEngine");
                combatControls = engine.getField("controlEngine").get(engine.getMethod("getInstance").invoke(null));
                attackAction = combatControls.getClass().getDeclaredMethod("maybeAttack");
                attackAction.setAccessible(true);
                Files.writeString(dir.resolve("joined"), mc.player.getGameProfile().getName());
                requested = true;
            }
            if (startNanos == 0 && !Files.exists(multiplayerDir.resolve("start"))) return;
            if (startNanos == 0) startNanos = System.nanoTime();
            if (Files.exists(multiplayerDir.resolve("stop"))) {
                done = true;
                mc.stop();
                return;
            }
            long elapsed = System.nanoTime() - startNanos;
            if (elapsed >= Long.getLong("awakebench.multiplayer.seconds", 30L) * 1_000_000_000L) {
                if (!Files.exists(dir.resolve("completed"))) Files.writeString(dir.resolve("completed"), Integer.toString(attacks));
            } else if (++playerTicks % 20 == 0) {
                attackAction.invoke(combatControls);
                attacks++;
            }
        } catch (Exception e) {
            e.printStackTrace();
            done = true;
            mc.stop();
        }
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (done) return;
        long now = System.nanoTime();
        if (event.phase == TickEvent.Phase.START) { tickStart = now; return; }
        try {
            if (!ready && requested && !event.getServer().getPlayerList().getPlayers().isEmpty()) {
                ServerPlayer player = event.getServer().getPlayerList().getPlayers().get(0);
                if (gameplay == null) prepareWorld(player);
                else gameplay.prepare(player);
                ready = true;
                System.out.println("[awakebench] world ready, entities=" + spawned);
            }
            if (gameplay != null) return;
            long start = sampleStart;
            long end = sampleEnd;
            if (ready && scenario.equals("combat") && (!closeup || combatIdleShot)
                    && start != 0 && now < end && event.getServer().getTickCount() % 24 == 0) {
                int count = attack(event);
                long captureWindow = closeup ? 1_200_000_000L : 600_000_000L;
                if (attackScreenshotAfter == 0 && now + captureWindow < start) attackScreenshotAfter = now + 300_000_000L;
                if (now >= start) {
                    attackWaves++;
                    attacks += count;
                }
            }
            long completed = System.nanoTime();
            if (start != 0 && tickStart >= start && completed < end) {
                synchronized (ticks) { ticks.add((completed - tickStart) / 1_000_000.0); }
            }
        } catch (Exception e) { Minecraft.getInstance().execute(() -> finish(Minecraft.getInstance(), e)); }
    }

    private void prepareWorld(ServerPlayer player) {
        var level = player.serverLevel();
        player.getAbilities().invulnerable = true;
        player.onUpdateAbilities();
        player.teleportTo(level, 0.5, -60, 0.5, 0, 0);
        level.setDayTime(closeup ? 6000 : 18000);
        level.setWeatherParameters(6000, 0, false, false);
        if (scenario.equals("idle") || scenario.equals("players")) return;
        if (scenario.equals("mixed")) { prepareMixed(level); return; }
        boolean combat = scenario.equals("combat");
        boolean roaming = scenario.equals("mobs");
        boolean validation = scenario.equals("render-validation");
        boolean frontCombat = combat && closeup;
        int firstRow = frontCombat ? 5 : combat ? 10 : roaming ? 12 : crowdStart;
        for (int i = 0; i < entities; i++) {
            boolean near = validation && i < VALIDATION_NEAR;
            int index = validation && !near ? i - VALIDATION_NEAR : i;
            int columns = frontCombat ? 4 : combat ? 12 : near ? 8 : 16;
            int row = index / columns;
            double x = (index % columns - (columns - 1) * 0.5) * (frontCombat ? 1.6 : combat ? 4 : 2.5);
            double z = firstRow + row * 5;
            if (validation) z = (near ? 12 : 68) + row * 5;
            if (roaming && (i & 1) == 1) z = -z;
            Zombie zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) throw new IllegalStateException("Unable to create zombie");
            int yaw = combat && !frontCombat ? 0 : 180;
            zombie.moveTo(x, -60, z, yaw, 0);
            if (frontCombat) zombie.setYBodyRot(yaw);
            zombie.setYHeadRot(yaw);
            zombie.setPersistenceRequired();
            zombie.setNoAi(!roaming);
            if ((validation && !near ? index % 8 == 0 : (i & 1) == 0)) {
                zombie.setItemSlot(EquipmentSlot.CHEST, chestplate(level));
            }
            if (frontCombat) {
                ItemStack helmet = new ItemStack(Items.IRON_HELMET);
                helmet.getOrCreateTag().putBoolean("Unbreakable", true);
                zombie.setItemSlot(EquipmentSlot.HEAD, helmet);
            }
            if (validation && !near && index % 8 == 1) zombie.setCustomName(Component.literal("Awake control"));
            if (!level.addFreshEntity(zombie)) throw new IllegalStateException("Unable to spawn zombie");
            spawned++;
            if (combat) {
                Cow target = EntityType.COW.create(level);
                if (target == null) throw new IllegalStateException("Unable to create target");
                target.moveTo(x, -60, z + (frontCombat ? -1 : 1), frontCombat ? 0 : 180, 0);
                if (frontCombat) target.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, -1, 0, false, false));
                target.setNoAi(true);
                target.setPersistenceRequired();
                target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                target.setHealth(target.getMaxHealth());
                target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                if (!level.addFreshEntity(target)) throw new IllegalStateException("Unable to spawn target");
                zombie.setTarget(target);
                zombie.addTag("awakebench_attacker");
                encounters.add(new Encounter(zombie, target));
            }
        }
    }

    private void prepareMixed(ServerLevel level) {
        for (int i = 0; i < entities; i++) {
            Mob mob = MIXED_TYPES.get(i % MIXED_TYPES.size()).create(level);
            if (mob == null) throw new IllegalStateException("Unable to create mixed fixture mob");
            mob.moveTo((i % 10 - 4.5) * 2.5, -60, 12 + i / 10 * 6, 180, 0);
            mob.setYHeadRot(180);
            mob.setNoAi(true);
            mob.setPersistenceRequired();
            if (!level.addFreshEntity(mob)) throw new IllegalStateException("Unable to spawn mixed fixture mob");
            spawned++;
        }
    }

    private void createPlayers(Minecraft mc) throws ReflectiveOperationException {
        for (int i = 0; i < entities; i++) {
            RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(new UUID(0x4a57414b45424cL, i + 1L), "Bench" + i));
            player.setId(100000 + i);
            player.moveTo((i % 10 - 4.5) * 2.5, -60, 12 + i / 10 * 6, 180, 0);
            player.setYHeadRot(180);
            if ((i & 1) == 0) player.setItemSlot(EquipmentSlot.CHEST, chestplate(mc.level));
            if ((i & 3) == 0) player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(fixtureWeapon));
            mc.level.addPlayer(player.getId(), player);
            players.add(player);
        }
        if (playerLocomotion && ModList.get().isLoaded("epicfight")) {
            Class<?> capabilities = Class.forName("yesman.epicfight.world.capabilities.EpicFightCapabilities");
            Method getPatch = capabilities.getMethod("getPlayerPatch", Player.class);
            var strafe = getPatch.getReturnType().getField("dx");
            // Synthetic actors do not receive Epic Fight's movement input packets.
            for (int i = 0; i < players.size(); i += 4) {
                Object patch = getPatch.invoke(null, players.get(i));
                if (patch == null) throw new IllegalStateException("Missing Epic Fight patch for fixture actor " + i);
                strafe.setDouble(patch, 0.35D);
            }
        }
        spawned = players.size();
    }

    /** Up to sixteen fixed actors at 4 to 6 blocks, two rows of the same eight cases, each exercising one render path the distant crowd hides. */
    private void createCloseups(Minecraft mc) {
        var registries = mc.level.registryAccess();
        var board = mc.level.getScoreboard();
        PlayerTeam team = board.getPlayerTeam("awakebench");
        if (team == null) team = board.addPlayerTeam("awakebench");
        board.addPlayerToTeam(mc.player.getScoreboardName(), team);
        for (int i = 0; i < entities; i++) {
            RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(new UUID(0x4a57414b45424cL, i + 1L), "Bench" + i));
            player.setId(100000 + i);
            // Row one at yaw 180 and row two, staggered into its gaps, at yaw 0: one of them faces the camera.
            float yaw = i / 8 == 0 ? 180 : 0;
            player.moveTo((i % 8 - 3.5) * 1.3 + 0.5 + i / 8 * 0.65, -60, 4.2 + i / 8 * 2.0, yaw, 0);
            player.setYHeadRot(yaw);
            player.yBodyRot = yaw;
            player.yBodyRotO = yaw;
            switch (i % 8) {
                case 0 -> { // trimmed, enchanted netherite and a glinting sword
                    player.setItemSlot(EquipmentSlot.CHEST, trimmed(registries, Items.NETHERITE_CHESTPLATE, true));
                    player.setItemSlot(EquipmentSlot.LEGS, trimmed(registries, Items.NETHERITE_LEGGINGS, false));
                    player.setItemSlot(EquipmentSlot.MAINHAND, glint(new ItemStack(Items.DIAMOND_SWORD)));
                }
                case 1 -> { // invisible to others, seen by a teammate: translucent skin and layers
                    player.setInvisible(true);
                    player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                    player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                    board.addPlayerToTeam(player.getScoreboardName(), board.getPlayerTeam("awakebench"));
                }
                case 2 -> { // hurt flash
                    player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                    player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
                }
                case 3 -> { // trident and shield
                    player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.TRIDENT));
                    player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                    player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
                }
                case 4 -> { // full diamond set, bow
                    player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                    player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                    player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
                    player.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
                    player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
                }
                case 5 -> player.setPose(Pose.CROUCHING); // unarmored baseline, crouched
                case 6 -> { // glinting axe, trimmed helmet and boots
                    player.setItemSlot(EquipmentSlot.MAINHAND, glint(new ItemStack(Items.NETHERITE_AXE)));
                    player.setItemSlot(EquipmentSlot.HEAD, trimmed(registries, Items.GOLDEN_HELMET, false));
                    player.setItemSlot(EquipmentSlot.FEET, glint(trimmed(registries, Items.GOLDEN_BOOTS, false)));
                }
                default -> player.setSprinting(true); // swinging item in a sprint pose
            }
            mc.level.addPlayer(player.getId(), player);
            players.add(player);
        }
        spawned = players.size();
    }

    private void holdCloseups() {
        for (int i = 0; i < players.size(); i++) {
            RemotePlayer player = players.get(i);
            if (Math.abs(player.getZ() - (4.2 + i / 8 * 2.0)) > 0.001) throw new IllegalStateException("Close-up actor left its row");
            if (i % 8 == 2) { player.hurtTime = 6; player.hurtDuration = 10; }
            if (i % 8 == 7) player.swingTime = 3;
        }
    }

    private ItemStack trimmed(net.minecraft.core.RegistryAccess registries, Item item, boolean glint) {
        ItemStack stack = new ItemStack(item);
        ArmorTrim.setTrim(registries, stack, new ArmorTrim(
                registries.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(TrimMaterials.GOLD),
                registries.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.SENTRY)));
        return glint ? glint(stack) : stack;
    }

    private static ItemStack glint(ItemStack stack) {
        stack.enchant(Enchantments.UNBREAKING, 1);
        return stack;
    }

    private ItemStack chestplate(Level level) {
        ItemStack item = new ItemStack(Items.IRON_CHESTPLATE);
        if (armorTrims) {
            var registries = level.registryAccess();
            ArmorTrim.setTrim(registries, item, new ArmorTrim(
                    registries.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(TrimMaterials.GOLD),
                    registries.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.SENTRY)));
        }
        return item;
    }

    private void movePlayers() {
        playerTicks++;
        for (int i = 0; i < players.size(); i += 4) {
            RemotePlayer player = players.get(i);
            double x = (i % 10 - 4.5) * 2.5 + Math.sin(playerTicks * 0.08 + i) * 0.4;
            player.setPos(x, -60, 12 + i / 10 * 6);
            player.walkAnimation.setSpeed(0.6F);
        }
    }

    private int attack(TickEvent.ServerTickEvent event) {
        if (ModList.get().isLoaded("epicfight")) {
            var server = event.getServer();
            int count = server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                    "epicfight animator play @e[type=minecraft:zombie,tag=awakebench_attacker] epicfight:zombie/attack1");
            if (count != encounters.size()) throw new IllegalStateException("Epic Fight started " + count + " attacks for " + encounters.size() + " zombies");
            return count;
        }
        for (Encounter encounter : encounters) encounter.zombie.doHurtTarget(encounter.target);
        return encounters.size();
    }

    public static void bodySubmitted(LivingEntity actor, MultiBufferSource buffers) {
        AwakeBenchmark probe = active;
        if (probe != null && probe.gameplay != null) probe.gameplay.bodySubmitted(actor);
        if (probe == null || !(actor instanceof RemotePlayer)) return;
        int index = actor.getId() - 100000;
        if (index < 0 || index >= probe.players.size() || probe.players.get(index) != actor) return;
        probe.frameBodies.set(index);
        if (probe.sampleFrame) {
            probe.bodySubmissions++;
            if (probe.bodyProvider == null) probe.bodyProvider = buffers.getClass().getName();
        } else if (probe.reloadMs != null) {
            probe.reloadProvider = buffers.getClass().getName();
        }
    }

    @SubscribeEvent
    public void renderTick(TickEvent.RenderTickEvent event) {
        if (multiplayerDir != null) return;
        Minecraft mc = Minecraft.getInstance();
        if (gameplay != null) {
            if (!done) {
                try { gameplay.render(mc, event.phase); }
                catch (Exception failure) { finish(mc, failure); }
            }
            return;
        }
        if (event.phase == TickEvent.Phase.START) frameBodies.clear();
        if (done) {
            if (reloadMs != null && event.phase == TickEvent.Phase.END && mc.level != null && mc.player != null
                    && mc.screen == null && mc.getOverlay() == null && !mc.isPaused()) {
                long now = System.nanoTime();
                if (reloadVisibleAt == 0) reloadVisibleAt = now;
                if (++reloadFrames >= 40 && now - reloadVisibleAt >= 2_000_000_000L) {
                    reloadBodies = frameBodies.cardinality();
                    try {
                        capture(mc, "post-reload.png");
                        if (requireBodies && reloadBodies != entities) throw new IllegalStateException("Missing post-reload player bodies");
                        publish(mc, null, reloadMs);
                    } catch (Exception failure) { publish(mc, failure, reloadMs); }
                }
            }
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            renderFrames++;
            long now = System.nanoTime();
            sampleFrame = sampleStart != 0 && now >= sampleStart && now < sampleEnd;
            playerCaptureFrame = controlled && !screenshotTaken && scenario.equals("players")
                    && startNanos != 0 && now < sampleStart;
            if (controlled && sampleFrame) {
                if (compilationAtSample < 0) compilationAtSample = compilationTime();
                int cap = mc.options.framerateLimit().get();
                if (sampleCap == -1) sampleCap = cap;
                capChanged |= sampleCap != cap;
                sampleVsync |= mc.options.enableVsync().get();
            }
            if (playerCaptureFrame || controlled && sampleFrame) framePlayers.clear();
            if (ready && mc.player != null && !scenario.equals("mobs")) {
                if (controlled && mc.player.distanceToSqr(0.5, -60, 0.5) > 0) {
                    // Keep the rendered camera fixed even if the local actor received a position update.
                    mc.player.moveTo(0.5, -60, 0.5, 0, 0);
                    mc.player.setOldPosAndRot();
                    mc.player.setDeltaMovement(0, 0, 0);
                    if (sampleFrame) cameraCorrections++;
                }
                mc.player.setYRot(0);
                mc.player.setXRot(0);
                mc.player.yRotO = 0;
                mc.player.xRotO = 0;
                if (sampleFrame && (mc.getCameraEntity() != mc.player || !mc.options.getCameraType().isFirstPerson()
                        || mc.player.distanceToSqr(0.5, -60, 0.5) > 0.0625)) {
                    finish(mc, new IllegalStateException("Camera left the fixed benchmark position: player=" + mc.player.position()
                            + ", perspective=" + mc.options.getCameraType() + ", cameraIsPlayer=" + (mc.getCameraEntity() == mc.player)));
                    return;
                }
            }
            if (startNanos != 0) {
                long window = mc.getWindow().getWindow();
                int focused = GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED);
                int hidden = GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_ICONIFIED);
                int state = focused | hidden << 1 | (mc.screen != null ? 4 : 0) | (mc.isPaused() ? 8 : 0);
                if (state != lastWindowState) {
                    focusTransitions.add(System.currentTimeMillis() + "," + focused + "," + hidden + ","
                            + (mc.screen != null) + "," + mc.isPaused());
                    lastWindowState = state;
                }
            }
            return;
        }
        if (inventoryStage == 2 && !inventoryShot && mc.screen instanceof InventoryScreen && System.nanoTime() - inventoryAt > 3_000_000_000L) {
            try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(dir.resolve("inventory.png"));
            } catch (Exception e) { finish(mc, e); return; }
            inventoryShot = true;
            return;
        }
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null
                || GLFW.glfwGetWindowAttrib(mc.getWindow().getWindow(), GLFW.GLFW_ICONIFIED) != GLFW.GLFW_FALSE) return;
        long now = System.nanoTime();
        if (closeup && scenario.equals("combat") && ready && sampleStart != 0 && now < sampleStart) {
            try {
                if (!combatIdleShot && now - startNanos >= 1_000_000_000L) {
                    capture(mc, "combat-idle.png");
                    combatIdleShot = true;
                    return;
                }
                if (screenshotTaken && !combatRecoveryShot && now >= attackScreenshotAfter + 750_000_000L) {
                    capture(mc, "combat-recovery.png");
                    combatRecoveryShot = true;
                    return;
                }
            } catch (Exception e) { finish(mc, e); return; }
        }
        boolean crowdScreenshot = (scenario.equals("players") || scenario.equals("crowd") || scenario.equals("render-validation"))
                && (controlled ? startNanos != 0 && now < sampleStart : now >= sampleStart && now < sampleEnd);
        boolean combatScreenshot = scenario.equals("combat") && attackScreenshotAfter != 0 && now >= attackScreenshotAfter && now < sampleStart;
        if (!screenshotTaken && (crowdScreenshot || combatScreenshot)
                && (!playerCaptureFrame || framePlayers.cardinality() == entities && (!requireBodies || frameBodies.cardinality() == entities))) {
            try { capture(mc, "screenshot.png"); }
            catch (Exception e) { finish(mc, e); return; }
            if (playerCaptureFrame) capturedPlayers = framePlayers.cardinality();
            screenshotTaken = true;
            return;
        }
        if (sampleStart != 0 && now >= sampleStart && now < sampleEnd) {
            frameEnds.add(now);
            if (TICK_ALTERNATION) {
                frameBlockIds.add(Math.max(0, currentBlock));
                frameMaskNames.add(currentLabel);
                boolean transition = currentBlock < 0 || (now - blockStartNanos) < 1_000_000_000L;
                frameTransitions.add(transition ? 1 : 0);
            }
            if (FrameProfile.ENABLED) FrameProfile.frame(now);
            if (controlled && sampleFrame && scenario.equals("players")) {
                minBodies = Math.min(minBodies, frameBodies.cardinality());
                int playersRendered = framePlayers.cardinality();
                minPlayerDraws = Math.min(minPlayerDraws, playersRendered);
                maxPlayerDraws = Math.max(maxPlayerDraws, playersRendered);
            }
        }
    }

    private void capture(Minecraft mc, String file) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(file));
        }
    }

    @SubscribeEvent
    public void vanillaRendered(RenderLivingEvent.Post<?, ?> event) {
        if (vanillaPlayers) bodySubmitted(event.getEntity(), event.getMultiBufferSource());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void rendered(RenderLivingEvent.Pre<?, ?> event) {
        if (done) return;
        if (controlled && (sampleFrame || playerCaptureFrame) && event.getEntity() instanceof RemotePlayer player
                && player.getId() >= 100000 && player.getId() < 100000 + entities) framePlayers.set(player.getId() - 100000);
        if (!sampleFrame) return;
        if (scenario.equals("mixed") && MIXED_TYPES.contains(event.getEntity().getType())) {
            seenMixed.computeIfAbsent(event.getEntity().getType(), type -> new HashSet<>()).add(event.getEntity().getId());
        }
        if (event.getEntity() instanceof Zombie zombie) {
            renderedEntities++;
            seenMobs.add(event.getEntity().getId());
            if (scenario.equals("render-validation")) {
                boolean protectedMob = zombie.hasCustomName() || !zombie.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
                int group = zombie.getZ() < 48 ? 0 : protectedMob ? 1 : 2;
                seenValidation.get(group).add(zombie.getId());
                validationDraws[group]++;
                if (event.isCanceled()) validationReplaced[group]++;
            }
        } else if (event.getEntity() instanceof RemotePlayer player && player.getId() >= 100000) {
            playerRenderEvents++;
            if (event.isCanceled()) playerReplacedRenderEvents++;
            seenPlayers.add(player.getId());
        }
    }

    @SubscribeEvent
    public void hurt(LivingDamageEvent event) {
        if (gameplay != null) gameplay.hurt(event);
        long now = System.nanoTime();
        if (!done && sampleStart != 0 && now >= sampleStart && now < sampleEnd && event.getAmount() > 0) damageEvents++;
    }

    private void loadConfig() throws Exception {
        try (var in = Files.newInputStream(dir.resolve("scenario.properties"))) { config.load(in); }
        scenario = config.getProperty("scenario", "");
        if (!Set.of("idle", "crowd", "combat", "mobs", "mixed", "players", "render-validation", "gameplay").contains(scenario)) {
            throw new IllegalArgumentException("invalid scenario");
        }
        seed = Long.parseLong(config.getProperty("seed"));
        entities = bounded("entities", 1, 500);
        if (scenario.equals("render-validation") && (entities < 48 || entities > 96)) {
            throw new IllegalArgumentException("Render validation requires 48 to 96 zombies");
        }
        config.putIfAbsent("crowdStart", "12");
        crowdStart = bounded("crowdStart", 8, 96);
        warmup = bounded("warmupSeconds", 0, 300);
        sample = bounded("sampleSeconds", 1, 300);
        timeResourceReload = Boolean.parseBoolean(config.getProperty("timeResourceReload", "false"));
        armorTrims = Boolean.parseBoolean(config.getProperty("armorTrims", "false"));
        playerLocomotion = Boolean.parseBoolean(config.getProperty("playerLocomotion", "false"));
        closeup = Boolean.parseBoolean(config.getProperty("closeup", "false"));
        requireBodies = scenario.equals("players");
        vanillaPlayers = requireBodies && !ModList.get().isLoaded("epicfight");
        controlled = Boolean.parseBoolean(config.getProperty("controlled", "false"));
        if (scenario.equals("gameplay")) gameplay = new GameplayScenario(dir, config.getProperty("shader", "off"), armorTrims);
        if (Boolean.parseBoolean(config.getProperty("chooseHuman", "false"))) {
            if (!(controlled && scenario.equals("players") || gameplay != null) || !ModList.get().isLoaded("origins")) {
                throw new IllegalArgumentException("Human selection requires Origins and a controlled players or gameplay run");
            }
            originPrompt = new OriginPrompt();
        }
        inventoryCheck = Boolean.parseBoolean(config.getProperty("inventoryCheck", "false"));
        String weaponId = config.getProperty("playerWeapon", "minecraft:iron_sword");
        ResourceLocation weapon = ResourceLocation.tryParse(weaponId);
        if (weapon == null || !ForgeRegistries.ITEMS.containsKey(weapon)) {
            throw new IllegalArgumentException("Fixture weapon is missing: " + weaponId);
        }
        fixtureWeapon = ForgeRegistries.ITEMS.getValue(weapon);
        if (TICK_ALTERNATION) initTickAlternation();
    }

    private void initTickAlternation() {
        String rawBlockSeconds = System.getProperty("awakebench.blockSeconds", "8");
        int parsedSeconds;
        try {
            parsedSeconds = Integer.parseInt(rawBlockSeconds);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid awakebench.blockSeconds: " + rawBlockSeconds, e);
        }
        if (parsedSeconds < 3 || parsedSeconds > 30) {
            throw new IllegalArgumentException("awakebench.blockSeconds must be between 3 and 30, got " + parsedSeconds);
        }
        blockSeconds = parsedSeconds;
        try {
            Class<?> configCls = Class.forName("dev.awake.epicfight.AwakeConfig");
            tickMaskField = configCls.getField("diagnosticTickMask");
            if (tickMaskField.getType() != int.class) {
                throw new IllegalStateException("AwakeConfig.diagnosticTickMask is not int");
            }
            heldBulkField = configCls.getField("diagnosticHeldItemBulk");
            if (heldBulkField.getType() != boolean.class) {
                throw new IllegalStateException("AwakeConfig.diagnosticHeldItemBulk is not boolean");
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Tick alternation requires AwakeConfig.diagnosticTickMask and diagnosticHeldItemBulk", e);
        }
        pehkuiBumpEpoch = optionalStaticMethod("dev.awake.epicfight.client.tick.PehkuiClientCache", "bumpClientEpoch");
        curiosBumpGen = optionalStaticMethod("dev.awake.epicfight.client.tick.CuriosIcarusFastPath", "bumpGeneration");
    }

    private static Method optionalStaticMethod(String className, String methodName) {
        try {
            return Class.forName(className).getMethod(methodName);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private void applyAlternationBlock(int blockIdx, long now) throws ReflectiveOperationException {
        AlternationBlock block = ALTERNATION_BLOCKS[blockIdx];
        tickMaskField.setInt(null, block.tickMask());
        heldBulkField.setBoolean(null, block.heldBulk());
        if (pehkuiBumpEpoch != null) pehkuiBumpEpoch.invoke(null);
        if (curiosBumpGen != null) curiosBumpGen.invoke(null);
        currentBlock = blockIdx;
        currentLabel = block.label();
        blockStartNanos = now;
    }

    private void restoreAlternationDefaults() {
        try {
            if (tickMaskField != null) tickMaskField.setInt(null, 0xFF);
            if (heldBulkField != null) heldBulkField.setBoolean(null, false);
        } catch (IllegalAccessException | RuntimeException ignored) {
        }
    }

    private int bounded(String key, int min, int max) {
        int n = Integer.parseInt(config.getProperty(key));
        if (n < min || n > max) throw new IllegalArgumentException(key + " out of range");
        return n;
    }

    private void finish(Minecraft mc, Throwable error) {
        if (done) return;
        done = true;
        sampleFrame = false;
        if (TICK_ALTERNATION) restoreAlternationDefaults();
        if (controlled) compilationAtExit = compilationTime();
        if (gameplay == null) mc.options.keyUp.setDown(false);
        if (error == null && timeResourceReload && gameplay == null) {
            long start = System.nanoTime();
            try {
                mc.reloadResourcePacks().whenComplete((ignored, failure) -> mc.execute(() -> {
                    if (failure != null) publish(mc, failure, null);
                    else reloadMs = (System.nanoTime() - start) * 1e-6;
                }));
            } catch (RuntimeException failure) {
                publish(mc, failure, null);
            }
        } else {
            publish(mc, error, null);
        }
    }

    private static long compilationTime() {
        var compiler = ManagementFactory.getCompilationMXBean();
        return compiler != null && compiler.isCompilationTimeMonitoringSupported() ? compiler.getTotalCompilationTime() : -1;
    }

    private void publish(Minecraft mc, Throwable error, Double resourceReloadMs) {
        if (active == null) return;
        active = null;
        done = true;
        try {
            Files.createDirectories(dir);
            List<String> transitions = new ArrayList<>();
            transitions.add("epoch_ms,focused,iconified,screen_open,paused");
            transitions.addAll(focusTransitions);
            Files.write(dir.resolve("window-state.csv"), transitions, StandardCharsets.UTF_8);
            writeFrameCsv();
            if (FrameProfile.ENABLED) FrameProfile.write(dir);
            synchronized (ticks) { writeCsv("ticks.csv", "tick_ms", ticks); }
            int frameSamples = Math.max(0, frameEnds.size() - 1);
            Map<String, Object> result = new LinkedHashMap<>();
            String failure = error == null ? null : error.toString();
            if (gameplay != null) result.put("gameplay_checks", gameplay.results());
            if (failure == null && gameplay == null && (frameSamples == 0 || ticks.isEmpty())) failure = "No frame or tick samples";
            if (failure == null && gameplay == null && !scenario.equals("idle") && !scenario.equals("players") && seenMobs.isEmpty()) failure = "No zombies reached the renderer";
            if (failure == null && scenario.equals("combat") && (attacks == 0 || damageEvents == 0)) failure = "No combat or damage observed";
            if (failure == null && closeup && scenario.equals("combat") && (!combatIdleShot || !screenshotTaken || !combatRecoveryShot)) {
                failure = "Missing close-up combat transition captures";
            }
            if (failure == null && scenario.equals("players") && (seenPlayers.isEmpty() || !screenshotTaken)) failure = "No synthetic players rendered or screenshot missing";
            if (failure == null && requireBodies && (bodySubmissions == 0 || controlled && minBodies != entities))
                failure = "Missing player rendering evidence";
            if (requireBodies) {
                result.put("player_render_check", vanillaPlayers ? "living_post" : "epic_body");
                result.put("body_submissions", bodySubmissions);
                result.put("body_provider", bodyProvider);
                if (controlled) result.put("minimum_body_submissions", minBodies);
            }
            if (timeResourceReload) {
                result.put("post_reload_frames", reloadFrames);
                result.put("post_reload_bodies", reloadBodies);
                result.put("post_reload_provider", reloadProvider);
            }
            if (failure == null && scenario.equals("mixed") && seenMixed.size() != Math.min(entities, MIXED_TYPES.size())) {
                failure = "One or more mixed fixture mob types were not rendered";
            }
            result.put("synthetic_players", scenario.equals("players"));
            if (originPrompt != null && originPrompt.requested) result.put("origin_requested", "origins:human");
            result.put("visible_unique_players", seenPlayers.size());
            result.put("player_render_events", playerRenderEvents);
            result.put("player_replaced_render_events", playerReplacedRenderEvents);
            result.put("status", failure == null ? "ok" : "error");
            if (inventoryCheck) {
                result.put("inventory_screenshot", inventoryShot);
                result.put("inventory_open_fps", inventoryOpenFps);
                result.put("inventory_post_fps", inventoryPostFps);
            }
            result.put("scenario", scenario);
            result.put("framebuffer_width", mc.getWindow().getWidth());
            result.put("framebuffer_height", mc.getWindow().getHeight());
            result.put("gl_vendor", vendor);
            result.put("gl_renderer", renderer);
            result.put("gl_version", version);
            result.put("gl_capabilities", glCapabilities);
            result.put("frame_samples", frameSamples);
            result.put("tick_samples", ticks.size());
            result.put("entities_spawned", spawned);
            result.put("attacks", attacks);
            result.put("attack_waves", attackWaves);
            result.put("rendered_entity_events", renderedEntities);
            result.put("visible_unique_zombies", seenMobs.size());
            if (scenario.equals("render-validation")) {
                Map<String, Object> groups = new LinkedHashMap<>();
                for (int i = 0; i < VALIDATION_GROUPS.size(); i++) {
                    groups.put(VALIDATION_GROUPS.get(i), Map.of("visible", seenValidation.get(i).size(),
                            "render_events", validationDraws[i], "canceled", validationReplaced[i]));
                }
                result.put("validation_groups", groups);
                if (failure == null && (seenMobs.size() != entities || !screenshotTaken)) {
                    failure = "Render validation did not see all zombies and capture a screenshot";
                    result.put("status", "error");
                }
            }
            Map<String, Integer> mobCounts = new LinkedHashMap<>();
            seenMixed.forEach((type, ids) -> mobCounts.put(EntityType.getKey(type).toString(), ids.size()));
            result.put("visible_mixed_mobs", mobCounts);
            result.put("damage_events", damageEvents);
            result.put("worldReadyEpochMs", worldReadyEpochMs);
            result.put("resource_reload_ms", resourceReloadMs);
            result.put("sampleStartEpochMs", sampleStartEpochMs);
            result.put("sampleEndEpochMs", sampleEndEpochMs);
            result.put("sample_seconds", sample);
            if (controlled) {
                result.put("sample_camera_corrections", cameraCorrections);
                result.put("sample_fps_limit", sampleCap);
                result.put("sample_fps_limit_changed", capChanged);
                result.put("sample_vsync_enabled", sampleVsync);
                if (scenario.equals("players") && maxPlayerDraws > 0) {
                    result.put("screenshot_player_draws", capturedPlayers);
                    result.put("minimum_player_draws", minPlayerDraws);
                    result.put("maximum_player_draws", maxPlayerDraws);
                }
                if (compilationAtWarmup >= 0 && compilationAtSample >= 0 && compilationAtExit >= 0) {
                    result.put("warmup_compilation_ms", compilationAtSample - compilationAtWarmup);
                    result.put("sample_compilation_ms", compilationAtExit - compilationAtSample);
                }
            }
            result.put("server_ticks_per_second", sample > 0 ? ticks.size() / (double) sample : null);
            result.put("started_at", started);
            result.put("finished_at", Instant.now().toString());
            if (failure != null) result.put("error", failure);
            Files.writeString(dir.resolve("result.json"), new GsonBuilder().setPrettyPrinting().create().toJson(result), StandardCharsets.UTF_8);
            System.out.println("[awakebench] finished " + result.get("status"));
        } catch (Throwable e) { System.err.println("[awakebench] output error: " + e); }
        mc.stop();
    }

    private void writeCsv(String name, String header, List<Double> values) throws Exception {
        try (BufferedWriter out = Files.newBufferedWriter(dir.resolve(name), StandardCharsets.UTF_8)) {
            out.write(header); out.newLine();
            for (double value : values) { out.write(Double.toString(value)); out.newLine(); }
        }
    }

    private void writeFrameCsv() throws Exception {
        try (BufferedWriter out = Files.newBufferedWriter(dir.resolve("frames.csv"), StandardCharsets.UTF_8)) {
            out.write(TICK_ALTERNATION
                    ? "frametime_ms,frame_end_epoch_ms,block_id,tick_mask,transition"
                    : "frametime_ms,frame_end_epoch_ms");
            out.newLine();
            for (int i = 1; i < frameEnds.size(); i++) {
                long end = frameEnds.getLong(i);
                out.write(Double.toString((end - frameEnds.getLong(i - 1)) / 1_000_000.0));
                out.write(',');
                out.write(Double.toString(sampleStartEpochMs + (end - sampleStart) / 1_000_000.0));
                if (TICK_ALTERNATION) {
                    out.write(',');
                    out.write(Integer.toString(frameBlockIds.getInt(i)));
                    out.write(',');
                    out.write(frameMaskNames.get(i));
                    out.write(',');
                    out.write(Integer.toString(frameTransitions.getInt(i)));
                }
                out.newLine();
            }
        }
    }

    private record AlternationBlock(String label, int tickMask, boolean heldBulk) {}
    private record Encounter(Zombie zombie, Cow target) {}
}
