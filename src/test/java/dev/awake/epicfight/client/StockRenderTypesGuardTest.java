// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.awake.epicfight.HookChecks;
import dev.awake.epicfight.mixin.AwakeMixins;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StockRenderTypesGuardTest {
    private static final class CleanTarget {}

    private static Class<?> defineWithMergedMixins(String simpleName, String... mixinNames) {
        String binaryName = "dev.awake.epicfight.client." + simpleName;
        String internalName = binaryName.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, internalName, null, "java/lang/Object", null);
        for (int i = 0; i < mixinNames.length; i++) {
            MethodVisitor mv = writer.visitMethod(Opcodes.ACC_PUBLIC, "hook" + i, "()V", null, null);
            AnnotationVisitor av = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", true);
            av.visit("mixin", mixinNames[i]);
            av.visit("priority", 1000);
            av.visitEnd();
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 1);
            mv.visitEnd();
        }
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        return new ClassLoader(StockRenderTypesGuardTest.class.getClassLoader()) {
            Class<?> loadGenerated() {
                return defineClass(binaryName, bytes, 0, bytes.length);
            }
        }.loadGenerated();
    }

    @Test
    void detectsMixinMergedProvenanceEvenWhenClassInfoIsEmpty() {
        Class<?> awakeOnly = defineWithMergedMixins("SyntheticAwakeOnlyTarget",
                "dev.awake.epicfight.mixin.client.TriangleSortingMixin");
        Class<?> withForeign = defineWithMergedMixins("SyntheticForeignMergedTarget",
                "dev.awake.epicfight.mixin.client.TriangleSortingMixin",
                "com.example.mod.mixin.ForeignMixin");

        // Without a live Mixin host service (plain JUnit), default lookup fails closed.
        assertFalse(StockRenderTypes.stockHooks(CleanTarget.class));
        assertFalse(HookChecks.stockHooks(CleanTarget.class));
        assertEquals(Set.of("unknown"), StockRenderTypes.foreignHooks(CleanTarget.class));
        assertEquals(Set.of("unknown"), HookChecks.foreignHooks(CleanTarget.class));

        // Simulate ModernFix clearing Mixin ClassInfo (empty lookup result) and verify @MixinMerged detection.
        HookChecks.setClassInfoLookupForTest(name -> java.util.List.of());
        try {
            assertTrue(StockRenderTypes.stockHooks(CleanTarget.class, name -> java.util.List.of()));
            assertTrue(HookChecks.stockHooks(CleanTarget.class));

            assertTrue(StockRenderTypes.stockHooks(awakeOnly, name -> java.util.List.of()));
            assertTrue(HookChecks.stockHooks(awakeOnly));

            assertFalse(StockRenderTypes.stockHooks(withForeign, name -> java.util.List.of()));
            assertFalse(HookChecks.stockHooks(withForeign));
            assertEquals(Set.of("com.example.mod.mixin.ForeignMixin"),
                    StockRenderTypes.foreignHooks(withForeign, name -> java.util.List.of()));
            assertEquals(Set.of("com.example.mod.mixin.ForeignMixin"), HookChecks.foreignHooks(withForeign));
        } finally {
            HookChecks.setClassInfoLookupForTest(null);
        }
    }

    @Test
    void shaderSamplerAndOculusUploadAllowlistsEnforcePinnedVersionsAndHooks() {
        Map<String, String> versions = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "immediatelyfast", "1.5.5",
                "modernfix", "5.27.91",
                "particle_core", "0.3.3",
                "epicfight", "20.15.5"
        );
        Set<String> shaderHooks = Set.of(ShaderSamplers.OCULUS_SHADER_MIXIN, ShaderSamplers.EMBEDDIUM_SHADER_MIXIN);
        assertTrue(ShaderSamplers.supportedShaderHooks((id, v) -> v.equals(versions.get(id)), versions::containsKey, Set.of()));
        assertTrue(ShaderSamplers.supportedShaderHooks((id, v) -> v.equals(versions.get(id)), versions::containsKey, shaderHooks));
        assertFalse(ShaderSamplers.supportedShaderHooks((id, v) -> v.equals(versions.get(id)), id -> id.equals("iris"), shaderHooks));
        assertFalse(ShaderSamplers.supportedShaderHooks((id, v) -> v.equals(versions.get(id)), versions::containsKey,
                Set.of("com.example.ForeignShaderMixin")));

        Set<String> builderHooks = Set.of(
                "yesman.epicfight.mixin.client.MixinBufferBuilder",
                "yesman.epicfight.mixin.client.MixinBufferBuilderIris",
                "net.irisshaders.iris.mixin.vertices.MixinBufferBuilder",
                "me.jellysquid.mods.sodium.mixin.core.render.immediate.consumer.BufferBuilderMixin",
                "org.embeddedt.modernfix.common.mixin.bugfix.buffer_builder_leak.BufferBuilderMixin",
                "net.raphimc.immediatelyfast.injection.mixins.core.MixinBufferBuilder",
                "me.fzzyhmstrs.particle_core.mixins.BufferBuilderVertexMixin"
        );
        Set<String> uploaderHooks = Set.of("net.raphimc.immediatelyfast.injection.mixins.hud_batching.compat.MixinBufferRenderer");
        Set<String> vbHooks = Set.of(
                "net.irisshaders.iris.mixin.MixinVertexBuffer",
                "me.jellysquid.mods.sodium.mixin.features.render.immediate.buffer_builder.VertexBufferMixin",
                "net.raphimc.immediatelyfast.injection.mixins.fast_buffer_upload.MixinVertexBuffer"
        );
        assertTrue(StreamDraw.supportedOculusUploadHooks(
                (id, v) -> v.equals(versions.get(id)), versions::containsKey, false,
                builderHooks, uploaderHooks, vbHooks, shaderHooks));
        assertFalse(StreamDraw.supportedOculusUploadHooks(
                (id, v) -> v.equals(versions.get(id)), versions::containsKey, true,
                builderHooks, uploaderHooks, vbHooks, shaderHooks));
        assertFalse(StreamDraw.supportedOculusUploadHooks(
                (id, v) -> v.equals(versions.get(id)), versions::containsKey, false,
                builderHooks, Set.of("com.example.OtherUploaderMixin"), vbHooks, shaderHooks));
        assertFalse(StreamDraw.supportedOculusUploadHooks(
                (id, v) -> v.equals(versions.get(id)), versions::containsKey, false,
                builderHooks, uploaderHooks, Set.of("com.example.OtherVbMixin"), shaderHooks));
        Map<String, String> oldEf = Map.of(
                "oculus", "1.8.0",
                "embeddium", "0.3.31",
                "immediatelyfast", "1.5.5",
                "modernfix", "5.27.91",
                "particle_core", "0.3.3",
                "epicfight", "20.14.17"
        );
        assertFalse(StreamDraw.supportedOculusUploadHooks(
                (id, v) -> v.equals(oldEf.get(id)), oldEf::containsKey, false,
                builderHooks, uploaderHooks, vbHooks, shaderHooks));
    }

    @Test
    void everyMixinDeclaredInMixinsJsonIsConfiguredInAwakeMixins() throws Exception {
        AwakeMixins plugin = new AwakeMixins();
        try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/epicfight_awake.mixins.json"));
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            String pkg = root.get("package").getAsString();
            for (String section : new String[]{"mixins", "client"}) {
                JsonArray list = root.getAsJsonArray(section);
                for (JsonElement element : list) {
                    String mixinClass = pkg + "." + element.getAsString();
                    assertDoesNotThrow(() -> plugin.shouldApplyMixin("target.Dummy", mixinClass),
                            "Missing config branch in AwakeMixins for " + mixinClass);
                }
            }
        }
    }
}
