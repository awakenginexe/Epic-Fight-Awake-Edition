// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import dev.awake.epicfight.AwakeConfig.TransformFeedbackSkinning;
import dev.awake.epicfight.client.ComputePolicy;
import dev.awake.epicfight.client.ArmorTrimCache;
import dev.awake.epicfight.client.CpuSkinning;
import dev.awake.epicfight.client.DistantMobCompatibility;
import dev.awake.epicfight.client.FeedbackSkinning;
import dev.awake.epicfight.client.IdleRendering;
import dev.awake.epicfight.client.StreamDraw;
import dev.awake.epicfight.client.VanillaPoseSyncFastPath;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.api.client.model.Meshes;

@Mixin(value = Meshes.class, remap = false)
abstract class MeshReloadMixin {
    @Inject(method = "reload(Lnet/minecraft/server/packs/resources/ResourceManager;)V", at = @At("TAIL"), require = 0)
    private static void awake$reloadBodyRendering(ResourceManager resources, CallbackInfo callback) {
        if (RenderSystem.isOnRenderThread()) {
            awake$clearOnRenderThread(resources);
        } else {
            RenderSystem.recordRenderCall(() -> awake$clearOnRenderThread(resources));
        }
    }

    @Unique private static void awake$clearOnRenderThread(ResourceManager resources) {
        var config = AwakeConfig.INSTANCE;
        if (config.retainedIdleGeometry || config.reuseArmorPasses || config.cacheAtlasUvs || config.compiledSkinning
                || config.transformFeedbackSkinning != TransformFeedbackSkinning.OFF) {
            CpuSkinning.clearRetainedGeometry();
        }
        if (config.transformFeedbackSkinning != TransformFeedbackSkinning.OFF) FeedbackSkinning.close();
        if (config.persistentUploads) StreamDraw.reset();
        if (config.gpuSafety) ComputePolicy.reset();
        if (config.cacheArmorTrims) ArmorTrimCache.clear();
        if (config.idleLod) IdleRendering.clear();
        if (config.epicFightLayerFastPath) VanillaPoseSyncFastPath.clear();
        if (config.distantMobRenderer) DistantMobCompatibility.reload(resources);
    }
}
