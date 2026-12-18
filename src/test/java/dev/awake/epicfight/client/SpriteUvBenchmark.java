// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sun.management.ThreadMXBean;
import dev.awake.epicfight.KernelBenchmark;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

public class SpriteUvBenchmark {
    private static final int VERTICES = 576;
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("epicfight_awake", "test_atlas");

    @Test
    void wrapperAndSpriteHooksMustBothBeKnownAndPinned() {
        var wrapper = Set.of("me.jellysquid.mods.sodium.mixin.core.render.immediate.consumer.SpriteTexturedVertexConsumerMixin");
        var tracking = Set.of("me.jellysquid.mods.sodium.mixin.features.textures.animations.tracking.SpriteMixin");
        BiPredicate<String, String> pinned = (id, v) -> id.equals("embeddium") && v.equals("0.3.31");
        assertTrue(SpriteUvCache.supports(Set.of(), Set.of(), pinned));
        assertTrue(SpriteUvCache.supports(wrapper, tracking, pinned));
        assertFalse(SpriteUvCache.supports(wrapper, tracking, (id, v) -> false));
        assertFalse(SpriteUvCache.supports(Set.of("custom"), tracking, pinned));
        assertFalse(SpriteUvCache.supports(wrapper, Set.of("unknown"), pinned));
    }

    @Test
    void keepsSpriteActiveOnEveryCacheHit() {
        try (SpriteContents contents = contents()) {
            var sprite = new TextureAtlasSprite(ID, contents, 1024, 1024, 30, 70) {
                int marks;
                @Override public float getU(double u) {
                    marks++;
                    return super.getU(u);
                }
            };
            SpriteUvCache cache = new SpriteUvCache();
            float[] uv = {0.3F, 0.6F, 0.2F, 0.5F};
            cache.map(sprite, uv);
            int before = sprite.marks;
            cache.map(sprite, uv);
            cache.map(sprite, uv);
            assertEquals(before + 2, sprite.marks);
        }
    }

    @Test
    void keepsAlternatingTrimsUntilTheCacheFills() throws Exception {
        try (SpriteContents contents = contents()) {
            SpriteUvCache cache = new SpriteUvCache();
            float[] uv = {0.3F, 0.6F};
            TextureAtlasSprite first = sprite(contents);
            float[] mapped = cache.map(first, uv);
            for (int i = 1; i < 16; i++) assertNotSame(mapped, cache.map(sprite(contents), uv));
            assertSame(mapped, cache.map(first, uv));
            cache.map(sprite(contents), uv);
            assertArrayEquals(new float[]{first.getU(uv[0] * 16), first.getV(uv[1] * 16)}, cache.map(first, uv));
        }
    }

    @Test
    void atlasReplayWritesIdenticalVertexBytesAfterUvsChange() throws Exception {
        try (SpriteContents contents = contents()) {
            Submission submit = new Submission(sprite(contents));
            assertArrayEquals(submit.bytes(false), submit.bytes(true));
            assertArrayEquals(submit.bytes(false), submit.bytes(true));
            submit.uv[0] = -0.125F;
            submit.uv[1] = 1.125F;
            assertArrayEquals(submit.bytes(false), submit.bytes(true));
        }
    }

    public static void run(ThreadMXBean allocation) throws Throwable {
        try (SpriteContents contents = contents()) {
            TextureAtlasSprite sprite = sprite(contents);
            Submission original = new Submission(sprite);
            Submission cached = new Submission(sprite);
            KernelBenchmark.compare("atlas_vertex_submission", "vanilla_wrapper", allocation, 4_096,
                    i -> original.measure(false), i -> cached.measure(true));
        }
    }

    private static SpriteContents contents() {
        return new SpriteContents(ID, new FrameSize(16, 16), new NativeImage(16, 16, false), AnimationMetadataSection.EMPTY);
    }

    private static TextureAtlasSprite sprite(SpriteContents contents) throws ReflectiveOperationException {
        var constructor = TextureAtlasSprite.class.getDeclaredConstructor(ResourceLocation.class, SpriteContents.class,
                int.class, int.class, int.class, int.class);
        constructor.setAccessible(true);
        return constructor.newInstance(ID, contents, 1_024, 1_024, 30, 70);
    }

    private static final class Submission {
        private final float[] uv = new float[96];
        private final BufferBuilder builder = new BufferBuilder(VERTICES * 36);
        private final VertexConsumer wrapped;
        private final SpriteUvCache cache = new SpriteUvCache();

        Submission(TextureAtlasSprite sprite) {
            wrapped = sprite.wrap(builder);
            for (int i = 0; i < uv.length; i++) uv[i] = i / 97.0F;
        }

        BufferBuilder.RenderedBuffer draw(boolean cached) {
            builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            VertexConsumer sink = wrapped;
            float[] coordinates = uv;
            if (cached) {
                sink = cache.unwrap(wrapped, uv);
                if (sink != builder) throw new IllegalStateException("Stock sprite wrapper could not be unwrapped");
                coordinates = cache.mapped;
            }
            for (int i = 0; i < VERTICES; i++) {
                int pair = i % 48 * 2;
                sink.vertex(i * 0.01F, 2.5F, 4, 0.75F, 0.1F, 0.9F, 1,
                        coordinates[pair], coordinates[pair + 1], 0x030530, 0xCC00DC, 0, 1, 0);
            }
            return builder.end();
        }

        byte[] bytes(boolean cached) {
            var buffer = draw(cached);
            try {
                var data = buffer.vertexBuffer();
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                return bytes;
            } finally {
                buffer.release();
            }
        }

        double measure(boolean cached) {
            var buffer = draw(cached);
            try {
                return buffer.vertexBuffer().getInt(16);
            } finally {
                buffer.release();
            }
        }
    }
}
