// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.awake.epicfight.mixin.AwakeMixins;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.util.Annotations;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MixinAliasSafetyTest {
    private static final String SHADOW_DESC = Type.getDescriptor(Shadow.class);
    private static final String ACCESSOR_DESC = Type.getDescriptor(Accessor.class);
    private static final String INVOKER_DESC = Type.getDescriptor(Invoker.class);

    @Test
    void noMixinUsesAliasedShadowAndAllMojangAccessorsMatchRefmapAndSrg() throws Exception {
        JsonObject mixinConfig = readJson("epicfight_awake.mixins.json");
        String refmapName = mixinConfig.get("refmap").getAsString();
        JsonObject refmap = readJson(refmapName);
        JsonObject mappings = refmap.getAsJsonObject("mappings");
        JsonObject searge = refmap.getAsJsonObject("data").getAsJsonObject("searge");

        Path srgJar = findSrgJar();
        List<String> allMixins = new ArrayList<>();
        addEntries(mixinConfig, "mixins", allMixins);
        addEntries(mixinConfig, "client", allMixins);
        assertFalse(allMixins.isEmpty());

        AwakeMixins plugin = new AwakeMixins();
        Map<String, Map<String, String>> accessorsByTarget = new HashMap<>();

        try (JarFile jar = srgJar != null ? new JarFile(srgJar.toFile()) : null) {
            for (String rel : allMixins) {
                String fqcn = "dev.awake.epicfight.mixin." + rel;
                assertDoesNotThrow(() -> plugin.shouldApplyMixin("dummy.Target", fqcn),
                        "AwakeMixins missing config entry for " + fqcn);

                ClassNode mixinNode = readClass(fqcn);
                List<String> targets = resolveTargets(mixinNode);
                assertFalse(targets.isEmpty(), "No @Mixin target on " + fqcn);
                assertFalse(targets.contains("com/mojang/blaze3d/vertex/DefaultedVertexConsumer"),
                        "Do not target DefaultedVertexConsumer directly (triggers Mixin 0.8.5 hasMixinTargetInHierarchy rewrite on Oculus BufferBuilder): " + fqcn);

                for (FieldNode field : mixinNode.fields) {
                    AnnotationNode shadow = findAnnotation(field.visibleAnnotations, field.invisibleAnnotations, SHADOW_DESC);
                    if (shadow != null) {
                        List<?> aliases = Annotations.getValue(shadow, "aliases");
                        assertTrue(aliases == null || aliases.isEmpty(),
                                "@Shadow field must not declare aliases (breaks under AT/non-private SRG): "
                                        + fqcn + "#" + field.name);
                    }
                }

                for (MethodNode method : mixinNode.methods) {
                    AnnotationNode shadow = findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, SHADOW_DESC);
                    if (shadow != null) {
                        List<?> aliases = Annotations.getValue(shadow, "aliases");
                        assertTrue(aliases == null || aliases.isEmpty(),
                                "@Shadow method must not declare aliases (breaks under non-private SRG): "
                                        + fqcn + "#" + method.name + method.desc);
                    }

                    AnnotationNode accessor = findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, ACCESSOR_DESC);
                    AnnotationNode invoker = findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, INVOKER_DESC);
                    if (accessor == null && invoker == null) continue;

                    String sig = method.name + method.desc;
                    for (String target : targets) {
                        String prev = accessorsByTarget
                                .computeIfAbsent(target, ignored -> new HashMap<>())
                                .put(sig, fqcn);
                        assertTrue(prev == null,
                                "Colliding @Accessor/@Invoker signature " + sig + " on " + target
                                        + " between " + prev + " and " + fqcn);
                    }

                    boolean mojangTarget = targets.stream().anyMatch(
                            t -> t.startsWith("net/minecraft/") || t.startsWith("com/mojang/"));
                    if (!mojangTarget) continue;

                    String specified = Annotations.getValue(accessor != null ? accessor : invoker, "value");
                    assertNotNull(specified, "Explicit @Accessor/@Invoker value required for refmap: " + fqcn + "#" + sig);

                    String mixinInternal = mixinNode.name;
                    JsonObject mapObj = mappings.getAsJsonObject(mixinInternal);
                    JsonObject srgObj = searge.getAsJsonObject(mixinInternal);
                    assertNotNull(mapObj, "Missing refmap mappings entry for " + mixinInternal);
                    assertNotNull(srgObj, "Missing refmap data.searge entry for " + mixinInternal);
                    assertTrue(mapObj.has(specified), "Missing refmap mapping for " + mixinInternal + " -> " + specified);
                    assertTrue(srgObj.has(specified), "Missing refmap searge mapping for " + mixinInternal + " -> " + specified);

                    String mapped = mapObj.get(specified).getAsString();
                    assertEquals(mapped, srgObj.get(specified).getAsString(),
                            "Refmap mappings and data.searge disagree for " + mixinInternal + " -> " + specified);

                    for (String target : targets) {
                        ClassNode devTarget = readClass(target);
                        ClassNode srgTarget = jar != null ? readClassFromJar(jar, target) : null;
                        if (accessor != null) {
                            Type expectedType = expectedAccessorFieldType(method, fqcn);
                            assertFieldExists(devTarget, specified, expectedType.getDescriptor(), "dev");
                            int colon = mapped.indexOf(':');
                            assertTrue(colon > 0, "Expected 'srgField:desc' in refmap for " + mixinInternal + " -> " + specified);
                            String srgField = mapped.substring(0, colon);
                            String srgDesc = mapped.substring(colon + 1);
                            assertEquals(expectedType.getDescriptor(), srgDesc,
                                    "Refmap descriptor mismatch for " + mixinInternal + " -> " + specified);
                            if (srgTarget != null) {
                                assertFieldExists(srgTarget, srgField, srgDesc, "SRG");
                            }
                        } else {
                            assertMethodExists(devTarget, specified, method.desc, "dev");
                            int paren = mapped.indexOf('(');
                            assertTrue(paren > 0, "Expected 'srgMethod(args)ret' in refmap for " + mixinInternal + " -> " + specified);
                            String srgMethod = mapped.substring(0, paren);
                            String srgDesc = mapped.substring(paren);
                            assertEquals(method.desc, srgDesc,
                                    "Refmap descriptor mismatch for " + mixinInternal + " -> " + specified);
                            if (srgTarget != null) {
                                assertMethodExists(srgTarget, srgMethod, srgDesc, "SRG");
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void bufferBuilderAccessMixinsCoverEveryInterfaceMethodWithAccessor() throws Exception {
        assertInterfaceCoveredByAccessors("dev.awake.epicfight.mixin.client.BufferBuilderAccessMixin", BufferBuilderAccess.class);
        ClassNode bbNode = readClass("dev.awake.epicfight.mixin.client.BufferBuilderAccessMixin");
        assertEquals("com/mojang/blaze3d/vertex/DefaultedVertexConsumer", bbNode.superName,
                "BufferBuilderAccessMixin must extend DefaultedVertexConsumer to read super.defaultColorSet without targeting DefaultedVertexConsumer");
        assertTrue(bbNode.interfaces.contains(Type.getInternalName(BufferBuilderAccess.Defaulted.class)),
                "BufferBuilderAccessMixin must implement BufferBuilderAccess.Defaulted");
        boolean hasDefaultColorGetter = bbNode.methods.stream().anyMatch(m ->
                m.name.equals("awake$defaultColorSet") && m.desc.equals("()Z")
                        && (m.access & Opcodes.ACC_ABSTRACT) == 0);
        assertTrue(hasDefaultColorGetter,
                "BufferBuilderAccessMixin must provide concrete awake$defaultColorSet()Z");
        assertInterfaceCoveredByAccessors("dev.awake.epicfight.mixin.client.RenderedBufferAccessMixin", BufferBuilderAccess.Rendered.class);
    }

    private static void assertInterfaceCoveredByAccessors(String mixinFqcn, Class<?> iface) throws IOException {
        ClassNode node = readClass(mixinFqcn);
        assertTrue(node.interfaces.contains(Type.getInternalName(iface)),
                mixinFqcn + " must implement " + iface.getName());
        Set<String> accessorSigs = new HashSet<>();
        for (MethodNode method : node.methods) {
            if (findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, ACCESSOR_DESC) != null) {
                accessorSigs.add(method.name + method.desc);
            }
        }
        for (var m : iface.getDeclaredMethods()) {
            String sig = m.getName() + Type.getMethodDescriptor(m);
            assertTrue(accessorSigs.contains(sig),
                    mixinFqcn + " must implement " + sig + " via @Accessor");
        }
    }

    private static Type expectedAccessorFieldType(MethodNode method, String fqcn) {
        Type methodType = Type.getMethodType(method.desc);
        if (methodType.getReturnType().getSort() == Type.VOID) {
            assertEquals(1, methodType.getArgumentTypes().length,
                    "Setter @Accessor must take exactly 1 argument: " + fqcn + "#" + method.name);
            return methodType.getArgumentTypes()[0];
        }
        assertEquals(0, methodType.getArgumentTypes().length,
                "Getter @Accessor must take 0 arguments: " + fqcn + "#" + method.name);
        return methodType.getReturnType();
    }

    private static void assertFieldExists(ClassNode owner, String name, String desc, String env) {
        boolean found = owner.fields.stream().anyMatch(f -> f.name.equals(name) && f.desc.equals(desc));
        assertTrue(found, "Missing " + env + " field " + owner.name + "." + name + ":" + desc);
    }

    private static void assertMethodExists(ClassNode owner, String name, String desc, String env) {
        boolean found = owner.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(desc));
        assertTrue(found, "Missing " + env + " method " + owner.name + "." + name + desc);
    }

    private static List<String> resolveTargets(ClassNode mixinNode) {
        AnnotationNode ann = Annotations.getInvisible(mixinNode, Mixin.class);
        assertNotNull(ann, "Missing @Mixin on " + mixinNode.name);
        List<String> targets = new ArrayList<>();
        List<Type> value = Annotations.getValue(ann, "value");
        if (value != null) {
            for (Type t : value) targets.add(t.getInternalName());
        }
        List<String> named = Annotations.getValue(ann, "targets");
        if (named != null) {
            for (String s : named) targets.add(s.replace('.', '/'));
        }
        return targets;
    }

    private static AnnotationNode findAnnotation(List<AnnotationNode> visible, List<AnnotationNode> invisible, String desc) {
        if (visible != null) {
            for (AnnotationNode ann : visible) {
                if (desc.equals(ann.desc)) return ann;
            }
        }
        if (invisible != null) {
            for (AnnotationNode ann : invisible) {
                if (desc.equals(ann.desc)) return ann;
            }
        }
        return null;
    }

    private static ClassNode readClass(String name) throws IOException {
        String resource = name.replace('.', '/') + ".class";
        try (InputStream in = MixinAliasSafetyTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "Class missing on test classpath: " + resource);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
            return node;
        }
    }

    private static ClassNode readClassFromJar(JarFile jar, String internalName) throws IOException {
        ZipEntry entry = jar.getEntry(internalName + ".class");
        assertNotNull(entry, "Target missing from SRG JAR: " + internalName);
        try (InputStream in = jar.getInputStream(entry)) {
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
            return node;
        }
    }

    private static Path findSrgJar() throws IOException {
        Path fgCache = Path.of(System.getProperty("user.home"), ".gradle", "caches", "forge_gradle");
        if (!Files.isDirectory(fgCache)) return null;
        try (Stream<Path> walk = Files.walk(fgCache)) {
            return walk.filter(p -> p.getFileName().toString().equals("joined-1.20.1-20230612.114412-srg.jar"))
                    .findFirst()
                    .orElse(null);
        }
    }

    private static JsonObject readJson(String resource) throws IOException {
        try (InputStream in = MixinAliasSafetyTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, resource + " missing from classpath");
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void addEntries(JsonObject root, String key, List<String> out) {
        if (!root.has(key)) return;
        for (JsonElement el : root.getAsJsonArray(key)) {
            out.add(el.getAsString());
        }
    }
}
