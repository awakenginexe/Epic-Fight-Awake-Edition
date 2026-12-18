// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.compat;

import net.minecraftforge.fml.ModList;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Version pins and method-level mixin inspection shared by mod-integration guards. */
public final class CompatGuards {
    private static final String OVERWRITE_DESC = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String SOFT_OVERRIDE_DESC = "Lorg/spongepowered/asm/mixin/SoftOverride;";
    private static final String INTRINSIC_DESC = "Lorg/spongepowered/asm/mixin/Intrinsic;";
    private static final String MIXIN_INJECTION_PREFIX = "Lorg/spongepowered/asm/mixin/injection/";
    private static final String MIXIN_EXTRAS_INJECTOR_PREFIX = "Lcom/llamalad7/mixinextras/injector/";

    private CompatGuards() {}

    public static boolean version(ModList mods, String id, String version) {
        if (mods == null) return false;
        return mods.getModContainerById(id).map(mod -> {
            String loaded = mod.getModInfo().getVersion().toString();
            return loaded.equals(version) || loaded.startsWith(version + "+");
        }).orElse(false);
    }

    /**
     * Checks whether a mixin class (or any non-vanilla mixin superclass) declares an overwrite or injector
     * targeting any of {@code targetNames}. Returns {@code null} (fail-closed) when bytecode cannot be read
     * or an injector target cannot be statically resolved.
     */
    public static Boolean mixinTargetsMethod(ClassLoader loader, String mixinClassName, Set<String> targetNames) {
        if (mixinClassName == null || targetNames == null || targetNames.isEmpty()) return null;
        return scanHierarchy(loader, mixinClassName.replace('.', '/'), targetNames, new HashSet<>());
    }

    private static Boolean scanHierarchy(ClassLoader loader, String internalName, Set<String> targetNames,
                                         Set<String> visited) {
        if (!visited.add(internalName)) return Boolean.FALSE;
        ClassNode node = readClass(loader, internalName);
        if (node == null) return null;
        Boolean direct = mixinClassNodeTargetsMethod(node, targetNames);
        if (direct == null || direct) return direct;
        String superName = node.superName;
        if (superName != null && !superName.equals("java/lang/Object")
                && !superName.startsWith("net/minecraft/")
                && !superName.startsWith("net/minecraftforge/")) {
            return scanHierarchy(loader, superName, targetNames, visited);
        }
        return Boolean.FALSE;
    }

    static Boolean mixinClassNodeTargetsMethod(ClassNode node, Set<String> targetNames) {
        if (node == null || node.methods == null) return null;
        for (MethodNode method : node.methods) {
            Boolean hit = checkAnnotations(method.name, method.visibleAnnotations, targetNames);
            if (hit == null || hit) return hit;
            hit = checkAnnotations(method.name, method.invisibleAnnotations, targetNames);
            if (hit == null || hit) return hit;
        }
        return Boolean.FALSE;
    }

    private static Boolean checkAnnotations(String methodName, List<AnnotationNode> annotations,
                                            Set<String> targetNames) {
        if (annotations == null) return Boolean.FALSE;
        for (AnnotationNode ann : annotations) {
            if (ann == null || ann.desc == null) continue;
            if (OVERWRITE_DESC.equals(ann.desc) || SOFT_OVERRIDE_DESC.equals(ann.desc)) {
                if (targetNames.contains(methodName)) return Boolean.TRUE;
                continue;
            }
            if (INTRINSIC_DESC.equals(ann.desc)) {
                int dollar = methodName.indexOf('$');
                String candidate = dollar >= 0 ? methodName.substring(dollar + 1) : methodName;
                if (targetNames.contains(methodName) || targetNames.contains(candidate)) return Boolean.TRUE;
                continue;
            }
            if (isInjectorAnnotation(ann.desc)) {
                if (annotationValue(ann, "target") != null) return null;
                Object targets = annotationValue(ann, "method");
                if (targets == null) return null;
                Boolean hit = matchesTargets(targets, targetNames);
                if (hit == null || hit) return hit;
            }
        }
        return Boolean.FALSE;
    }

    private static boolean isInjectorAnnotation(String desc) {
        if (desc.equals("Lorg/spongepowered/asm/mixin/injection/Surrogate;")
                || desc.equals("Lorg/spongepowered/asm/mixin/injection/Group;")
                || desc.equals("Lorg/spongepowered/asm/mixin/injection/Coerce;")) {
            return false;
        }
        return desc.startsWith(MIXIN_INJECTION_PREFIX) || desc.startsWith(MIXIN_EXTRAS_INJECTOR_PREFIX);
    }

    private static Object annotationValue(AnnotationNode ann, String key) {
        if (ann.values == null) return null;
        for (int i = 0; i + 1 < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i))) return ann.values.get(i + 1);
        }
        return null;
    }

    private static Boolean matchesTargets(Object raw, Set<String> targetNames) {
        if (raw instanceof String single) {
            return matchesSingleTarget(single, targetNames);
        }
        if (raw instanceof List<?> list) {
            if (list.isEmpty()) return null;
            for (Object entry : list) {
                if (!(entry instanceof String s)) return null;
                Boolean hit = matchesSingleTarget(s, targetNames);
                if (hit == null || hit) return hit;
            }
            return Boolean.FALSE;
        }
        return null;
    }

    private static Boolean matchesSingleTarget(String target, Set<String> targetNames) {
        if (target == null || target.isEmpty() || target.contains("*")) return null;
        String name = extractMethodName(target);
        if (name.isEmpty()) return null;
        return targetNames.contains(name) ? Boolean.TRUE : Boolean.FALSE;
    }

    static String extractMethodName(String target) {
        String s = target.trim();
        int paren = s.indexOf('(');
        if (paren >= 0) s = s.substring(0, paren);
        int semi = s.lastIndexOf(';');
        if (semi >= 0) s = s.substring(semi + 1);
        int dot = s.lastIndexOf('.');
        if (dot >= 0) s = s.substring(dot + 1);
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        return s.trim();
    }

    private static ClassNode readClass(ClassLoader loader, String internalName) {
        String resource = internalName + ".class";
        InputStream stream = loader != null ? loader.getResourceAsStream(resource) : null;
        if (stream == null) {
            ClassLoader fallback = CompatGuards.class.getClassLoader();
            if (fallback != null && fallback != loader) stream = fallback.getResourceAsStream(resource);
        }
        if (stream == null) {
            ClassLoader context = Thread.currentThread().getContextClassLoader();
            if (context != null && context != loader) stream = context.getResourceAsStream(resource);
        }
        if (stream == null) return null;
        try (InputStream in = stream) {
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }
}
