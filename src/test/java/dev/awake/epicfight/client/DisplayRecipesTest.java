// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DisplayRecipesTest {
    static volatile Map<?, ?> data, scripts;

    private record FakeRecipe(ResourceLocation rawResult, ResourceLocation cookedResult,
                              String rawModel, String cookedModel) {}

    @AfterEach
    void cleanup() {
        DisplayRecipes.resetForTest();
    }

    @Test
    void dataAndScriptPublicationInvalidateImmediatelyEvenDuringRebuild() throws Exception {
        data = Map.of(1, "old");
        scripts = Map.of();
        DisplayRecipes cache = new DisplayRecipes(
                getClass().getDeclaredField("data"),
                getClass().getDeclaredField("scripts"),
                DisplayRecipesTest::indexFakeRecipes);
        assertNull(cache.read());
        var old = List.of(new FakeRecipe(id("test:a"), id("test:b"), "provided", "generated"));
        cache.publish(old);
        assertSame(old, cache.read());
        assertEquals(Boolean.FALSE, cache.checkGeneratedModel(() -> id("test:a")));
        assertEquals(Boolean.TRUE, cache.checkGeneratedModel(() -> id("test:b")));

        // Data reload invalidates immediately
        data = Map.of(1, "new");
        assertNull(cache.read());
        assertNull(cache.checkGeneratedModel(() -> id("test:b")));

        // Torn publish: scripts changes before publish completes -> rejected
        scripts = Map.of(2, "script");
        cache.publish(old);
        assertNull(cache.read());
        assertNull(cache.checkGeneratedModel(() -> id("test:b")));

        var current = List.of(new FakeRecipe(id("test:c"), null, "generated", "provided"));
        cache.publish(current);
        assertSame(current, cache.read());
        assertEquals(Boolean.TRUE, cache.checkGeneratedModel(() -> id("test:c")));

        // Explicit clear invalidates both recipe list and generated-model index
        cache.clear();
        assertNull(cache.read());
        assertNull(cache.checkGeneratedModel(() -> id("test:c")));

        cache.publish(current);
        assertSame(current, cache.read());

        // Script sync swap invalidates immediately
        scripts = Map.of();
        assertNull(cache.read());
        assertNull(cache.checkGeneratedModel(() -> id("test:c")));
    }

    @Test
    void duplicateKeyPrecedenceMatchesStreamFindFirstAndRawBeforeCooked() {
        ResourceLocation dupRawFirst = id("test:dup_raw_first");
        ResourceLocation dupGenFirst = id("test:dup_gen_first");
        ResourceLocation cookedFirst = id("test:cooked_first");
        ResourceLocation sameRawProvided = id("test:same_raw_provided");
        ResourceLocation sameRawGenerated = id("test:same_raw_generated");
        ResourceLocation uniqueGenerated = id("test:unique_generated");
        ResourceLocation unknown = id("test:unknown");

        List<FakeRecipe> recipes = List.of(
                // First match for dupRawFirst has raw="provided"; later recipe has raw="generated" -> must stay false.
                new FakeRecipe(dupRawFirst, id("test:other1"), "provided", "generated"),
                new FakeRecipe(dupRawFirst, cookedFirst, "generated", "provided"),
                // First match for dupGenFirst has raw="generated"; later recipe has cooked="provided" -> must stay true.
                new FakeRecipe(dupGenFirst, null, "generated", "provided"),
                new FakeRecipe(id("test:other2"), dupGenFirst, "provided", "provided"),
                // cookedFirst was already matched as cooked="provided" in recipe #2; recipe #5 has raw="generated" -> false.
                new FakeRecipe(cookedFirst, uniqueGenerated, "generated", "generated"),
                // Single recipe with raw == cooked: rawResult().equals(id) wins over cookedModel.
                new FakeRecipe(sameRawProvided, sameRawProvided, "provided", "generated"),
                new FakeRecipe(sameRawGenerated, sameRawGenerated, "generated", "provided")
        );

        Set<ResourceLocation> indexed = indexFakeRecipes(recipes);
        List<ResourceLocation> probes = List.of(
                dupRawFirst, dupGenFirst, cookedFirst, sameRawProvided, sameRawGenerated,
                uniqueGenerated, id("test:other1"), id("test:other2"), unknown);
        for (ResourceLocation probe : probes) {
            boolean expected = referenceUsesGeneratedModel(recipes, probe);
            assertEquals(expected, indexed.contains(probe), "Precedence mismatch for " + probe);
        }
        assertFalse(indexed.contains(dupRawFirst));
        assertTrue(indexed.contains(dupGenFirst));
        assertFalse(indexed.contains(cookedFirst));
        assertFalse(indexed.contains(sameRawProvided));
        assertTrue(indexed.contains(sameRawGenerated));
        assertTrue(indexed.contains(uniqueGenerated));
    }

    @Test
    void emptyGeneratedSetShortCircuitsInConstantTimeWithoutRegistryKeyLookup() throws Exception {
        data = Map.of("k", "v");
        scripts = Map.of();
        DisplayRecipes cache = new DisplayRecipes(
                getClass().getDeclaredField("data"),
                getClass().getDeclaredField("scripts"),
                DisplayRecipesTest::indexFakeRecipes);
        assertNull(cache.read());
        cache.publish(List.of(
                new FakeRecipe(id("test:raw1"), id("test:cooked1"), "provided", "provided"),
                new FakeRecipe(id("test:raw2"), null, "provided", "provided")));

        AtomicInteger keyLookups = new AtomicInteger();
        Boolean result = cache.checkGeneratedModel(() -> {
            keyLookups.incrementAndGet();
            return id("test:raw1");
        });
        assertEquals(Boolean.FALSE, result);
        assertEquals(0, keyLookups.get(), "Empty generated-model set must not query item registry");
    }

    @Test
    void persistsAcrossEndFrameAndClearsOnClientLifecycleDisconnect() throws Exception {
        data = Map.of("k", "v");
        scripts = Map.of();
        DisplayRecipes cache = new DisplayRecipes(
                getClass().getDeclaredField("data"),
                getClass().getDeclaredField("scripts"),
                DisplayRecipesTest::indexFakeRecipes);
        DisplayRecipes.installForTest(cache);

        assertNull(DisplayRecipes.lookup());
        var recipes = List.of(new FakeRecipe(id("test:skewer"), null, "generated", "provided"));
        DisplayRecipes.store(recipes);
        assertSame(recipes, DisplayRecipes.lookup());

        // endFrame() must NOT wipe the cache anymore.
        DisplayRecipes.endFrame();
        assertSame(recipes, DisplayRecipes.lookup());
        assertEquals(Boolean.TRUE, cache.checkGeneratedModel(() -> id("test:skewer")));

        // Client disconnect/level unload must clear the cache immediately.
        ClientLifecycle.clearNowForTest();
        assertNull(DisplayRecipes.lookup());
        assertNull(cache.checkGeneratedModel(() -> id("test:skewer")));
    }

    @SuppressWarnings("unchecked")
    private static Set<ResourceLocation> indexFakeRecipes(List<?> raw) {
        return DisplayRecipes.indexGeneratedModels(
                (List<FakeRecipe>) raw,
                FakeRecipe::rawResult,
                FakeRecipe::cookedResult,
                FakeRecipe::rawModel,
                FakeRecipe::cookedModel);
    }

    private static boolean referenceUsesGeneratedModel(List<FakeRecipe> recipes, ResourceLocation id) {
        FakeRecipe matched = recipes.stream()
                .filter(r -> r.rawResult().equals(id) || (r.cookedResult() != null && r.cookedResult().equals(id)))
                .findFirst()
                .orElse(null);
        if (matched == null) return false;
        String model = matched.rawResult().equals(id) ? matched.rawModel() : matched.cookedModel();
        return "generated".equals(model);
    }

    private static ResourceLocation id(String raw) {
        return new ResourceLocation(raw);
    }
}
