// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.util.Annotations;

import java.util.Objects;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerLocationMixinTest {
    @Test
    void skipsOnlyUnlinkedStandardSamplers() {
        assertEquals(0xffa, ShaderSamplers.inactive(List.of("Sampler2", "Sampler0")));
        assertEquals(0x3ff, ShaderSamplers.inactive(List.of("Sampler10", "Sampler11")));
        assertEquals(0, ShaderSamplers.inactive(List.of("Sampler1", "custom")));
        assertEquals(0, ShaderSamplers.inactive(List.of()));
        assertEquals(0, ShaderSamplers.inactive(ShaderSamplers.NAMES));
    }

    @Test
    void rendererRedirectAtDefaultPriorityCanTakeOverEitherMapping() throws Exception {
        var mixin = new ClassNode();
        new ClassReader("dev.awake.epicfight.mixin.client.SamplerLocationMixin").accept(mixin, ClassReader.SKIP_CODE);
        int defaultPriority = (int) Mixin.class.getMethod("priority").getDefaultValue();
        int cachePriority = Annotations.getValue(Annotations.getInvisible(mixin, Mixin.class), "priority", defaultPriority);
        assertTrue(cachePriority < defaultPriority);

        var redirects = mixin.methods.stream()
                .map(method -> Annotations.getVisible(method, Redirect.class))
                .filter(Objects::nonNull)
                .toList();
        assertEquals(2, redirects.size());
        for (var redirect : redirects) {
            int required = Annotations.getValue(redirect, "require", -1);
            assertEquals(0, required);
        }
    }
}
