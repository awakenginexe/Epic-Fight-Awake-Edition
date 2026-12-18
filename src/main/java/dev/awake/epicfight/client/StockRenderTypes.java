// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.service.ServiceNotAvailableError;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

public final class StockRenderTypes {
    private static final Field NAME = field(RenderStateShard.class, "f_110133_", "name");
    private static final Field SORT = field(RenderType.class, "f_110393_", "sortOnUpload");
    private static final Field VERTICES = field(BufferBuilder.class, "f_85654_", "vertices");

    private StockRenderTypes() {}

    public static boolean stockHooks(Class<?> target) {
        return foreignHooks(target).isEmpty();
    }

    // ModernFix can clear ClassInfo after startup. Merged methods retain their runtime provenance.
    public static Set<String> foreignHooks(Class<?> target) {
        return foreignHooks(target, null);
    }

    static Set<String> foreignHooks(Class<?> target, Function<String, Iterable<String>> classInfoLookup) {
        Set<String> hooks = new HashSet<>();
        try {
            if (classInfoLookup == null) {
                for (var mixin : Mixins.getMixinsForClass(target.getName())) hooks.add(mixin.getClassName());
            } else {
                for (String name : classInfoLookup.apply(target.getName())) hooks.add(name);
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

    static boolean stockHooks(Class<?> target, Function<String, Iterable<String>> classInfoLookup) {
        return foreignHooks(target, classInfoLookup).isEmpty();
    }

    public static boolean cutout(RenderType type) {
        return SORT != null && !sorted(type) && switch (name(type)) {
            case "entity_solid", "entity_cutout", "entity_cutout_no_cull", "entity_cutout_no_cull_z_offset",
                    "armor_cutout_no_cull" -> true;
            default -> false;
        };
    }

    public static boolean sortedEntityTranslucent(RenderType type) {
        return sorted(type) && name(type).equals("entity_translucent");
    }

    public static String name(RenderType type) {
        try {
            return NAME == null ? "unknown" : (String) NAME.get(type);
        } catch (IllegalAccessException error) {
            return "unknown";
        }
    }

    public static boolean sorted(RenderType type) {
        try {
            return SORT != null && SORT.getBoolean(type);
        } catch (IllegalAccessException error) {
            return true;
        }
    }

    public static int triangles(BufferBuilder buffer) {
        if (buffer instanceof TranslucentBatch.Buffer indexed) return indexed.awake$triangleCount();
        try {
            return VERTICES == null ? 0 : VERTICES.getInt(buffer) / 3;
        } catch (IllegalAccessException error) {
            return 0;
        }
    }

    private static Field field(Class<?> owner, String srg, String mapped) {
        try {
            Field field = owner.getDeclaredField(mapped);
            return field.trySetAccessible() ? field : null;
        } catch (NoSuchFieldException error) {
            try {
                return ObfuscationReflectionHelper.findField(owner, srg);
            } catch (RuntimeException unavailable) {
                return null;
            }
        }
    }
}
