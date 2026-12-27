// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.util.Annotations;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OculusSegmentSortTest {
    @Test
    void builderAllowlistAcceptsModernFix527And528AndRejectsUnknownOrMismatchedHooks() {
        Map<String, String> versions = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "modernfix", "5.27.91",
                "immediatelyfast", "1.5.5",
                "particle_core", "0.3.3",
                "epicfight", "20.15.5"
        );
        Set<String> sagiHooks = Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilder",
                "yesman.epicfight.mixin.client.MixinBufferBuilderIris",
                "net.irisshaders.iris.mixin.vertices.MixinBufferBuilder",
                "net.irisshaders.iris.mixin.vertices.block_rendering.MixinBufferBuilder_SeparateAo",
                "net.irisshaders.batchedentityrendering.mixin.MixinBufferBuilder",
                "net.irisshaders.batchedentityrendering.mixin.MixinBufferBuilder_SegmentRendering",
                "me.jellysquid.mods.sodium.mixin.core.render.immediate.consumer.BufferBuilderMixin",
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.sorting.BufferBuilderMixin",
                "org.embeddedt.modernfix.common.mixin.bugfix.buffer_builder_leak.BufferBuilderMixin",
                "net.raphimc.immediatelyfast.injection.mixins.core.MixinBufferBuilder",
                "me.fzzyhmstrs.particle_core.mixins.BufferBuilderVertexMixin"
        );
        assertTrue(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(versions.get(id)), sagiHooks));

        Map<String, String> mf528 = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "modernfix", "5.28.9",
                "immediatelyfast", "1.5.5",
                "particle_core", "0.3.3",
                "epicfight", "20.15.5"
        );
        assertTrue(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(mf528.get(id)), sagiHooks));

        Map<String, String> wrongEf = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "modernfix", "5.27.91",
                "immediatelyfast", "1.5.5",
                "particle_core", "0.3.3",
                "epicfight", "20.14.17"
        );
        assertFalse(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(wrongEf.get(id)), sagiHooks));

        Map<String, String> wrongMf = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "modernfix", "5.29.0",
                "immediatelyfast", "1.5.5",
                "particle_core", "0.3.3"
        );
        assertFalse(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(wrongMf.get(id)), sagiHooks));

        Set<String> missingEpicFight = new HashSet<>(sagiHooks);
        missingEpicFight.remove("yesman.epicfight.mixin.client.MixinBufferBuilder");
        assertFalse(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(versions.get(id)), missingEpicFight));

        Set<String> withUnknown = new HashSet<>(sagiHooks);
        withUnknown.add("com.example.UnknownBufferMixin");
        assertFalse(OculusSegmentSort.supportedBuilderHooks((id, ver) -> ver.equals(versions.get(id)), withUnknown));
    }

    @Test
    void oculusSegmentMixinRedirectsAllThreeSegmentFinalizationMethods() throws Exception {
        ClassNode mixin = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.client.OculusSegmentMixin").accept(mixin, ClassReader.SKIP_CODE);
        List<List<String>> redirectMethods = mixin.methods.stream()
                .map(m -> Annotations.getVisible(m, Redirect.class))
                .filter(Objects::nonNull)
                .map(a -> {
                    assertEquals(0, (int) Annotations.getValue(a, "require", -1));
                    return Annotations.<List<String>>getValue(a, "method");
                })
                .toList();
        assertEquals(2, redirectMethods.size());
        assertTrue(redirectMethods.stream().anyMatch(m -> m.containsAll(List.of("m_6299_", "getSegments", "getSegmentsForType"))));
        assertTrue(redirectMethods.stream().anyMatch(m -> m.containsAll(List.of("getBuffer", "getSegments", "getSegmentsForType"))));
    }

    @Test
    void triangleSortingMixinHasDirectSortHooksAndPriorityAfterEpicFight() throws Exception {
        ClassNode mixin = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.client.TriangleSortingMixin").accept(mixin, ClassReader.SKIP_CODE);
        int priority = Annotations.getValue(Annotations.getInvisible(mixin, Mixin.class), "priority", 1000);
        assertEquals(1100, priority);

        Set<String> injectedMethods = new HashSet<>();
        for (var method : mixin.methods) {
            var inject = Annotations.getVisible(method, Inject.class);
            if (inject != null) {
                List<String> targets = Annotations.getValue(inject, "method");
                if (targets != null) injectedMethods.addAll(targets);
            }
        }
        assertTrue(injectedMethods.contains("makeTrianglesSortingPoints()[Lorg/joml/Vector3f;"));
        assertTrue(injectedMethods.contains("putSortedTriangleIndices"));
        assertTrue(injectedMethods.contains("getSortState"));
        assertTrue(injectedMethods.contains("m_166770_"));
        assertTrue(injectedMethods.contains("restoreSortState"));
        assertTrue(injectedMethods.contains("m_166775_"));
        assertTrue(injectedMethods.contains("reset"));
        assertTrue(injectedMethods.contains("discard"));
    }
}
