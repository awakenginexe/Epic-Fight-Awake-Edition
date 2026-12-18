// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.mixin.client.PatchedLayersAccess;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.layers.ElytraLayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.EventBus;
import net.minecraftforge.eventbus.ListenerList;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.client.animation.AnimationSubFileReader;
import yesman.epicfight.api.client.animation.ClientAnimator;
import yesman.epicfight.api.client.forgeevent.PrepareModelEvent;
import yesman.epicfight.api.client.model.Meshes;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.client.renderer.patched.entity.PHumanoidRenderer;
import yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.client.renderer.patched.layer.PatchedElytraLayer;
import yesman.epicfight.client.renderer.patched.layer.PatchedHeadLayer;
import yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer;
import yesman.epicfight.client.renderer.patched.layer.WearableItemLayer;
import yesman.epicfight.gameasset.Armatures;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.ZombiePatch;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DistantMobCompatibility {
    private static final Set<String> BUILTIN_PACKS = Set.of("vanilla", "mod_resources");
    private static final ResourceLocation ZOMBIE_TEXTURE = ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");
    private static final ResourceLocation ZOMBIE_IDLE = AnimationManager.idToPath(ResourceLocation.fromNamespaceAndPath("epicfight", "zombie/idle"));
    private static final Map<Class<?>, Class<?>> PATCHES = Map.of(CustomHeadLayer.class, PatchedHeadLayer.class,
            ElytraLayer.class, PatchedElytraLayer.class, ItemInHandLayer.class, PatchedItemInHandLayer.class,
            HumanoidArmorLayer.class, WearableItemLayer.class);
    private static final List<Class<?>> ZOMBIE_LAYERS = List.of(CustomHeadLayer.class, ElytraLayer.class,
            ItemInHandLayer.class, HumanoidArmorLayer.class);
    private static boolean stockResources;
    private static long checkedFrame;
    private static Object checkedVanilla, checkedPatched;
    private static String blockReason;

    private DistantMobCompatibility() {}

    public static void reload(ResourceManager resources) {
        checkedFrame = 0;
        checkedVanilla = checkedPatched = null;
        stockResources = false;
        try {
            if (!resources.listPacks().allMatch(pack -> BUILTIN_PACKS.contains(pack.packId()))
                    || resources.getResource(ZOMBIE_TEXTURE).filter(r -> r.source() instanceof VanillaPackResources).isEmpty()) {
                block("custom client resource pack or zombie texture");
                return;
            }
            var epicFight = ModList.get().getModFileById("epicfight").getFile();
            for (ResourceLocation id : List.of(Meshes.wrapLocation(Meshes.BIPED_OLD_TEX.registryName()),
                    Meshes.wrapLocation(Armatures.BIPED.registryName()), ZOMBIE_IDLE)) {
                Resource active = resources.getResource(id).orElse(null);
                if (!sameAsset(active, epicFight.findResource("assets", id.getNamespace(), id.getPath()))) {
                    block("replacement or missing stock asset " + id);
                    return;
                }
            }
            for (var type : List.of(AnimationSubFileReader.SUBFILE_CLIENT_PROPERTY, AnimationSubFileReader.SUBFILE_POV_ANIMATION)) {
                if (resources.getResource(AnimationManager.getSubAnimationFileLocation(ZOMBIE_IDLE, type)).isPresent()) {
                    block("custom zombie idle animation settings");
                    return;
                }
            }
            stockResources = true;
        } catch (IOException | RuntimeException error) {
            block("stock resources could not be verified");
            AwakeConfig.LOGGER.debug("Distant zombie resource check", error);
        }
    }

    static boolean sameAsset(Resource active, Path packaged) throws IOException {
        if (active == null) return false;
        byte[] expected = Files.readAllBytes(packaged);
        try (var stream = active.open()) {
            return Arrays.equals(expected, stream.readNBytes(expected.length + 1));
        }
    }

    static boolean allows(ZombieRenderer vanilla, PHumanoidRenderer<?, ?, ?, ?, ?> patched, long frame) {
        if (!stockResources) return false;
        if (checkedFrame != frame || checkedVanilla != vanilla || checkedPatched != patched) {
            block(check(vanilla, patched));
            checkedFrame = frame;
            checkedVanilla = vanilla;
            checkedPatched = patched;
        }
        return blockReason == null;
    }

    private static String check(ZombieRenderer vanilla, PHumanoidRenderer<?, ?, ?, ?, ?> patched) {
        if (Hooks.UNSUPPORTED != null) return Hooks.UNSUPPORTED;
        if (!noPrepareModelListeners(Hooks.FORGE_BUS)) return "Epic Fight PrepareModelEvent listeners";
        if (vanilla.getModel().getClass() != ZombieModel.class || !(patched instanceof PatchedLayersAccess access)
                || !access.awake$customLayers().isEmpty()) return "custom zombie model or animated layers";
        try {
            Object layers = Hooks.VANILLA_LAYERS.get(vanilla);
            return layers instanceof List<?> list && stockLayers(list, access.awake$patchedLayers())
                    ? null : "custom zombie render layers";
        } catch (IllegalAccessException | RuntimeException error) {
            return "zombie render layers could not be verified";
        }
    }

    static boolean stockLayers(List<?> vanilla, Map<Class<?>, ?> patched) {
        if (vanilla.size() != PATCHES.size()) return false;
        int index = 0;
        for (Class<?> expected : ZOMBIE_LAYERS) {
            Object layer = patched.get(expected);
            if (vanilla.get(index++).getClass() != expected || layer == null || layer.getClass() != PATCHES.get(expected)) return false;
        }
        return true;
    }

    static int busId(IEventBus bus) {
        if (bus.getClass() != EventBus.class) return -1;
        try {
            Field field = EventBus.class.getDeclaredField("busID");
            return field.trySetAccessible() ? field.getInt(bus) : -1;
        } catch (ReflectiveOperationException | RuntimeException error) {
            return -1;
        }
    }

    static boolean noPrepareModelListeners(int bus) {
        if (bus < 0) return false;
        for (var listener : PrepareModelListeners.LIST.getListeners(bus)) {
            if (!(listener instanceof EventPriority)) return false;
        }
        return true;
    }

    private static final class PrepareModelListeners {
        private static final ListenerList LIST = new PrepareModelEvent(null, null, null, null, null, 0, 0).getListenerList();
    }

    private static void block(String reason) {
        if (!Objects.equals(reason, blockReason) && reason != null) {
            AwakeConfig.LOGGER.info("Distant zombie rendering uses Epic Fight's full path because of {}", reason);
        }
        blockReason = reason;
    }

    private static final class Hooks {
        private static final int FORGE_BUS = busId(MinecraftForge.EVENT_BUS);
        private static final Field VANILLA_LAYERS = vanillaLayers();
        private static final String UNSUPPORTED = unsupported();

        private static Field vanillaLayers() {
            try {
                return ObfuscationReflectionHelper.findField(LivingEntityRenderer.class, "f_115291_");
            } catch (RuntimeException error) {
                return null;
            }
        }

        private static String unsupported() {
            if (FORGE_BUS < 0 || VANILLA_LAYERS == null) return "unavailable Forge compatibility hooks";
            ModList mods = ModList.get();
            if (hasUnvalidatedRenderer(mods::isLoaded,
                    DistantMobCompatibility.class.getClassLoader().getResource("net/optifine/Config.class") != null)) {
                return "an unvalidated shader renderer";
            }
            for (Class<?> type : List.of(RenderEngine.class, RenderEngine.Events.class, PatchedEntityRenderer.class,
                    PatchedLivingEntityRenderer.class, PHumanoidRenderer.class, SkinnedMesh.class, ModelPart.class,
                    HumanoidModel.class, ZombieModel.class, ClientAnimator.class, LivingEntityPatch.class, ZombiePatch.class)) {
                String foreign = foreignMixin(type);
                if (foreign != null) return foreign;
            }
            for (Class<?> type = ZombieRenderer.class; type != Object.class; type = type.getSuperclass()) {
                String foreign = foreignMixin(type);
                if (foreign != null) return foreign;
            }
            return null;
        }

        private static String foreignMixin(Class<?> type) {
            return foreignHookReason(StockRenderTypes.foreignHooks(type));
        }
    }

    static boolean hasUnvalidatedRenderer(java.util.function.Predicate<String> isLoaded, boolean optifineClass) {
        return optifineClass || isLoaded.test("oculus") || isLoaded.test("iris")
                || isLoaded.test("vulkanmod") || isLoaded.test("optifine");
    }

    static String foreignHookReason(Set<String> hooks) {
        for (String name : hooks) {
            if (!name.startsWith("yesman.epicfight.mixin.")) return "renderer mixin " + name;
        }
        return null;
    }
}
