// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.awake.epicfight.client.LayerFastPath;
import dev.awake.epicfight.client.SyncedModelLayerFastPath;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.client.renderer.patched.layer.PatchedLayer;
import yesman.epicfight.client.renderer.patched.layer.SyncedModelLayer;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

@Mixin(value = PatchedLivingEntityRenderer.class, remap = false)
abstract class PatchedLayerDispatchMixin {
    @Shadow @Final protected Map<Class<?>, PatchedLayer<?, ?, ?, ?>> patchedLayers;
    @Shadow @Final private static Map<Class<?>, Supplier<PatchedLayer<?, ?, ?, ?>>> CLAIMED;
    @Shadow protected abstract PatchedLayer<?, ?, ?, ?> handlerFor(Class<?> layerClass);

    @Unique private static final Deque<List<? extends RenderLayer<?, ?>>> AWAKE_INIT_LAYERS = new ArrayDeque<>();

    @Inject(method = "initLayerLast", at = @At("HEAD"))
    private void awake$captureInitLayers(EntityRendererProvider.Context context, EntityType<?> entityType,
                                         CallbackInfoReturnable<?> cir) {
        Object raw = entityType == EntityType.PLAYER
                ? context.getEntityRenderDispatcher().getSkinMap().get("default")
                : context.getEntityRenderDispatcher().renderers.get(entityType);
        if (raw instanceof LivingEntityRendererLayersAccessor accessor) {
            List<? extends RenderLayer<?, ?>> layers = accessor.awake$layers();
            AWAKE_INIT_LAYERS.push(layers != null ? layers : List.of());
        } else {
            AWAKE_INIT_LAYERS.push(List.of());
        }
    }

    @Inject(method = "initLayerLast", at = @At("RETURN"))
    private void awake$clearInitLayers(CallbackInfoReturnable<?> cir) {
        if (!AWAKE_INIT_LAYERS.isEmpty()) {
            AWAKE_INIT_LAYERS.pop();
        }
    }

