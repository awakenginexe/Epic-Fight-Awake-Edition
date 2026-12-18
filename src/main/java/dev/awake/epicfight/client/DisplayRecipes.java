// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import dev.awake.epicfight.AwakeConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Grilling 1.1.1 rebuilds a private list of records and scans it for each rendered item.
 * Caches the verified recipe snapshot and first-match generated-model index across render frames,
 * invalidating immediately on volatile reload/script-sync reference swaps and client disconnect/unload.
 */
public final class DisplayRecipes {
    private static boolean checked;
    private static DisplayRecipes cache;

    static {
        ClientLifecycle.onDisconnectOrUnload(DisplayRecipes::clearCurrent);
    }

    private final Field data, scripts;
    private final Function<List<?>, Set<ResourceLocation>> generatedModelIndexer;
    private Object beforeData, beforeScripts;
    private List<?> list;
    private Set<ResourceLocation> generatedModelIds;
    private boolean reported;

    DisplayRecipes(Field data, Field scripts) {
        this(data, scripts, ignored -> null);
    }

    DisplayRecipes(Field data, Field scripts, Function<List<?>, Set<ResourceLocation>> generatedModelIndexer) {
        this.data = data;
        this.scripts = scripts;
        this.generatedModelIndexer = generatedModelIndexer;
    }

    public static List<?> lookup() {
        DisplayRecipes current = active();
        if (current == null) return null;
        try {
            List<?> hit = current.read();
            if (hit != null && !current.reported) {
                current.reported = true;
                AwakeConfig.LOGGER.info("Reusing verified display recipes across client render passes");
            }
            return hit;
        } catch (IllegalAccessException unavailable) {
            cache = null;
            return null;
        }
    }

    public static void store(List<?> list) {
        DisplayRecipes current = cache;
        if (current != null) current.publish(list);
    }

    /**
     * Returns {@code Boolean.TRUE}/{@code Boolean.FALSE} when the verified generated-model index
     * matches the live Grilling data and script snapshots, or {@code null} on cache miss/unavailable.
     */
    public static Boolean usesGeneratedModel(ItemStack stack) {
        if (stack == null) return null;
        DisplayRecipes current = active();
        if (current == null) return null;
        try {
            Set<ResourceLocation> generated = current.readGeneratedModels();
            if (generated == null) return null;
            if (generated.isEmpty()) return Boolean.FALSE;
            return Boolean.valueOf(generated.contains(BuiltInRegistries.ITEM.getKey(stack.getItem())));
        } catch (IllegalAccessException unavailable) {
            cache = null;
            return null;
        }
    }

    /** Retained as a no-op for FrameClock; invalidation is driven by volatile source swaps and ClientLifecycle. */
    static void endFrame() {}

    static void clearCurrent() {
        DisplayRecipes current = cache;
        if (current != null) current.clear();
    }

    static void installForTest(DisplayRecipes testCache) {
        checked = true;
        cache = testCache;
    }

    static void resetForTest() {
        checked = false;
        cache = null;
    }

    private static DisplayRecipes active() {
        if (!checked) {
            checked = true;
            cache = verify();
        }
        return cache;
    }

    void clear() {
        beforeData = beforeScripts = list = null;
        generatedModelIds = null;
    }

    void publish(List<?> result) {
        try {
            if (result == null || beforeData == null || beforeScripts == null
                    || beforeData != data.get(null) || beforeScripts != scripts.get(null)) {
                clear();
                return;
            }
            Set<ResourceLocation> indexed = generatedModelIndexer.apply(result);
            if (beforeData == data.get(null) && beforeScripts == scripts.get(null)) {
                list = result;
                generatedModelIds = indexed;
            } else {
                clear();
            }
        } catch (IllegalAccessException | RuntimeException unavailable) {
            clear();
        }
    }

    // The two volatile sources are replaced with Map.copyOf on reload or script sync.
    List<?> read() throws IllegalAccessException {
        Object current = data.get(null), script = scripts.get(null);
        if (current != beforeData || script != beforeScripts) {
            list = null;
            generatedModelIds = null;
            beforeData = current;
            beforeScripts = script;
        }
        return list;
    }

    Set<ResourceLocation> readGeneratedModels() throws IllegalAccessException {
        Object current = data.get(null), script = scripts.get(null);
        if (current != beforeData || script != beforeScripts) {
            clear();
            return null;
        }
        return generatedModelIds;
    }

    Boolean checkGeneratedModel(Supplier<ResourceLocation> itemKeyLookup) throws IllegalAccessException {
        Set<ResourceLocation> generated = readGeneratedModels();
        if (generated == null) return null;
        if (generated.isEmpty()) return Boolean.FALSE;
        return Boolean.valueOf(generated.contains(itemKeyLookup.get()));
    }

