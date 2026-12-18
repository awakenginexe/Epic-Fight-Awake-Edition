// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.fml.ModList;

import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

public interface ShaderSamplers {
    List<String> NAMES = List.of("Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5",
            "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11");

    String OCULUS_SHADER_MIXIN = "net.irisshaders.iris.mixin.MixinShaderInstance";
    String EMBEDDIUM_SHADER_MIXIN = "me.jellysquid.mods.sodium.mixin.features.shader.uniform.ShaderProgramMixin";

    int awake$inactiveSamplers();

    static int inactive(List<String> active) {
        if (active.isEmpty()) return 0;
        int mask = (1 << NAMES.size()) - 1;
        for (String name : active) {
            int unit = NAMES.indexOf(name);
            if (unit < 0) return 0;
            mask &= ~(1 << unit);
        }
        return mask;
    }

    static boolean oculusLoaded() {
        return Support.OCULUS;
    }

    static boolean shadersOffOrNoOculus() {
        return !Support.OCULUS || OculusSegmentSort.irisShadersOff();
    }

    static boolean supportedShaderHooks() {
        return Support.SUPPORTED;
    }

    static boolean supportedShaderHooks(BiPredicate<String, String> hasVersion, Predicate<String> isLoaded,
                                        Set<String> hooks) {
        if (hooks.isEmpty()) return true;
        if (isLoaded.test("iris") || isLoaded.test("vulkanmod") || isLoaded.test("optifine")) return false;
        for (String name : hooks) {
            boolean ok = switch (name) {
                case OCULUS_SHADER_MIXIN -> hasVersion.test("oculus", "1.8.0");
                case EMBEDDIUM_SHADER_MIXIN -> hasVersion.test("embeddium", "0.3.31");
                default -> false;
            };
            if (!ok) return false;
        }
        return true;
    }

    final class Support {
        static final boolean OCULUS = detectOculus();
        static final boolean SUPPORTED = verify();

        private Support() {}

        private static boolean detectOculus() {
            try {
                ModList mods = ModList.get();
                return mods != null && mods.isLoaded("oculus");
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        private static boolean verify() {
            try {
                Set<String> hooks = StockRenderTypes.foreignHooks(ShaderInstance.class);
                if (hooks.isEmpty()) return true;
                ModList mods = ModList.get();
                if (mods == null) return false;
                if (!supportedShaderHooks((id, ver) -> TranslucentBatch.version(mods, id, ver), mods::isLoaded, hooks)) {
                    return false;
                }
                return !OCULUS || OculusSegmentSort.irisProbeAvailable();
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }
    }
}
