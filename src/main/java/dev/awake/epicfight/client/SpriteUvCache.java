// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.function.BiPredicate;

final class SpriteUvCache {
    private static final int MAX_VALUES = 2_048;
    private final Entry[] entries = new Entry[16];
    private int next;
    float[] mapped;

    static boolean supports(Set<String> wrappers, Set<String> sprites, BiPredicate<String, String> version) {
        for (String name : wrappers) {
            if (!name.equals("me.jellysquid.mods.sodium.mixin.core.render.immediate.consumer.SpriteTexturedVertexConsumerMixin")
                    || !version.test("embeddium", "0.3.31")) return false;
        }
        // Fusion and Continuity add metadata. Model Fix changes only the shrink ratio.
        for (String name : sprites) {
            boolean known = switch (name) {
                case "me.jellysquid.mods.sodium.mixin.features.textures.animations.tracking.SpriteMixin" ->
                        version.test("embeddium", "0.3.31");
                case "com.supermartijn642.fusion.mixin.TextureAtlasSpriteMixin" -> version.test("fusion", "1.3.16");
                case "me.pepperbell.continuity.client.mixin.SpriteMixin" ->
                        version.test("continuity", "3.0.01.20.1.forge") || version.test("continuity", "3.0.0");
                case "net.mehvahdjukaar.modelfix.mixins.TextureAtlasSpriteMixin" -> version.test("modelfix", "1.15");
                default -> false;
            };
            if (!known) return false;
        }
        return true;
    }

    VertexConsumer unwrap(VertexConsumer consumer, float[] uv) {
        if (consumer.getClass() != SpriteCoordinateExpander.class || uv.length > MAX_VALUES || (uv.length & 1) != 0
                || Access.DELEGATE == null || Access.SPRITE == null) return null;
        try {
            Object target = Access.DELEGATE.get(consumer);
            Object sprite = Access.SPRITE.get(consumer);
            if (target == null || target.getClass() != BufferBuilder.class
                    || sprite == null || sprite.getClass() != TextureAtlasSprite.class) return null;
            mapped = map((TextureAtlasSprite) sprite, uv);
            if (RenderStats.ENABLED) RenderStats.atlasDraw();
            return (VertexConsumer) target;
        } catch (IllegalAccessException | RuntimeException error) {
            return null;
        }
    }

    float[] map(TextureAtlasSprite sprite, float[] uv) {
        // A direct-mapped collision can rebuild two alternating armor trims on every draw.
        int slot = 0;
        while (slot < entries.length && entries[slot] != null
                && (entries[slot].sprite != sprite || entries[slot].uv != uv)) slot++;
        if (slot == entries.length) {
            slot = next;
            next = (next + 1) % entries.length;
        }
        Entry entry = entries[slot];
        if (entry == null) entries[slot] = entry = new Entry();
        boolean hit = entry.sprite == sprite && entry.uv == uv && Arrays.equals(entry.input, uv);
        if (hit) {
            // Embeddium marks animated sprites active in getU. Keep that mark on every draw.
            if (uv.length != 0) sprite.getU(uv[0] * 16.0F);
        } else {
            if (entry.input.length != uv.length) {
                entry.input = new float[uv.length];
                entry.output = new float[uv.length];
            }
            for (int i = 0; i < uv.length; i += 2) {
                entry.output[i] = sprite.getU(uv[i] * 16.0F);
                entry.output[i + 1] = sprite.getV(uv[i + 1] * 16.0F);
            }
            System.arraycopy(uv, 0, entry.input, 0, uv.length);
            entry.uv = uv;
            entry.sprite = sprite;
        }
        if (RenderStats.ENABLED) RenderStats.atlasUv(hit);
        return entry.output;
    }

    private static final class Entry {
        TextureAtlasSprite sprite;
        float[] uv;
        float[] input = {}, output = {};
    }

    private static final class Access {
        private static final Field DELEGATE = field(VertexConsumer.class);
        private static final Field SPRITE = field(TextureAtlasSprite.class);
        private static Field field(Class<?> type) {
            Field result = null;
            try {
                for (Field candidate : SpriteCoordinateExpander.class.getDeclaredFields()) {
                    if (candidate.getType() != type) continue;
                    if (result != null || !candidate.trySetAccessible()) return null;
                    result = candidate;
                }
            } catch (RuntimeException error) {
                return null;
            }
            return result;
        }
    }
}
