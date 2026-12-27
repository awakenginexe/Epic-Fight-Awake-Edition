// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.benchmark.mixin;

import dev.awake.benchmark.FrameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Production Forge 1.20.1 names. Missing optional methods leave zero coverage in profile.csv.
@Pseudo
@Mixin(targets = "net.minecraft.client.Minecraft", remap = false, priority = 400)
abstract class MinecraftProbe {
    @Inject(method = "m_91398_()V", at = @At("HEAD"), require = 0)
    private void awakebench$enterTICK(CallbackInfo ci) { FrameProfile.TICK.enter(); }
    @Inject(method = "m_91398_()V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveTICK(CallbackInfo ci) { FrameProfile.TICK.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.multiplayer.ClientLevel", remap = false, priority = 400)
abstract class ClientLevelProbe {
    @Inject(method = "m_104804_()V", at = @At("HEAD"), require = 0)
    private void awakebench$enterENTITIES(CallbackInfo ci) { FrameProfile.ENTITIES.enter(); }
    @Inject(method = "m_104804_()V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveENTITIES(CallbackInfo ci) { FrameProfile.ENTITIES.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.GameRenderer", remap = false, priority = 400)
abstract class GameRendererProbe {
    @Inject(method = "m_109093_(FJZ)V", at = @At("HEAD"), require = 0)
    private void awakebench$enterRENDER(CallbackInfo ci) { FrameProfile.RENDER.enter(); }
    @Inject(method = "m_109093_(FJZ)V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveRENDER(CallbackInfo ci) { FrameProfile.RENDER.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.LevelRenderer", remap = false, priority = 400)
abstract class LevelRendererProbe {
    @Inject(method = "m_109599_", at = @At("HEAD"), require = 0)
    private void awakebench$enterLEVEL(CallbackInfo ci) { FrameProfile.LEVEL.enter(); }
    @Inject(method = "m_109599_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveLEVEL(CallbackInfo ci) { FrameProfile.LEVEL.leave(); }
    @Inject(method = "m_109517_", at = @At("HEAD"), require = 0)
    private void awakebench$enterACTOR(CallbackInfo ci) { FrameProfile.ACTOR.enter(); }
    @Inject(method = "m_109517_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveACTOR(CallbackInfo ci) { FrameProfile.ACTOR.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.entity.EntityRenderDispatcher", remap = false, priority = 400)
abstract class EntityRenderDispatcherProbe {
    @Inject(method = "m_114397_", at = @At("HEAD"), require = 0)
    private void awakebench$enterVISIBILITY(CallbackInfoReturnable<?> ci) { FrameProfile.VISIBILITY.enter(); }
    @Inject(method = "m_114397_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveVISIBILITY(CallbackInfoReturnable<?> ci) { FrameProfile.VISIBILITY.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.renderer.entity.EntityRenderer", remap = false, priority = 400)
abstract class EntityRendererProbe {
    @Inject(method = "m_7649_", at = @At("HEAD"), require = 0)
    private void awakebench$enterNAME(CallbackInfo ci) { FrameProfile.NAME.enter(); }
    @Inject(method = "m_7649_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveNAME(CallbackInfo ci) { FrameProfile.NAME.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraft.client.particle.ParticleEngine", remap = false, priority = 400)
abstract class ParticleEngineProbe {
    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void awakebench$enterPARTICLES(CallbackInfo ci) { FrameProfile.PARTICLES.enter(); }
    @Inject(method = "render", at = @At("RETURN"), require = 0)
    private void awakebench$leavePARTICLES(CallbackInfo ci) { FrameProfile.PARTICLES.leave(); }
}

@Pseudo
@Mixin(targets = "com.mojang.blaze3d.platform.Window", remap = false, priority = 400)
abstract class WindowProbe {
    @Inject(method = "m_85435_()V", at = @At("HEAD"), require = 0)
    private void awakebench$enterDISPLAY(CallbackInfo ci) { FrameProfile.DISPLAY.enter(); }
    @Inject(method = "m_85435_()V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveDISPLAY(CallbackInfo ci) { FrameProfile.DISPLAY.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer", remap = false, priority = 400)
abstract class PatchedLivingEntityRendererProbe {
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V", at = @At("HEAD"), require = 0)
    private void awakebench$enterEPIC(CallbackInfo ci) { FrameProfile.EPIC.enter(); }
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveEPIC(CallbackInfo ci) { FrameProfile.EPIC.leave(); }
    @Inject(method = "prepareVanillaModel", at = @At("HEAD"), require = 0)
    private void awakebench$enterMODEL(CallbackInfo ci) { FrameProfile.MODEL.enter(); }
    @Inject(method = "prepareVanillaModel", at = @At("RETURN"), require = 0)
    private void awakebench$leaveMODEL(CallbackInfo ci) { FrameProfile.MODEL.leave(); }
    @Inject(method = "prepareModel", at = @At("HEAD"), require = 0)
    private void awakebench$enterPrepareModel(CallbackInfo ci) { FrameProfile.PREPARE.enter(); }
    @Inject(method = "prepareModel", at = @At("RETURN"), require = 0)
    private void awakebench$leavePrepareModel(CallbackInfo ci) { FrameProfile.PREPARE.leave(); }
    @Inject(method = "mulPoseStack", at = @At("HEAD"), require = 0)
    private void awakebench$enterMulPoseStack(CallbackInfo ci) { FrameProfile.PREPARE.enter(); }
    @Inject(method = "mulPoseStack", at = @At("RETURN"), require = 0)
    private void awakebench$leaveMulPoseStack(CallbackInfo ci) { FrameProfile.PREPARE.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer", remap = false, priority = 1500)
abstract class PatchedLayerProbe {
    @Inject(method = "renderLayer", at = @At("HEAD"), require = 0)
    private void awakebench$enterLAYERS(CallbackInfo ci) { FrameProfile.LAYERS.enter(); }
    @Inject(method = "renderLayer", at = @At("RETURN"), require = 0)
    private void awakebench$leaveLAYERS(CallbackInfo ci) { FrameProfile.LAYERS.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer", remap = false, priority = 400)
abstract class PatchedEntityRendererProbe {
    @Inject(method = "setArmaturePose", at = @At("HEAD"), require = 0)
    private void awakebench$enterPOSE(CallbackInfo ci) { FrameProfile.POSE.enter(); }
    @Inject(method = "setArmaturePose", at = @At("RETURN"), require = 0)
    private void awakebench$leavePOSE(CallbackInfo ci) { FrameProfile.POSE.leave(); }
}

@Pseudo
@Mixin(targets = "dev.awake.epicfight.client.SkinKernel", remap = false, priority = 400)
abstract class SkinKernelProbe {
    @Inject(method = "deformPacked", at = @At("HEAD"), require = 0)
    private void awakebench$enterDeformPacked(CallbackInfoReturnable<?> ci) { FrameProfile.SKIN.enter(); }
    @Inject(method = "deformPacked", at = @At("RETURN"), require = 0)
    private void awakebench$leaveDeformPacked(CallbackInfoReturnable<?> ci) { FrameProfile.SKIN.leave(); }
    @Inject(method = "deform", at = @At("HEAD"), require = 0)
    private void awakebench$enterDeform(CallbackInfoReturnable<?> ci) { FrameProfile.SKIN.enter(); }
    @Inject(method = "deform", at = @At("RETURN"), require = 0)
    private void awakebench$leaveDeform(CallbackInfoReturnable<?> ci) { FrameProfile.SKIN.leave(); }
}

@Pseudo
@Mixin(targets = "dev.awake.epicfight.client.BulkVertices", remap = false, priority = 400)
abstract class BulkVerticesProbe {
    @Inject(method = "packView(Ljava/nio/ByteBuffer;I[I[I[F[F[F[I[FIII)I", at = @At("HEAD"), require = 0)
    private static void awakebench$enterPackView(CallbackInfoReturnable<?> ci) { FrameProfile.PACK.enter(); }
    @Inject(method = "packView(Ljava/nio/ByteBuffer;I[I[I[F[F[F[I[FIII)I", at = @At("RETURN"), require = 0)
    private static void awakebench$leavePackView(CallbackInfoReturnable<?> ci) { FrameProfile.PACK.leave(); }
    @Inject(method = "pack(Ljava/nio/ByteBuffer;I[I[II[F[I[FIII)I", at = @At("HEAD"), require = 0)
    private static void awakebench$enterPack(CallbackInfoReturnable<?> ci) { FrameProfile.PACK.enter(); }
    @Inject(method = "pack(Ljava/nio/ByteBuffer;I[I[II[F[I[FIII)I", at = @At("RETURN"), require = 0)
    private static void awakebench$leavePack(CallbackInfoReturnable<?> ci) { FrameProfile.PACK.leave(); }
}

@Pseudo
@Mixin(targets = "dev.awake.epicfight.client.TriangleOrder", remap = false, priority = 400)
abstract class TriangleOrderProbe {
    @Inject(method = "sort", at = @At("HEAD"), require = 0)
    private void awakebench$enterSort(CallbackInfoReturnable<?> ci) { FrameProfile.SORT.enter(); }
    @Inject(method = "sort", at = @At("RETURN"), require = 0)
    private void awakebench$leaveSort(CallbackInfoReturnable<?> ci) { FrameProfile.SORT.leave(); }
    @Inject(method = "sortAndWriteDirect", at = @At("HEAD"), require = 0)
    private void awakebench$enterSortDirect(CallbackInfoReturnable<?> ci) { FrameProfile.SORT.enter(); }
    @Inject(method = "sortAndWriteDirect", at = @At("RETURN"), require = 0)
    private void awakebench$leaveSortDirect(CallbackInfoReturnable<?> ci) { FrameProfile.SORT.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.layer.RenderOriginalModelLayer", remap = false, priority = 400)
abstract class RenderOriginalModelLayerProbe {
    @Inject(method = "renderLayer", at = @At("HEAD"), require = 0)
    private void awakebench$enterORIGINAL(CallbackInfo ci) { FrameProfile.ORIGINAL.enter(); }
    @Inject(method = "renderLayer", at = @At("RETURN"), require = 0)
    private void awakebench$leaveORIGINAL(CallbackInfo ci) { FrameProfile.ORIGINAL.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.layer.SyncedModelLayer", remap = false, priority = 1500)
abstract class SyncedModelLayerProbe {
    @Inject(method = "renderLayer", at = @At("HEAD"), require = 0)
    private void awakebench$enterORIGINAL(CallbackInfo ci) { FrameProfile.ORIGINAL.enter(); }
    @Inject(method = "renderLayer", at = @At("RETURN"), require = 0)
    private void awakebench$leaveORIGINAL(CallbackInfo ci) { FrameProfile.ORIGINAL.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.layer.WearableItemLayer", remap = false, priority = 1500)
abstract class WearableItemLayerProbe {
    @Inject(method = "renderLayer", at = @At("HEAD"), require = 0)
    private void awakebench$enterARMOR(CallbackInfo ci) { FrameProfile.ARMOR.enter(); }
    @Inject(method = "renderLayer", at = @At("RETURN"), require = 0)
    private void awakebench$leaveARMOR(CallbackInfo ci) { FrameProfile.ARMOR.leave(); }
}

@Pseudo
@Mixin(targets = "yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer", remap = false, priority = 400)
abstract class PatchedItemInHandLayerProbe {
    @Inject(method = "renderLayer", at = @At("HEAD"), require = 0)
    private void awakebench$enterHELD(CallbackInfo ci) { FrameProfile.HELD.enter(); }
    @Inject(method = "renderLayer", at = @At("RETURN"), require = 0)
    private void awakebench$leaveHELD(CallbackInfo ci) { FrameProfile.HELD.leave(); }
}

@Pseudo
@Mixin(targets = "net.irisshaders.batchedentityrendering.impl.FullyBufferedMultiBufferSource", remap = false, priority = 400)
abstract class FullyBufferedMultiBufferSourceProbe {
    @Inject(method = "m_109911_()V", at = @At("HEAD"), require = 0)
    private void awakebench$enterFLUSH(CallbackInfo ci) { FrameProfile.FLUSH.enter(); }
    @Inject(method = "m_109911_()V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveFLUSH(CallbackInfo ci) { FrameProfile.FLUSH.leave(); }
    @Inject(method = "readyUp()V", at = @At("HEAD"), require = 0)
    private void awakebench$enterCOLLECT(CallbackInfo ci) { FrameProfile.COLLECT.enter(); }
    @Inject(method = "readyUp()V", at = @At("RETURN"), require = 0)
    private void awakebench$leaveCOLLECT(CallbackInfo ci) { FrameProfile.COLLECT.leave(); }
}

// Ordering stays inside the enclosing flush. A manager mixin disables the production order path.
@Pseudo
@Mixin(targets = "net.irisshaders.batchedentityrendering.impl.BufferSegmentRenderer", remap = false, priority = 400)
abstract class BufferSegmentRendererProbe {
    @Inject(method = "drawInner", at = @At("HEAD"), require = 0)
    private void awakebench$enterSEGMENT(CallbackInfo ci) { FrameProfile.SEGMENT.enter(); }
    @Inject(method = "drawInner", at = @At("RETURN"), require = 0)
    private void awakebench$leaveSEGMENT(CallbackInfo ci) { FrameProfile.SEGMENT.leave(); }
}

@Pseudo
@Mixin(targets = "com.mojang.blaze3d.vertex.VertexBuffer", remap = false, priority = 400)
abstract class VertexBufferProbe {
    @Inject(method = "m_231221_", at = @At("HEAD"), require = 0)
    private void awakebench$enterUPLOAD(CallbackInfo ci) { FrameProfile.UPLOAD.enter(); }
    @Inject(method = "m_231221_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveUPLOAD(CallbackInfo ci) { FrameProfile.UPLOAD.leave(); }
    @Inject(method = "m_253207_", at = @At("HEAD"), require = 0)
    private void awakebench$enterDRAW(CallbackInfo ci) { FrameProfile.DRAW.enter(); }
    @Inject(method = "m_253207_", at = @At("RETURN"), require = 0)
    private void awakebench$leaveDRAW(CallbackInfo ci) { FrameProfile.DRAW.leave(); }
}

@Pseudo
@Mixin(targets = "net.minecraftforge.common.ForgeHooks", remap = false, priority = 400)
abstract class ForgeHooksProbe {
    @Inject(method = "onLivingTick", at = @At("HEAD"), require = 0)
    private static void awakebench$enterLIVING(CallbackInfoReturnable<?> ci) { FrameProfile.LIVING.enter(); }
    @Inject(method = "onLivingTick", at = @At("RETURN"), require = 0)
    private static void awakebench$leaveLIVING(CallbackInfoReturnable<?> ci) { FrameProfile.LIVING.leave(); }
}

@Pseudo
@Mixin(targets = "net.bettercombat.logic.WeaponRegistry", remap = false, priority = 400)
abstract class WeaponRegistryProbe {
    @Inject(method = "getAttributes(Lnet/minecraft/world/item/ItemStack;)Lnet/bettercombat/api/WeaponAttributes;",
            at = @At("HEAD"), require = 0)
    private static void awakebench$query(CallbackInfoReturnable<?> ci) { FrameProfile.weapon(); }
}