    @Redirect(method = "initLayerLast", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/entity/PatchedLivingEntityRenderer;handlerFor(Ljava/lang/Class;)Lyesman/epicfight/client/renderer/patched/layer/PatchedLayer;"))
    private PatchedLayer<?, ?, ?, ?> awake$isolateInitHandler(PatchedLivingEntityRenderer<?, ?, ?, ?, ?> self,
                                                              Class<?> layerClass) {
        List<? extends RenderLayer<?, ?>> layers = AWAKE_INIT_LAYERS.peek();
        return awake$resolveLayer(layerClass, layers != null && layers.isEmpty() ? null : layers);
    }

    @Inject(method = "renderLayer", at = @At("HEAD"))
    private void awake$enterLayerBatch(LivingEntityRenderer<?, ?> renderer, LivingEntityPatch<?> patch,
                                       LivingEntity entity, OpenMatrix4f[] poses, MultiBufferSource buffer,
                                       PoseStack poseStack, int packedLight, float partialTicks, CallbackInfo ci) {
        if (RenderSystem.isOnRenderThread()) {
            List<? extends RenderLayer<?, ?>> layers = ((LivingEntityRendererLayersAccessor) renderer).awake$layers();
            SyncedModelLayerFastPath.beginBatch(poseStack, layers);
        }
    }

    @Inject(method = "renderLayer", at = @At("RETURN"))
    private void awake$leaveLayerBatch(CallbackInfo ci) {
        if (RenderSystem.isOnRenderThread()) {
            SyncedModelLayerFastPath.endCurrentBatch();
        }
    }

    // Keep the iterator and lookups live so earlier callbacks can change later dispatch.
    @Redirect(method = "renderLayer", at = @At(value = "INVOKE",
            target = "Ljava/lang/Class;isAnonymousClass()Z"), require = 0)
    private boolean awake$cachedAnonymousCheck(Class<?> type) {
        return LayerFastPath.isAnonymous(type);
    }

    @Redirect(method = "renderLayer", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/entity/PatchedLivingEntityRenderer;handlerFor(Ljava/lang/Class;)Lyesman/epicfight/client/renderer/patched/layer/PatchedLayer;"))
    private PatchedLayer<?, ?, ?, ?> awake$isolateRenderHandler(PatchedLivingEntityRenderer<?, ?, ?, ?, ?> self,
                                                                Class<?> layerClass) {
        List<? extends RenderLayer<?, ?>> layers = RenderSystem.isOnRenderThread()
                ? SyncedModelLayerFastPath.currentRenderLayers()
                : null;
        return awake$resolveLayer(layerClass, layers);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "renderLayer", at = @At(value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/layer/PatchedLayer;renderLayer(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/layers/RenderLayer;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I[Lyesman/epicfight/api/utils/math/OpenMatrix4f;FFFF)V"))
    private void awake$flushBatchBeforePatchedLayer(PatchedLayer handler, LivingEntity entity,
                                                    LivingEntityPatch patch, RenderLayer layer,
                                                    PoseStack poseStack, MultiBufferSource buffer,
                                                    int packedLight, OpenMatrix4f[] poses,
                                                    float bob, float yRot, float xRot, float partialTicks) {
        boolean onRender = RenderSystem.isOnRenderThread();
        SyncedModelLayerFastPath.BatchFrame owned = onRender ? SyncedModelLayerFastPath.currentBatch() : null;
        if (onRender && handler.getClass() != SyncedModelLayer.class) {
            SyncedModelLayerFastPath.flushBatch(poseStack);
        }
        boolean completed = false;
        try {
            handler.renderLayer(entity, patch, layer, poseStack, buffer, packedLight, poses, bob, yRot, xRot, partialTicks);
            completed = true;
        } finally {
            if (!completed && owned != null) {
                SyncedModelLayerFastPath.unwindIncluding(owned);
            }
        }
    }

    @Unique
    private PatchedLayer<?, ?, ?, ?> awake$resolveLayer(Class<?> layerClass,
                                                        List<? extends RenderLayer<?, ?>> vanillaLayers) {
        PatchedLayer<?, ?, ?, ?> cached = patchedLayers.get(layerClass);
        if (cached != null) {
            return cached;
        }
        if (LayerFastPath.shouldIsolateInheritedHandLayer(layerClass, patchedLayers, CLAIMED, vanillaLayers)) {
            SyncedModelLayer<?, ?, ?> fallback = new SyncedModelLayer<>();
            patchedLayers.put(layerClass, fallback);
            return fallback;
        }
        return handlerFor(layerClass);
    }

    @Inject(method = "getOverlayCoord", at = @At("HEAD"), cancellable = true, require = 0)
    private void awake$fastOverlayCoord(LivingEntity entity, LivingEntityPatch<?> patch, float partialTicks,
                                        CallbackInfoReturnable<Integer> callback) {
        if (LayerFastPath.stockDecorations()
                && (Object) patch.getEntityDecorations() instanceof LayerFastPath.DecorationsAccess access
                && !access.awake$hasOverlay()) {
            callback.setReturnValue(OverlayTexture.pack(0, OverlayTexture.v(entity.hurtTime > 0 || entity.deathTime > 0)));
        }
    }

    @Redirect(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V",
            at = @At(value = "INVOKE",
                    target = "Lyesman/epicfight/world/capabilities/entitypatch/EntityDecorations;listDecorationOverlays()Ljava/util/stream/Stream;"),
            require = 0)
    private Stream<?> awake$skipEmptyOverlayStream(EntityDecorations decorations) {
        if (LayerFastPath.stockDecorations()
                && (Object) decorations instanceof LayerFastPath.DecorationsAccess access
                && !access.awake$hasDecorationOverlays()) {
            return null;
        }
        return decorations.listDecorationOverlays();
    }

    @Redirect(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"),
            require = 0)
    private <T> void awake$forEachNonEmptyOverlay(Stream<T> stream, Consumer<? super T> action) {
        if (stream != null) stream.forEach(action);
    }
}
