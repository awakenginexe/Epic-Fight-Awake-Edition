// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight;

import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.service.ServiceNotAvailableError;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

/** Client- and server-safe {@code @MixinMerged}-aware foreign hook inspection. */
public final class HookChecks {
    private static volatile Function<String, Iterable<String>> classInfoLookupForTest;

    private HookChecks() {}

    public static boolean stockHooks(Class<?> target) {
        return foreignHooks(target).isEmpty();
    }

    public static Set<String> foreignHooks(Class<?> target) {
        return foreignHooks(target, classInfoLookupForTest);
    }

    static Set<String> foreignHooks(Class<?> target, Function<String, Iterable<String>> lookup) {
        Set<String> hooks = new HashSet<>();
        try {
            if (lookup == null) {
                for (var mixin : Mixins.getMixinsForClass(target.getName())) hooks.add(mixin.getClassName());
            } else {
                for (String name : lookup.apply(target.getName())) hooks.add(name);
            }
            for (var method : target.getDeclaredMethods()) {
                MixinMerged merged = method.getDeclaredAnnotation(MixinMerged.class);
                if (merged != null) hooks.add(merged.mixin());
            }
        } catch (RuntimeException | LinkageError | ServiceNotAvailableError unavailable) {
            return Set.of("unknown");
        }
        hooks.removeIf(name -> name.startsWith("dev.awake.epicfight.mixin."));
        return hooks;
    }

    public static boolean hasLookupOverrideForTest() {
        return classInfoLookupForTest != null;
    }

    public static void setClassInfoLookupForTest(Function<String, Iterable<String>> lookup) {
        classInfoLookupForTest = lookup;
    }
}
