// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.armortrim.TrimMaterials;
import net.minecraft.world.item.armortrim.TrimPatterns;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class GameplayScenario {
    private enum Step {
        EQUIPMENT, VANILLA, TRIM_INVENTORY, PLAIN, REMOVED, IRON, REEQUIP, TRIM_RELOAD, BATTLE, ATTACK, HIT,
        OFFHAND_MIRROR, OFFHAND_ATTACK, OFFHAND_HIT, TRAVEL, INVENTORY, TRAVEL_USE, REMOVE, DEATH, RESPAWN,
        TELEPORT, NETHER, OVERWORLD, RELOAD, LEAVE, REJOIN, REJOIN_BATTLE, REJOIN_HIT, DONE
    }

    private static final String WORLD = "awake-benchmark";
    private static final Item TRAVEL_ARMOR = item("traveloptics:abyssal_hide_armor_robe");
    private static final Item TRAVEL_WEAPON = item("traveloptics:cursed_wraithblade");
    private static final Item TRAVEL_RING = item("traveloptics:guided_currents_ring");
    private final Path dir;
    private final boolean shaders, trimCheck;
    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final Map<String, Object> captures = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private Step step = Step.EQUIPMENT;
    private long deadline;
    private int age;
    private String capture;
    private boolean bodyDrawn;
    private CompletableFuture<Void> pending;
    private LocalPlayer departed;
    private Level departedWorld;
    private Method getPatch;
    private Object controls;
    private Method attack;
    private Zombie near;
    private Zombie distant;
    private volatile int nearHits;
    private volatile int distantHits;
    private volatile int hostileHits;
    private volatile float nearDamage;
    private volatile int requestedTick, firstHitDelay;
    private volatile boolean travelCooldown;
    private volatile String accessory = "unavailable";

    GameplayScenario(Path dir, String shader, boolean trimCheck) {
        this.trimCheck = trimCheck;
        this.dir = dir;
        shaders = shader.equals("on");
        if (!shader.equals("off") && !shaders) throw new IllegalArgumentException("Expected shader=off or shader=on");
        if (!ModList.get().isLoaded("epicfight")) throw new IllegalStateException("Gameplay requires Epic Fight");
        checks.put("captures", captures);
        checks.put("assertion_failures", failures);
    }

    Map<String, Object> results() {
        checks.put("last_step", step.name());
        checks.put("curios", accessory);
        checks.put("hostile_damage_events", hostileHits);
        return checks;
    }

    void prepare(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        // Citadel confirms synchronously while Forge still holds the level lock on Windows.
        if (player.getServer().getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
        level.setDayTime(6000);
        level.setWeatherParameters(6000, 0, false, false);
        player.setRespawnPosition(Level.OVERWORLD, new BlockPos(0, -60, 0), 0, true, false);
        player.teleportTo(level, 0.5, -60, 0.5, 0, 0);
        equip(player);
        if (trimCheck) {
            level.setBlockAndUpdate(new BlockPos(2, -60, -2), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(2, -59, -2), Blocks.CYAN_STAINED_GLASS.defaultBlockState());
        }
    }

    boolean tick(Minecraft mc) throws Exception {
        if (deadline == 0) deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        if (System.nanoTime() > deadline) throw new IllegalStateException("Gameplay step timed out: " + step + ", capture=" + capture);
        if (pending != null) {
            if (!pending.isDone()) return false;
            pending.join();
            pending = null;
        }
        if (capture != null) return false;
        if (step != Step.REJOIN && (mc.player == null || mc.level == null || mc.getOverlay() != null)) return false;
        if (mc.screen != null && step != Step.REJOIN && !(mc.screen instanceof DeathScreen)
                && !(mc.screen instanceof InventoryScreen)) return false;
        age++;
        LocalPlayer player = mc.player;
        switch (step) {
            case EQUIPMENT -> {
                if (age < 30 || !player.getMainHandItem().is(Items.IRON_SWORD)) return false;
                requireArmor(player);
                mode(player, false);
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                checks.put("vanilla_set_trim_glint_damage_offhand", true);
                checks.put("selected_resource_packs", mc.getResourcePackRepository().getSelectedIds());
                mc.options.hideGui = true;
                shot("equipment-vanilla");
                advance(Step.VANILLA);
            }
            case VANILLA -> {
                if (age < 10) return false;
                mode(player, true);
                shot("equipment-battle");
                advance(trimCheck ? Step.TRIM_INVENTORY : Step.BATTLE);
            }
            case TRIM_INVENTORY -> {
                if (age < 12) return false;
                mc.options.hideGui = false;
                mc.setScreen(new InventoryScreen(player));
                shot("trim-inventory");
                advance(Step.PLAIN);
            }
            case PLAIN -> {
                if (age == 1) {
                    mc.setScreen(null);
                    mc.options.hideGui = true;
                    run(mc, server -> {
                        var plain = server.getItemBySlot(EquipmentSlot.CHEST).copy();
                        plain.removeTagKey("Trim");
                        server.setItemSlot(EquipmentSlot.CHEST, plain);
                    });
                }
                var chest = player.getItemBySlot(EquipmentSlot.CHEST);
                if (age < 15 || !chest.is(Items.NETHERITE_CHESTPLATE) || !chest.isEnchanted()
                        || ArmorTrim.getTrim(mc.level.registryAccess(), chest).isPresent()) return false;
                shot("trim-negative");
                advance(Step.REMOVED);
            }
            case REMOVED -> {
                if (age == 1) run(mc, server -> server.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY));
                if (age < 10 || !player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) return false;
                shot("trim-removed");
                advance(Step.IRON);
            }
            case IRON -> {
                if (age == 1) run(mc, GameplayScenario::equipIron);
                if (age < 16) return false;
                for (var slot : EquipmentSlot.values()) {
                    if (slot.getType() != EquipmentSlot.Type.ARMOR) continue;
                    var trim = ArmorTrim.getTrim(mc.level.registryAccess(), player.getItemBySlot(slot)).orElseThrow();
                    if (!trim.material().is(slot == EquipmentSlot.CHEST ? TrimMaterials.DIAMOND : TrimMaterials.REDSTONE)
                            || !trim.pattern().is(TrimPatterns.COAST)) throw new IllegalStateException("Wrong trim " + slot);
                }
                shot("trim-iron");
                advance(Step.REEQUIP);
            }
            case REEQUIP -> {
                if (age == 1) run(mc, GameplayScenario::equip);
                if (age < 16) return false;
                requireArmor(player);
                shot("trim-reequipped");
                advance(Step.TRIM_RELOAD);
            }
            case TRIM_RELOAD -> {
                if (age == 1) {
                    pending = mc.reloadResourcePacks();
                    return false;
                }
                if (age < 30) return false;
                requireArmor(player);
                mode(player, true);
                checks.put("resource_reload_completed", true);
                shot("post-reload");
                advance(Step.BATTLE);
            }
            case BATTLE -> {
                if (age == 1) {
                    mc.options.hideGui = false;
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                }
                if (age < 12) return false;
                shot("equipment-first-person");
                run(mc, this::targets);
                advance(Step.ATTACK);
            }
            case ATTACK -> {
                if (age < 10) return false;
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                attack(player);

                advance(Step.HIT);
            }
            case HIT -> {
                if (age == 5) shot("combat-attack");
                if (age < 26 || nearHits == 0 && age < 100) return false;
                verifyAttack(trimCheck ? "post_reload_combat" : "pre_reload_combat");
                if (trimCheck) {
                    checkDiagnostics(mc);
                    advance(Step.DONE);
                    if (!failures.isEmpty()) throw new IllegalStateException("Trim check failures: " + failures);
                    return true;
                }
                firstHitDelay = -1;
                nearHits = distantHits = 0;
                nearDamage = 0;
                run(mc, serverPlayer -> {
                    near.setHealth(near.getMaxHealth());
                    serverPlayer.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                    serverPlayer.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.IRON_SWORD));
                });
                advance(Step.OFFHAND_MIRROR);
            }
            case OFFHAND_MIRROR -> {
                if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().is(Items.IRON_SWORD) || age < 25) return false;
                if (getPatch == null) getPatch = Class.forName("yesman.epicfight.world.capabilities.EpicFightCapabilities")
                        .getMethod("getPlayerPatch", Player.class);
                Object patch = getPatch.invoke(null, player);
                boolean mirrored = (boolean) patch.getClass().getMethod("isMirrorMode").invoke(patch);
                boolean canAttack = (boolean) patch.getClass().getMethod("canPlayAttackAnimation").invoke(patch);
                if ((!mirrored || !canAttack) && age < 60) return false;
                checks.put("offhand_mirror_mode", mirrored);
                if (!mirrored) failures.add("Offhand sword did not enter mirror mode");
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                shot("offhand-mirror");
                advance(Step.OFFHAND_ATTACK);
            }
            case OFFHAND_ATTACK -> {
                if (age < 10) return false;
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                attack(player);
                advance(Step.OFFHAND_HIT);
            }
            case OFFHAND_HIT -> {
                if (age == 5) shot("offhand-attack");
                if (age < 26 || nearHits == 0 && age < 100) return false;
                verifyAttack("offhand_mirror_combat");
                run(mc, serverPlayer -> {
                    near.setInvulnerable(true);
                    near.setNoAi(false);
                    near.setTarget(serverPlayer);
                    if (TRAVEL_ARMOR != null) serverPlayer.setItemSlot(EquipmentSlot.CHEST, new ItemStack(TRAVEL_ARMOR));
                    if (TRAVEL_WEAPON != null) serverPlayer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TRAVEL_WEAPON));
                    serverPlayer.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                    equipAccessory(serverPlayer, TRAVEL_RING == null ? ItemStack.EMPTY : new ItemStack(TRAVEL_RING));
                    scale(serverPlayer, 1.25F);
                });
                advance(Step.TRAVEL);
            }
            case TRAVEL -> {
                if (age == 85) run(mc, serverPlayer -> near.discard());
                if (age < 100) return false;
                if (TRAVEL_ARMOR != null && !player.getItemBySlot(EquipmentSlot.CHEST).is(TRAVEL_ARMOR)) return false;
                if (TRAVEL_WEAPON != null && !player.getMainHandItem().is(TRAVEL_WEAPON)) return false;
                Object patch = getPatch.invoke(null, player);
                boolean stillMirrored = (boolean) patch.getClass().getMethod("isMirrorMode").invoke(patch);
                checks.put("offhand_mirror_cleared", !stillMirrored);
                if (stillMirrored) failures.add("Mirror mode did not clear after restoring mainhand weapon and shield");
                checks.put("travel_equipment_synced", TRAVEL_ARMOR != null && TRAVEL_WEAPON != null);
                checks.put("pehkui_travel_scale", scale(player, 0));
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                shot("travel-equipment");
                advance(Step.INVENTORY);
            }
            case INVENTORY -> {
                mc.options.hideGui = false;
                mc.setScreen(new InventoryScreen(player));
                shot("travel-inventory");
                advance(Step.TRAVEL_USE);
            }
            case TRAVEL_USE -> {
                if (mc.screen != null) mc.setScreen(null);
                if (TRAVEL_WEAPON == null) {
                    advance(Step.REMOVE);
                    return false;
                }
                if (age == 1) {
                    checks.put("travel_weapon_use_result", mc.gameMode.useItem(player, InteractionHand.MAIN_HAND).name());
                    return false;
                }
                if (age < 12) return false;
                mc.gameMode.releaseUsingItem(player);
                advance(Step.REMOVE);
            }
            case REMOVE -> {
                if (age < 8) return false;
                run(mc, serverPlayer -> {
                    travelCooldown = TRAVEL_WEAPON != null && serverPlayer.getCooldowns().isOnCooldown(TRAVEL_WEAPON);
                    distant.discard();
                    equipAccessory(serverPlayer, ItemStack.EMPTY);
                    scale(serverPlayer, 1.0F);
                    serverPlayer.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
                    serverPlayer.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    serverPlayer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
                    ItemStack boots = serverPlayer.getItemBySlot(EquipmentSlot.FEET);
                    boots.setDamageValue(boots.getMaxDamage() - 1);
                    boots.hurtAndBreak(12, serverPlayer,
                            entity -> entity.broadcastBreakEvent(EquipmentSlot.FEET));
                });
                advance(Step.DEATH);
            }
            case DEATH -> {
                if (age < 10 || !player.getMainHandItem().is(Items.DIAMOND_SWORD)) return false;
                if (!player.getOffhandItem().isEmpty() || !player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                        || !player.getItemBySlot(EquipmentSlot.FEET).isEmpty()) {
                    throw new IllegalStateException("Equipment removal or breakage did not synchronize");
                }
                checks.put("equipment_removed_broken_and_weapon_switched", true);
                checks.put("travel_weapon_server_cooldown", travelCooldown);
                departed = player;
                departedWorld = mc.level;
                attack(player);
                run(mc, ServerPlayer::kill);
                advance(Step.RESPAWN);
            }
            case RESPAWN -> {
                if (player == departed) {
                    if (age == 20 && ModList.get().isLoaded("revive_me")) {
                        run(mc, GameplayScenario::giveUpIfFallen);
                    }
                    if (mc.screen instanceof DeathScreen) player.respawn();
                    return false;
                }
                if (!player.isAlive() || mc.screen != null) return false;
                checks.put("respawn_new_player", true);
                mc.options.hideGui = true;
                run(mc, serverPlayer -> {
                    equip(serverPlayer);
                    serverPlayer.teleportTo(serverPlayer.serverLevel(), 512.5, -60, 512.5, 0, 0);
                });
                mode(player, true);
                advance(Step.TELEPORT);
            }
            case TELEPORT -> {
                if (age < 40 || player.distanceToSqr(512.5, -60, 512.5) > 1 || !player.getMainHandItem().is(Items.IRON_SWORD)) return false;
                requireArmor(player);
                checks.put("teleport_and_respawn_equipment", true);
                shot("respawn-teleport");
                advance(Step.NETHER);
            }
            case NETHER -> {
                run(mc, serverPlayer -> {
                    ServerLevel level = serverPlayer.getServer().getLevel(Level.NETHER);
                    if (level == null) throw new IllegalStateException("Missing Nether");
                    // A sealed platform isolates the world change from terrain and ambient mobs.
                    for (BlockPos pos : BlockPos.betweenClosed(-2, 118, -2, 2, 122, 2)) {
                        boolean wall = Math.abs(pos.getX()) == 2 || Math.abs(pos.getZ()) == 2;
                        level.setBlockAndUpdate(pos, (wall || pos.getY() == 118 || pos.getY() == 122
                                ? Blocks.GLOWSTONE : Blocks.AIR).defaultBlockState());
                    }
                    serverPlayer.teleportTo(level, 0.5, 119, 0.5, 0, 0);
                });
                advance(Step.OVERWORLD);
            }
            case OVERWORLD -> {
                if (!mc.level.dimension().equals(Level.NETHER) || mc.level == departedWorld) return false;
                if (age < 30) return false;
                checks.put("nether_new_level", true);
                shot("nether");
                advance(Step.RELOAD);
            }
            case RELOAD -> {
                if (age == 1) {
                    departedWorld = mc.level;
                    run(mc, serverPlayer -> serverPlayer.teleportTo(serverPlayer.getServer().overworld(), 0.5, -60, 0.5, 0, 0));
                    return false;
                }
                if (!mc.level.dimension().equals(Level.OVERWORLD) || mc.level == departedWorld) return false;
                checks.put("overworld_new_level", true);
                pending = mc.reloadResourcePacks();
                advance(Step.LEAVE);
            }
            case LEAVE -> {
                if (age == 15) {
                    requireArmor(player);
                    checks.put("resource_reload_completed", true);
                    shot("post-reload");
                }
                if (age < 25) return false;
                checkDiagnostics(mc);
                departed = player;
                departedWorld = mc.level;
                mc.level.disconnect();
                mc.clearLevel(new TitleScreen());
                advance(Step.REJOIN);
            }
            case REJOIN -> {
                if (age == 1 && mc.screen instanceof TitleScreen) {
                    mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
                    return false;
                }
                if (player == null || mc.level == null || mc.screen != null || mc.getOverlay() != null) return false;
                if (age < 15 || !player.getMainHandItem().is(Items.IRON_SWORD) || !mc.level.hasChunkAt(player.blockPosition())) return false;
                if (player == departed || mc.level == departedWorld) throw new IllegalStateException("Rejoin retained the previous player or world");
                requireArmor(player);
                checks.put("rejoin_new_level_player_and_saved_equipment", true);
                mode(player, true);
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                checks.put("pehkui_rejoin_scale", scale(player, 0));
                shot("post-rejoin");
                run(mc, this::targets);
                advance(Step.REJOIN_BATTLE);
            }
            case REJOIN_BATTLE -> {
                if (age < 20) return false;
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                attack(player);
                shot("post-rejoin-attack");
                advance(Step.REJOIN_HIT);
            }
            case REJOIN_HIT -> {
                if (age < 26 || nearHits == 0 && age < 100) return false;
                verifyAttack("post_rejoin_combat");
                advance(Step.DONE);
                if (!failures.isEmpty()) throw new IllegalStateException("Gameplay check failures: " + failures);
                return true;
            }
            case DONE -> { return true; }
        }
        return false;
    }

    // Revive Me 4.9.2 sets TARGETABLE on timeout. Use the same action as its give-up handler.
    private static void giveUpIfFallen(ServerPlayer player) throws ReflectiveOperationException {
        Class<?> type = Class.forName("invoker54.reviveme.common.capability.FallenCapability");
        Object fallen = type.getMethod("get", LivingEntity.class).invoke(null, player);
        Class<?> config = Class.forName("invoker54.reviveme.common.config.ReviveMeConfig");
        if (config.getField("canGiveUp").getBoolean(null) && (boolean) type.getMethod("isFallen").invoke(fallen)) {
            type.getMethod("forceDeath").invoke(fallen);
        }
    }

    private void advance(Step next) {
        step = next;
        age = 0;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        System.out.println("[awakebench] gameplay: " + step);
    }

    private void shot(String name) { capture = name; }

    void bodySubmitted(LivingEntity entity) {
        if (entity == Minecraft.getInstance().player) bodyDrawn = true;
    }

    void render(Minecraft mc, TickEvent.Phase phase) throws Exception {
        if (phase == TickEvent.Phase.START) {
            bodyDrawn = false;
            return;
        }
        if (capture == null || mc.player == null || mc.level == null || mc.getOverlay() != null
                || mc.screen != null && !(mc.screen instanceof InventoryScreen)) return;
        boolean active = false;
        String pack = "none";
        if (ModList.get().isLoaded("oculus") || ModList.get().isLoaded("iris")) {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            active = (boolean) api.getMethod("isShaderPackInUse").invoke(api.getMethod("getInstance").invoke(null));
            if (active) pack = (String) Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPackName").invoke(null);
        }
        if (active != shaders) return;
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(capture + ".png"));
            // A valid Trim tag and body submission both survived the lost gold overlay.
            boolean negative = capture.equals("trim-negative");
            boolean positive = capture.equals("equipment-battle") || trimCheck
                    && (capture.equals("trim-reequipped") || capture.equals("post-reload"));
            if ((positive || negative) && !active && image.getWidth() == 1280 && image.getHeight() == 720) {
                int gold = 0;
                for (int y = 395; y < 456; y++) {
                    for (int x = 600; x < 663; x++) {
                        int pixel = image.getPixelRGBA(x, y);
                        int red = pixel & 255, green = pixel >> 8 & 255, blue = pixel >> 16 & 255;
                        if (red > 95 && green > 70 && red > green && green > blue * 1.5) gold++;
                    }
                }
                checks.put(capture.equals("equipment-battle") ? "gold_chest_pixels" : capture + "_gold_pixels", gold);
                if (negative ? gold >= 60 : gold < 60) failures.add("Unexpected gold count " + gold + " in " + capture);
            }
        }
        captures.put(capture, Map.of("shader_active", active, "shader_pack", pack, "epic_body_submitted", bodyDrawn));
        capture = null;
    }

    private void run(Minecraft mc, ServerAction action) {
        var server = mc.getSingleplayerServer();
        if (server == null) throw new IllegalStateException("Expected an integrated server");
        pending = server.submit(() -> {
            try { action.run(server.getPlayerList().getPlayers().get(0)); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        });
    }

    private void mode(LocalPlayer player, boolean battle) throws ReflectiveOperationException {
        if (getPatch == null) getPatch = Class.forName("yesman.epicfight.world.capabilities.EpicFightCapabilities")
                .getMethod("getPlayerPatch", Player.class);
        Object patch = getPatch.invoke(null, player);
        if (patch == null) throw new IllegalStateException("Missing local player patch");
        patch.getClass().getMethod(battle ? "toEpicFightMode" : "toVanillaMode", boolean.class).invoke(patch, true);
        if ((boolean) patch.getClass().getMethod("isEpicFightMode").invoke(patch) != battle) {
            throw new IllegalStateException("Epic Fight did not switch mode");
        }
    }

    private void attack(LocalPlayer player) throws ReflectiveOperationException {
        if (attack == null) {
            Class<?> engine = Class.forName("yesman.epicfight.client.ClientEngine");
            controls = engine.getField("controlEngine").get(engine.getMethod("getInstance").invoke(null));
            attack = controls.getClass().getDeclaredMethod("maybeAttack");
            attack.setAccessible(true);
        }
        Object patch = getPatch.invoke(null, player);
        if (!(boolean) patch.getClass().getMethod("canPlayAttackAnimation").invoke(patch)) {
            failures.add("Basic attack unavailable at " + step);
            return;
        }
        requestedTick = Minecraft.getInstance().getSingleplayerServer().getTickCount();
        attack.invoke(controls);
    }

    private void verifyAttack(String name) {
        checks.put(name, Map.of("near_hits", nearHits, "far_hits", distantHits, "near_damage", nearDamage,
                "request_to_first_damage_server_ticks", firstHitDelay));
        if (nearHits != 1 || distantHits != 0) failures.add("Unexpected authoritative basic attack: " + name);
    }

    void hurt(LivingDamageEvent event) {
        if (event.getAmount() <= 0) return;
        if (event.getSource().getEntity() instanceof ServerPlayer) {
            if (event.getEntity() == near) {
                if (nearHits == 0) firstHitDelay = near.getServer().getTickCount() - requestedTick;
                nearDamage += event.getAmount();
                nearHits++;
            }
            if (event.getEntity() == distant) distantHits++;
        }
        if (event.getEntity() instanceof ServerPlayer && event.getSource().getEntity() == near) hostileHits++;
    }

    private void targets(ServerPlayer player) {
        firstHitDelay = -1;
        nearHits = distantHits = 0;
        nearDamage = 0;
        near = zombie(player, 1.7);
        distant = zombie(player, 12);
    }

    private Zombie zombie(ServerPlayer player, double distance) {
        var level = player.serverLevel();
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) throw new IllegalStateException("Cannot create zombie");
        zombie.moveTo(player.getX(), player.getY(), player.getZ() + distance, 180, 0);
        zombie.setYHeadRot(180);
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        if (!level.addFreshEntity(zombie)) throw new IllegalStateException("Cannot spawn zombie");
        return zombie;
    }

    private static Item item(String name) {
        var id = ResourceLocation.tryParse(name);
        return ForgeRegistries.ITEMS.containsKey(id) ? ForgeRegistries.ITEMS.getValue(id) : null;
    }

    private static float scale(Entity entity, float value) throws ReflectiveOperationException {
        if (!ModList.get().isLoaded("pehkui")) return 1.0F;
        Object base = Class.forName("virtuoel.pehkui.api.ScaleTypes").getField("BASE").get(null);
        Object data = base.getClass().getMethod("getScaleData", Entity.class).invoke(base, entity);
        if (value > 0) data.getClass().getMethod("setScale", float.class).invoke(data, value);
        return (float) data.getClass().getMethod("getScale").invoke(data);
    }

    private static void equipIron(ServerPlayer player) {
        var registries = player.level().registryAccess();
        for (var item : List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)) {
            var stack = new ItemStack(item);
            var material = item == Items.IRON_CHESTPLATE ? TrimMaterials.DIAMOND : TrimMaterials.REDSTONE;
            ArmorTrim.setTrim(registries, stack, new ArmorTrim(
                    registries.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(material),
                    registries.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.COAST)));
            player.setItemSlot(LivingEntity.getEquipmentSlotForItem(stack), stack);
        }
    }

    private static void equip(ServerPlayer player) {
        var chest = new ItemStack(Items.NETHERITE_CHESTPLATE);
        var registries = player.level().registryAccess();
        ArmorTrim.setTrim(registries, chest, new ArmorTrim(
                registries.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(TrimMaterials.GOLD),
                registries.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.SENTRY)));
        chest.enchant(Enchantments.ALL_DAMAGE_PROTECTION, 1);
        chest.setDamageValue(13);
        var boots = new ItemStack(Items.IRON_BOOTS);
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
        player.setItemSlot(EquipmentSlot.CHEST, chest);
        player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));
        player.setItemSlot(EquipmentSlot.FEET, boots);
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
    }

    private static void requireArmor(LocalPlayer player) {
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (!chest.is(Items.NETHERITE_CHESTPLATE) || !chest.isEnchanted() || !chest.isDamaged()
                || ArmorTrim.getTrim(player.level().registryAccess(), chest)
                          .filter(t -> t.material().is(TrimMaterials.GOLD) && t.pattern().is(TrimPatterns.SENTRY)).isEmpty()
                || !player.getItemBySlot(EquipmentSlot.HEAD).is(Items.NETHERITE_HELMET)
                || !player.getItemBySlot(EquipmentSlot.LEGS).is(Items.NETHERITE_LEGGINGS)
                || !player.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS)
                || !player.getOffhandItem().is(Items.SHIELD)) throw new IllegalStateException("Equipment not synchronized");
    }

    private void equipAccessory(ServerPlayer player, ItemStack item) throws ReflectiveOperationException {
        if (!ModList.get().isLoaded("curios") || TRAVEL_RING == null) return;
        Class<?> api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
        var capability = (LazyOptional<?>) api.getMethod("getCuriosInventory", LivingEntity.class).invoke(null, player);
        Object inventory = capability.resolve().orElseThrow();
        Class<?> handler = Class.forName("top.theillusivec4.curios.api.type.capability.ICuriosItemHandler");
        var ring = (Optional<?>) handler.getMethod("getStacksHandler", String.class).invoke(inventory, "ring");
        if (ring.isEmpty()) { accessory = "ring slot unavailable"; return; }
        Class<?> stacksHandler = Class.forName("top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler");
        var stacks = (IItemHandlerModifiable) stacksHandler.getMethod("getStacks").invoke(ring.get());
        if (stacks.getSlots() == 0) { accessory = "ring slot unavailable"; return; }
        if (item.isEmpty() && !stacks.getStackInSlot(0).is(TRAVEL_RING)) {
            accessory = "ring missing at removal";
            return;
        }
        if (!item.isEmpty() && !stacks.isItemValid(0, item)) {
            accessory = "ring not valid";
            return;
        }
        stacks.setStackInSlot(0, item);
        if (!ItemStack.matches(stacks.getStackInSlot(0), item)) throw new IllegalStateException("Curios rejected ring transition");
        accessory = item.isEmpty() ? "equipped then removed" : "equipped";
    }

    private void checkDiagnostics(Minecraft mc) throws Exception {
        if (!ModList.get().isLoaded("epicfight_awake")) return;
        checks.put("awake_status_command_handled", ClientCommandHandler.runCommand("efawake status"));
        checks.put("awake_diagnostics_command_handled", ClientCommandHandler.runCommand("efawake diagnostics"));
        Path reports = mc.gameDirectory.toPath().resolve("logs").resolve("epicfight-awake");
        if (Files.isDirectory(reports)) {
            try (var files = Files.list(reports)) {
                long count = files.filter(Files::isRegularFile).count();
                checks.put("awake_diagnostic_report_files", count);
                if (count == 0) failures.add("No local diagnostic report");
            }
        } else failures.add("Missing local diagnostic directory");
    }

    @FunctionalInterface
    private interface ServerAction {
        void run(ServerPlayer player) throws ReflectiveOperationException;
    }
}