    /**
     * Preserves exact {@code findFirst()} and {@code rawResult}-before-{@code cookedResult}
     * precedence from {@code SkewerRecipes.usesGeneratedModel(ItemStack)}.
     */
    static <R> Set<ResourceLocation> indexGeneratedModels(
            List<R> recipes,
            Function<R, ResourceLocation> rawId,
            Function<R, ResourceLocation> cookedId,
            Function<R, String> rawModel,
            Function<R, String> cookedModel) {
        if (recipes == null) return null;
        Set<ResourceLocation> seen = new HashSet<>();
        Set<ResourceLocation> generated = new HashSet<>();
        for (R recipe : recipes) {
            if (recipe == null) return null;
            ResourceLocation raw = rawId.apply(recipe);
            if (raw == null) return null;
            if (seen.add(raw) && "generated".equals(rawModel.apply(recipe))) {
                generated.add(raw);
            }
            ResourceLocation cooked = cookedId.apply(recipe);
            if (cooked != null && seen.add(cooked) && "generated".equals(cookedModel.apply(recipe))) {
                generated.add(cooked);
            }
        }
        return generated.isEmpty() ? Set.of() : Set.copyOf(generated);
    }

    private static DisplayRecipes verify() {
        try {
            if (!TranslucentBatch.version(ModList.get(), "kaleidoscope_grilling", "1.1.1")) return null;
            String pkg = "cn.breezeth.kaleidoscope_grilling.";
            Class<?> manager = Class.forName(pkg + "data.GrillingDataManager");
            Class<?> skewerType = Class.forName(manager.getName() + "$Skewer");
            Class<?> recipesType = Class.forName(pkg + "skewer.SkewerRecipes");
            Class<?> recipeType = Class.forName(pkg + "skewer.SkewerRecipes$Recipe");
            for (Class<?> type : new Class<?>[]{manager, skewerType, recipesType, recipeType}) {
                if (!StockRenderTypes.stockHooks(type)) return null;
            }
            if (!skewerType.isRecord() || !recipeType.isRecord()) return null;
            Field builtIn = manager.getDeclaredField("BUILT_IN_SKEWERS");
            Field data = manager.getDeclaredField("SKEWERS");
            Field scripts = manager.getDeclaredField("SCRIPT_SKEWERS");
            if (!constantMap(builtIn) || !snapshot(data) || !snapshot(scripts)) return null;

            // SkewerRecipes$Recipe is package-private; accessible Method reflection works cleanly at reload time.
            Method rawResult = accessibleAccessor(recipeType, "rawResult", ResourceLocation.class);
            Method cookedResult = accessibleAccessor(recipeType, "cookedResult", ResourceLocation.class);
            Method recipeData = accessibleAccessor(recipeType, "data", skewerType);
            Method rawModel = accessibleAccessor(skewerType, "rawModel", String.class);
            Method cookedModel = accessibleAccessor(skewerType, "cookedModel", String.class);
            if (rawResult == null || cookedResult == null || recipeData == null
                    || rawModel == null || cookedModel == null) {
                return null;
            }

            Function<List<?>, Set<ResourceLocation>> indexer = entries -> indexReflective(
                    entries, rawResult, cookedResult, recipeData, rawModel, cookedModel);
            return new DisplayRecipes(data, scripts, indexer);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static Method accessibleAccessor(Class<?> owner, String name, Class<?> expectedReturn)
            throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name);
        if (method.getReturnType() != expectedReturn || !method.trySetAccessible()) return null;
        return method;
    }

    private static Set<ResourceLocation> indexReflective(
            List<?> recipes,
            Method rawResult,
            Method cookedResult,
            Method recipeData,
            Method rawModel,
            Method cookedModel) {
        if (recipes == null) return null;
        Set<ResourceLocation> seen = new HashSet<>();
        Set<ResourceLocation> generated = new HashSet<>();
        try {
            for (Object recipe : recipes) {
                if (recipe == null) return null;
                ResourceLocation raw = (ResourceLocation) rawResult.invoke(recipe);
                if (raw == null) return null;
                Object skewer = recipeData.invoke(recipe);
                if (skewer == null) return null;
                if (seen.add(raw)) {
                    Object model = rawModel.invoke(skewer);
                    if ("generated".equals(model)) generated.add(raw);
                }
                ResourceLocation cooked = (ResourceLocation) cookedResult.invoke(recipe);
                if (cooked != null && seen.add(cooked)) {
                    Object model = cookedModel.invoke(skewer);
                    if ("generated".equals(model)) generated.add(cooked);
                }
            }
            return generated.isEmpty() ? Set.of() : Set.copyOf(generated);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }

    private static boolean constantMap(Field field) {
        int mods = field.getModifiers();
        return field.getType() == Map.class && Modifier.isStatic(mods) && Modifier.isFinal(mods);
    }

    private static boolean snapshot(Field field) {
        int mods = field.getModifiers();
        return field.getType() == Map.class && Modifier.isStatic(mods)
                && Modifier.isVolatile(mods) && field.trySetAccessible();
    }
}
