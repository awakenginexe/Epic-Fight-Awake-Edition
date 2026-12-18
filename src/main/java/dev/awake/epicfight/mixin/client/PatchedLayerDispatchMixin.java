// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.LayerFastPath;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.world.capabilities.entitypatch.EntityDecorations;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

import java.util.function.Consumer;
import java.util.stream.Stream;

@Mixin(value = PatchedLivingEntityRenderer.class, remap = false)
abstract class PatchedLayerDispatchMixin {
    // Keep the iterator and lookups live so earlier callbacks can change later dispatch.
    @Redirect(method = "renderLayer", at = @At(value = "INVOKE",
            target = "Ljava/lang/Class;isAnonymousClass()Z"), require = 0)
    private boolean awake$cachedAnonymousCheck(Class<?> type) {
        return LayerFastPath.isAnonymous(type);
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
