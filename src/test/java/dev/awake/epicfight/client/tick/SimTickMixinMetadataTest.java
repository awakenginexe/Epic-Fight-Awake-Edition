// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client.tick;

import com.google.gson.JsonArray;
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
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.util.Annotations;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SimTickMixinMetadataTest {
    private static final List<String> TICK_MIXINS = List.of(
            "client.tick.EntityDecorationsTickMixin",
            "client.tick.AnimationPlayerTickMixin",
            "client.tick.ClientLevelAnimateTickMixin",
            "client.tick.AccessoriesContainerMixin",
            "client.tick.AccessoriesEnchantmentMixin",
            "client.tick.TravelOpticsClimbMixin",
            "client.tick.CuriosInventoryWrapperMixin",
            "client.tick.CuriosStacksHandlerMixin",
            "client.tick.CuriosDynamicStackMixin",
            "client.tick.CuriosItemHandlerHookMixin",
            "client.tick.CuriosWingCacheMixin",
            "client.tick.BossesUnleashedDashCapMixin",
            "client.tick.MCreatorClientTickMixin",
            "client.tick.MofuAnimationFactoryMixin",
            "client.tick.MofuAsteroidTickMixin",
            "client.tick.PehkuiScaleEntityMixin",
            "client.tick.PehkuiScaleDataMixin",
            "client.tick.PehkuiScaleTypeOrdinalMixin",
            "client.tick.PehkuiScaleUtilsMixin",
            "client.tick.ApoliPowerModifyMixin"
    );

    @Test
    void allClientTickMixinsAreRegisteredClientOnlyAndConfiguredInAwakeMixins() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("epicfight_awake.mixins.json")) {
            assertNotNull(in, "epicfight_awake.mixins.json missing from classpath");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();

            Set<String> commonMixins = collectStrings(root.getAsJsonArray("mixins"));
            Set<String> clientMixins = collectStrings(root.getAsJsonArray("client"));

            AwakeMixins plugin = new AwakeMixins();
            for (String rel : TICK_MIXINS) {
                assertFalse(commonMixins.contains(rel), "Tick mixin must NEVER be in common mixins array: " + rel);
                assertTrue(clientMixins.contains(rel), "Tick mixin missing from client mixins array: " + rel);

                String fqcn = "dev.awake.epicfight.mixin." + rel;
                // Must not throw IllegalStateException("No configuration for ...").
                assertDoesNotThrow(() -> plugin.shouldApplyMixin("dummy.Target", fqcn),
                        "AwakeMixins missing config gate for " + fqcn);
            }
        }
    }

    @Test
    void mixinAnnotationsEnforceRemapFalsePseudoRequireZeroPriorityAndInterfaceTargets() throws Exception {
        for (String rel : TICK_MIXINS) {
            String fqcn = "dev.awake.epicfight.mixin." + rel;
            ClassNode node = new ClassNode();
            new ClassReader(fqcn).accept(node, ClassReader.SKIP_CODE);

            AnnotationNode mixinAnn = Annotations.getInvisible(node, Mixin.class);
            assertNotNull(mixinAnn, "Missing @Mixin on " + fqcn);
            Boolean remap = Annotations.getValue(mixinAnn, "remap");
            assertEquals(Boolean.FALSE, remap, "Mixin must declare remap = false: " + fqcn);

            boolean isPseudo = Annotations.getInvisible(node, Pseudo.class) != null;
            if (isPseudo) {
                for (MethodNode method : node.methods) {
                    AnnotationNode inject = Annotations.getVisible(method, Inject.class);
                    if (inject != null) {
                        Integer require = Annotations.getValue(inject, "require");
                        assertEquals(0, require, "@Pseudo @Inject must declare require = 0 in " + fqcn + "#" + method.name);
                    }
                    AnnotationNode redirect = Annotations.getVisible(method, Redirect.class);
                    if (redirect != null) {
                        Integer require = Annotations.getValue(redirect, "require");
                        assertEquals(0, require, "@Pseudo @Redirect must declare require = 0 in " + fqcn + "#" + method.name);
                    }
                }
            }

            if (rel.endsWith("ClientLevelAnimateTickMixin") || rel.endsWith("PehkuiScaleEntityMixin")) {
                Integer priority = Annotations.getValue(mixinAnn, "priority");
                assertNotNull(priority, "Expected explicit priority > 1000 on " + fqcn);
                assertTrue(priority > 1000, "Priority must be > 1000 to apply after third-party overwrite/mixin on " + fqcn);
            }

            if (rel.endsWith("ApoliPowerModifyMixin")) {
                assertTrue((node.access & Opcodes.ACC_INTERFACE) != 0,
                        "ApoliPowerModifyMixin targets interface IPowerContainer and MUST be declared an interface");
            }
        }
    }

    @Test
    void upstreamLivingTickHandlersHaveNoAwakeMixin() throws Exception {
        Set<String> upstreamHandlers = Set.of(
                "io.github.edwinmindcraft.apoli.common.ApoliEventHandler",
                "io.wispforest.accessories.impl.AccessoriesEventHandler",
                "top.theillusivec4.curios.common.event.CuriosEventHandler");
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("epicfight_awake.mixins.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            String mixinPackage = root.get("package").getAsString();
            assertNull(new AwakeMixins().getMixins(), "Include dynamic mixins when checking living-tick targets");
            for (String side : List.of("mixins", "client", "server")) {
                for (String entry : collectStrings(root.getAsJsonArray(side))) {
                    String mixinClass = mixinPackage + "." + entry;
                    ClassNode node = new ClassNode();
                    new ClassReader(mixinClass).accept(node, ClassReader.SKIP_CODE);
                    AnnotationNode mixin = Annotations.getInvisible(node, Mixin.class);
                    assertNotNull(mixin, mixinClass);
                    List<String> namedTargets = Annotations.getValue(mixin, "targets", List.of());
                    List<Type> typedTargets = Annotations.getValue(mixin, "value", List.of());
                    assertTrue(namedTargets.stream().map(name -> name.replace('/', '.'))
                            .noneMatch(upstreamHandlers::contains), mixinClass);
                    assertTrue(typedTargets.stream().map(Type::getClassName).noneMatch(upstreamHandlers::contains),
                            mixinClass);
                }
            }
        }
    }

    @Test
    void methodNotHookedByForeignRejectsInjectRedirectWrapAndUnreadableHooks() {
        assertFalse(TickGuards.methodNotHookedByForeign(
                Object.class, Set.of(), Set.of("unknown"), m -> Boolean.FALSE, "getSlot", "m_141942_"));
        assertTrue(TickGuards.methodNotHookedByForeign(
                Object.class, Set.of("com.allowed.Mixin"),
                Set.of("com.allowed.Mixin", "com.unrelated.TickOnlyMixin"),
                m -> Boolean.FALSE, "getSlot", "m_141942_"));
        assertFalse(TickGuards.methodNotHookedByForeign(
                Object.class, Set.of(),
                Set.of("com.foreign.InjectSlotMixin"),
                m -> "com.foreign.InjectSlotMixin".equals(m) ? Boolean.TRUE : Boolean.FALSE,
                "getSlot", "m_141942_"));
        assertFalse(TickGuards.methodNotHookedByForeign(
                Object.class, Set.of(),
                Set.of("com.foreign.UnreadableMixin"),
                m -> null,
                "doAnimateTick", "m_233612_"));
    }

    private static Set<String> collectStrings(JsonArray array) {
        Set<String> set = new HashSet<>();
        if (array != null) {
            for (JsonElement el : array) set.add(el.getAsString());
        }
        return set;
    }
}
