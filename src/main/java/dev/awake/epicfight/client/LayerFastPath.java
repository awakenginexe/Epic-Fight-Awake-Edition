// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.mixin.client.VanillaPartAccess;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EquipmentSlot;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.client.model.SkinnedMesh.SkinnedMeshPart;
import yesman.epicfight.api.client.model.rebake.RebakedMesh;
import yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Helpers for Epic Fight patched entity/armor layer dispatch and decoration fast paths. */
public final class LayerFastPath {
    private static final String[] VANILLA_ARMOR_SHEETS = buildArmorSheets();

    private static final ClassValue<Boolean> ANONYMOUS = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            return type.isAnonymousClass();
        }
    };

    private static String[] buildArmorSheets() {
        EquipmentSlot[] slots = EquipmentSlot.values();
        String[] sheets = new String[slots.length];
        for (EquipmentSlot slot : slots) {
            sheets[slot.ordinal()] = "minecraft:textures/models/armor/" + slot.getName() + ".png";
        }
        return sheets;
    }

    public static String defaultArmorSheet(EquipmentSlot slot) {
        return VANILLA_ARMOR_SHEETS[slot.ordinal()];
    }

    /**
     * Returns true when {@code layerClass} would inherit {@link PatchedItemInHandLayer} from an ancestor
     * while another layer in {@code vanillaLayers} already handles that ancestor directly.
     */
    public static boolean shouldIsolateInheritedHandLayer(Class<?> layerClass,
                                                          Map<Class<?>, ?> patchedLayers,
                                                          Map<Class<?>, ?> claimed,
                                                          List<? extends RenderLayer<?, ?>> vanillaLayers) {
        if (vanillaLayers == null || patchedLayers.containsKey(layerClass) || claimed.containsKey(layerClass)) {
            return false;
        }
        for (Class<?> ancestor = layerClass.getSuperclass();
             ancestor != null && RenderLayer.class.isAssignableFrom(ancestor);
             ancestor = ancestor.getSuperclass()) {
            Object inherited = patchedLayers.get(ancestor);
            if (inherited == null && claimed.containsKey(ancestor)) {
                return false;
            }
            if (inherited != null) {
                if (inherited.getClass() != PatchedItemInHandLayer.class) {
                    return false;
                }
                for (RenderLayer<?, ?> sibling : vanillaLayers) {
                    Class<?> siblingClass = sibling.getClass();
                    if (isAnonymous(siblingClass)) siblingClass = siblingClass.getSuperclass();
                    if (siblingClass == ancestor) {
                        return true;
                    }
                    Object siblingHandler = patchedLayers.get(siblingClass);
                    if (siblingHandler != null && siblingHandler.getClass() == PatchedItemInHandLayer.class
                            && siblingClass != layerClass) {
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    public static boolean isArmorPassEligible(boolean firstPersonModel, boolean sameModel,
                                              boolean repeated, boolean rebaked,
                                              boolean hasVertexTints, int extraPassesCount,
                                              int capturedPassesCount) {
        if (firstPersonModel || !sameModel) return false;
        boolean rebakedEligible = !rebaked || !hasVertexTints;
        boolean rebakedMultiPass = rebaked && (extraPassesCount > 1 || capturedPassesCount > 1);
        return (repeated || rebakedMultiPass) && rebakedEligible;
    }

    public static boolean hasDynamicParts(SkinnedMesh mesh) {
        if (mesh == null) return true;
        for (SkinnedMeshPart part : mesh.getAllParts()) {
            if (part == null) continue;
            if (!((Object) part instanceof VanillaPartAccess access)
                    || !RetainedGeometry.isStaticTrace(access.awake$vanillaPartTracer())) {
                return true;
            }
        }
        return false;
    }

    public static boolean canSkipArmorSourceAnimation(SkinnedMesh mesh, Model armorModel) {
        if (mesh == null || armorModel == null) return false;
        boolean hasDynamic = ((Object) mesh instanceof RebakedMeshAccess access)
                ? access.awake$hasDynamicParts()
                : hasDynamicParts(mesh);
        return canSkipArmorSourceAnimation(hasDynamic, mesh instanceof RebakedMesh,
                armorModel.getClass() == HumanoidModel.class);
    }

    static boolean canSkipArmorSourceAnimation(boolean hasDynamicParts, boolean isRebakedMesh,
                                               boolean isStockHumanoidModel) {
        return !hasDynamicParts && (isRebakedMesh || isStockHumanoidModel);
    }

    private static final class DecorationsSupport {
        static final boolean STOCK = StockRenderTypes.stockHooks(EntityDecorations.class);
    }

    public interface DecorationsAccess {
        boolean awake$hasColors();
        boolean awake$hasLights();
        boolean awake$hasOverlay();
        boolean awake$hasDecorationOverlays();
    }

    private LayerFastPath() {}

    public static boolean isAnonymous(Class<?> type) {
        return ANONYMOUS.get(type);
    }

    public static boolean stockDecorations() {
        return DecorationsSupport.STOCK;
    }

    public static String formatArmorResource(Locale locale, String format, Object[] args) {
        if (args != null) {
            if ("_%s".equals(format) && args.length == 1) {
                return "_" + args[0];
            }
            if ("%s:textures/models/armor/%s_layer_%d%s.png".equals(format) && args.length == 4) {
                return args[0] + ":textures/models/armor/" + args[1] + "_layer_" + args[2] + args[3] + ".png";
            }
        }
        return String.format(locale, format, args);
    }

    public static String formatArmorTexturePath(String format, Object[] args) {
        if ("%s/epicfight/%s".equals(format) && args != null && args.length == 2) {
            return args[0] + "/epicfight/" + args[1];
        }
        return String.format(format, args);
    }
}
