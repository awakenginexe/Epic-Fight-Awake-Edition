// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.util.Annotations;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayerOptimizationTest {
    private static class BaseLayer {}

    @Test
    void anonymousClassCacheMatchesReflectionAcrossRendererLayerClasses() {
        class NamedLayer extends BaseLayer {}
        List<BaseLayer> vanillaLayers = List.of(new BaseLayer(), new NamedLayer(), new BaseLayer() {}, new NamedLayer() {});
        for (int repeat = 0; repeat < 10; repeat++) {
            for (BaseLayer layer : vanillaLayers) {
                Class<?> type = layer.getClass();
                assertEquals(type.isAnonymousClass(), LayerFastPath.isAnonymous(type));
            }
        }
    }

    @Test
    void armorResourceAndTexturePathFormattingMatchesStringFormatExactly() {
        String resourceFmt = "%s:textures/models/armor/%s_layer_%d%s.png";
        String suffixFmt = "_%s";
        String epicFmt = "%s/epicfight/%s";

        for (String domain : new String[]{"minecraft", "epicfight", "irons_spellbooks"}) {
            for (String material : new String[]{"diamond", "leather", "netherite"}) {
                for (int layer : new int[]{1, 2}) {
                    for (String type : new String[]{null, "overlay"}) {
                        String suffixExpected = type == null ? "" : String.format(Locale.ROOT, suffixFmt, type);
                        String suffixActual = type == null ? "" : LayerFastPath.formatArmorResource(Locale.ROOT, suffixFmt, new Object[]{type});
                        assertEquals(suffixExpected, suffixActual);

                        Object[] args = {domain, material, layer, suffixActual};
                        String expectedRes = String.format(Locale.ROOT, resourceFmt, args);
                        String actualRes = LayerFastPath.formatArmorResource(Locale.ROOT, resourceFmt, args);
                        assertEquals(expectedRes, actualRes);

                        int idx = actualRes.lastIndexOf('/');
                        Object[] epicArgs = {actualRes.substring(0, idx), actualRes.substring(idx + 1)};
                        assertEquals(String.format(epicFmt, epicArgs), LayerFastPath.formatArmorTexturePath(epicFmt, epicArgs));
                    }
                }
            }
        }
        // Unknown format strings fall back cleanly to String.format.
        assertEquals("custom-42", LayerFastPath.formatArmorResource(Locale.ROOT, "custom-%d", new Object[]{42}));
        assertEquals("other:7", LayerFastPath.formatArmorTexturePath("other:%d", new Object[]{7}));
    }

    @Test
    void layerAndWave0MixinsDeclareExpectedHooksAndPriorities() throws Exception {
        ClassNode dispatch = readMixin("dev.awake.epicfight.mixin.client.PatchedLayerDispatchMixin");
        assertEquals(List.of(
                        "awake$enterLayerBatch",
                        "awake$leaveLayerBatch",
                        "awake$cachedAnonymousCheck",
                        "awake$isolateRenderHandler",
                        "awake$flushBatchBeforePatchedLayer"),
                dispatch.methods.stream()
                        .filter(method -> {
                            var redirect = Annotations.getVisible(method, Redirect.class);
                            var inject = Annotations.getVisible(method, Inject.class);
                            return (redirect != null && Annotations.getValue(redirect, "method", false).contains("renderLayer"))
                                    || (inject != null && Annotations.getValue(inject, "method", false).contains("renderLayer"));
                        })
                        .map(method -> method.name)
                        .toList(), "Epic Fight must own the live renderLayer loop and its map lookups");
        assertTrue(dispatch.methods.stream().anyMatch(m -> m.name.equals("awake$fastOverlayCoord")));
        assertTrue(dispatch.methods.stream().anyMatch(m -> m.name.equals("awake$skipEmptyOverlayStream")));

        ClassNode decorations = readMixin("dev.awake.epicfight.mixin.client.EntityDecorationsMixin");
        assertEquals(4, decorations.methods.stream().map(m -> Annotations.getVisible(m, Inject.class)).filter(Objects::nonNull).count());

        ClassNode wearable = readMixin("dev.awake.epicfight.mixin.client.WearableTextureMixin");
        List<List<String>> wearableMethods = wearable.methods.stream()
                .map(m -> Annotations.getVisible(m, Redirect.class))
                .filter(Objects::nonNull)
                .map(a -> Annotations.<List<String>>getValue(a, "method"))
                .toList();
        assertEquals(2, wearableMethods.size());
        assertTrue(wearableMethods.stream().anyMatch(m -> m.contains("getArmorResource")));
        assertTrue(wearableMethods.stream().anyMatch(m -> m.contains("withEpicFightOverride")));

        ClassNode stuck = readMixin("dev.awake.epicfight.mixin.client.StuckInBodyLayerMixin");
        assertTrue(stuck.methods.stream().anyMatch(m -> m.name.equals("awake$skipEmptyStuckProjectiles")));

        ClassNode staticMesh = readMixin("dev.awake.epicfight.mixin.client.StaticMeshInitMixin");
        assertTrue(staticMesh.methods.stream().anyMatch(m -> m.name.equals("awake$initializePartsArray")));
        assertTrue(staticMesh.methods.stream().anyMatch(m -> m.name.equals("awake$invalidateCachedParts")));

        ClassNode armorPass = readMixin("dev.awake.epicfight.mixin.client.ArmorPassMixin");
        assertTrue(armorPass.methods.stream().anyMatch(m -> m.name.equals("awake$guardArmorPassLifecycle")));

        ClassNode samplerName = readMixin("dev.awake.epicfight.mixin.client.SamplerNameMixin");
        int samplerPriority = Annotations.getValue(Annotations.getInvisible(samplerName, Mixin.class), "priority", 1000);
        assertTrue(samplerPriority < 500, "SamplerNameMixin must run before Embeddium's priority-500 VertexBufferMixin");
    }

    private static ClassNode readMixin(String name) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(name).accept(node, ClassReader.SKIP_CODE);
        return node;
    }
}
