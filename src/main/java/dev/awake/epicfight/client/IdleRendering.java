// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.AwakeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.monster.Zombie;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import yesman.epicfight.api.animation.AnimationClip;
import yesman.epicfight.api.animation.AnimationPlayer;
import yesman.epicfight.api.animation.LivingMotions;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.animation.types.MovementAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.animation.ClientAnimator;
import yesman.epicfight.api.client.animation.Layer;
import yesman.epicfight.api.client.model.Meshes;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.client.renderer.patched.entity.PHumanoidRenderer;
import yesman.epicfight.client.renderer.patched.entity.PIronGolemRenderer;
import yesman.epicfight.client.renderer.patched.entity.PPlayerRenderer;
import yesman.epicfight.client.renderer.patched.entity.PSpiderRenderer;
import yesman.epicfight.client.renderer.patched.entity.PatchedEntityRenderer;
import yesman.epicfight.client.renderer.patched.entity.PatchedLivingEntityRenderer;
import yesman.epicfight.client.world.capabilites.entitypatch.player.AbstractClientPlayerPatch;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.IronGolemPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.SkeletonPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.SpiderPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.WitherSkeletonPatch;
import yesman.epicfight.world.capabilities.entitypatch.mob.ZombiePatch;

import java.util.Map;
import java.util.WeakHashMap;

public final class IdleRendering {
    private static final Layer.Priority[] LAYERS = Layer.Priority.values();
    private static final boolean MAXIMUM = AwakeConfig.INSTANCE.profile == AwakeConfig.Profile.MAXIMUM_PERFORMANCE;
    private static final boolean SMOOTH = AwakeConfig.INSTANCE.smoothPoseLod && stockPoseHooks();
    private static final boolean RETAIN_GEOMETRY = AwakeConfig.INSTANCE.retainedIdleGeometry;
    private static final Map<Armature, Sample> SAMPLES = new WeakHashMap<>();

    static {
        ClientLifecycle.onDisconnectOrUnload(IdleRendering::clear);
    }

    private IdleRendering() {}

    public static void clear() { SAMPLES.clear(); }

    private static boolean stockPoseHooks() {
        for (Class<?> type : new Class<?>[]{PatchedEntityRenderer.class, PatchedLivingEntityRenderer.class,
                PPlayerRenderer.class, PHumanoidRenderer.class, PSpiderRenderer.class, PIronGolemRenderer.class,
                ClientAnimator.class, Layer.class, AnimationPlayer.class, MovementAnimation.class,
                StaticAnimation.class, Armature.class}) {
            String foreign = foreignPoseHook(StockRenderTypes.foreignHooks(type));
            if (foreign != null) {
                AwakeConfig.LOGGER.info("Interpolated animation disabled for pose hook {}", foreign);
                return false;
            }
        }
        return true;
    }

    static String foreignPoseHook(Set<String> hooks) {
        for (String name : hooks) {
            if (!name.startsWith("yesman.epicfight.mixin.")) return name;
        }
        return null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void setPose(PatchedLivingEntityRenderer renderer, LivingEntityPatch<?> patch,
                               Armature armature, float partialTick) {
        LivingEntity entity = patch.getOriginal();
        if (!RenderSystem.isOnRenderThread()) {
            renderer.setArmaturePose(patch, armature, partialTick);
            return;
        }
        int age = RenderBudget.poseAge(entity);
        boolean walk = SMOOTH && MAXIMUM && patch.currentLivingMotion == LivingMotions.WALK;
        AnimationClip clip = age > 0 ? eligibleClip(renderer.getClass(), patch, entity, age, walk) : null;
        if (SMOOTH) {
            if (clip != null && smooth(renderer, patch, armature, entity, clip, age, walk, partialTick)) return;
            if (clip == null) SAMPLES.remove(armature);
            long start = RenderStats.start();
            renderer.setArmaturePose(patch, armature, partialTick);
            if (RenderStats.ENABLED) RenderStats.pose(start, false, false);
            return;
        }
        if (clip == null) {
            if (!SAMPLES.isEmpty()) SAMPLES.remove(armature);
            long start = RenderStats.start();
            renderer.setArmaturePose(patch, armature, partialTick);
            if (RenderStats.ENABLED) RenderStats.pose(start, false, false);
            return;
        }

        int tick = entity.tickCount;
        int rootId = armature.rootJoint.getId();
        boolean mirrored = patch.isMirrorMode();
        float elapsed = patch.getClientAnimator().baseLayer.animationPlayer.getElapsedTime();
        Sample sample = SAMPLES.computeIfAbsent(armature, key -> new Sample());
        boolean continuous = sample.entityId == entity.getId() && sample.clip == clip
                && sample.age == age && sample.root == armature.getPoseMatrices()[rootId]
                && sample.head == entity.yHeadRot - entity.yBodyRot && sample.pitch == entity.getXRot()
                && sameMirrorState(sample.mirrored, mirrored)
                && elapsed >= sample.elapsed;
        if (continuous && reuseWithin(tick, sample.tick, age, elapsed, sample.elapsed)
                && sameSamplingWindow(sample.tick, tick, age, entity.getId())) {
            sample.draws++;
            sample.geometryFrame = sample.retain ? RenderBudget.frameFor(entity) : 0;
            if (RenderStats.ENABLED) RenderStats.poseReuse(false);
            return;
        }
        // Capture on the refresh draw only after this actor demonstrated a profitable reuse window.
        sample.retain = RETAIN_GEOMETRY && continuous
                && retainAfter(sample.draws, tick - sample.tick, age)
                && RenderBudget.distant(entity, entity.getClass() == RemotePlayer.class ? 32 : 24)
                && RenderBudget.geometryFrame(entity, age) != 0;
        sample.geometryFrame = sample.retain ? RenderBudget.frameFor(entity) : 0;
        sample.draws = 1;
        sample.age = age;
        sample.head = entity.yHeadRot - entity.yBodyRot;
        sample.pitch = entity.getXRot();
        long start = RenderStats.start();
        renderer.setArmaturePose(patch, armature, partialTick);
        if (RenderStats.ENABLED) RenderStats.pose(start, true, walk);
        sample.clip = clip;
        sample.entityId = entity.getId();
        sample.tick = tick;
        sample.elapsed = elapsed;
        sample.mirrored = mirrored;
        sample.root = armature.getPoseMatrices()[rootId];
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean smooth(PatchedLivingEntityRenderer renderer, LivingEntityPatch<?> patch, Armature armature,
                                  LivingEntity entity, AnimationClip clip, int age, boolean walk, float delta) {
        Sample sample = SAMPLES.get(armature);
        if (sample != null) sample.geometryFrame = 0;
        OpenMatrix4f[] poses = armature.getPoseMatrices();
        if (!RenderBudget.canInterpolate() || poses.length > 64 || entity.isInvisible() || entity.isFallFlying()
                || entity.isAutoSpinAttack() || entity.isSleeping() || !(delta >= 0 && delta <= 1)) return false;
        float yaw = entity.yBodyRot, oldYaw = entity.yBodyRotO;
        if (patch instanceof AbstractClientPlayerPatch<?> player) {
            yaw = player.getYRot();
            oldYaw = player.getYRotO();
        }
        float head = Mth.wrapDegrees(yaw - entity.yHeadRot);
        if (head != Mth.wrapDegrees(oldYaw - entity.yHeadRotO)) return false;
        AnimationPlayer player = patch.getClientAnimator().baseLayer.animationPlayer;
        float begin = player.getPrevElapsedTime(), end = player.getElapsedTime(), pitch = entity.getXRot();
        if (!Float.isFinite(begin) || !Float.isFinite(end) || begin > end) return false;
        if (sample == null) {
            if (SAMPLES.size() >= RetainedGeometry.SLOT_COUNT) return false;
            sample = new Sample();
            sample.blend = new InterpolatedPose(poses.length);
            SAMPLES.put(armature, sample);
        }
        boolean mirrored = patch.isMirrorMode();
        boolean sameClip = sample.clip == clip && sample.entityId == entity.getId()
                && sample.head == head && sample.pitch == pitch
                && sameMirrorState(sample.mirrored, mirrored);
        int tick = entity.tickCount;
        boolean cached = sameClip && sample.tick == tick && sample.begin == begin && sample.elapsed == end;
        if (!cached) {
            if (sameClip && (long) sample.tick + 1 == tick && sample.elapsed == begin) {
                sample.blend.advance();
            } else {
                long start = RenderStats.start();
                renderer.setArmaturePose(patch, armature, 0);
                sample.blend.start(poses);
                if (RenderStats.ENABLED) RenderStats.pose(start, true, walk);
            }
            long start = RenderStats.start();
            renderer.setArmaturePose(patch, armature, 1);
            sample.blend.end(poses);
            if (RenderStats.ENABLED) RenderStats.pose(start, true, walk);
            sample.clip = clip;
            sample.entityId = entity.getId();
            sample.tick = tick;
            sample.begin = begin;
            sample.elapsed = end;
            sample.head = head;
            sample.pitch = pitch;
            sample.mirrored = mirrored;
        }
        if (!sample.blend.apply(poses, delta)) return false;
        sample.root = poses[armature.rootJoint.getId()];
        if (RETAIN_GEOMETRY && cached && sample.blend.constant && !walk
                && RenderBudget.distant(entity, entity.getClass() == RemotePlayer.class ? 32 : 24)) {
            sample.geometryFrame = RenderBudget.geometryFrame(entity, age);
        }
        if (RenderStats.ENABLED) {
            if (cached) RenderStats.poseReuse(walk);
            RenderStats.interpolatedPose();
        }
        return true;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static boolean retainsBody(PatchedLivingEntityRenderer renderer, LivingEntityPatch<?> patch,
                                      SkinnedMesh mesh, Armature armature, OpenMatrix4f[] poses) {
        LivingEntity entity = patch.getOriginal();
        if (!RenderSystem.isOnRenderThread() || entity.isInvisible() || !entity.isAlive()) return false;
        long frame = RenderBudget.frameFor(entity);
        if (frame == 0 || armature.getPoseMatrices() != poses) return false;
        Sample sample = SAMPLES.get(armature);
        if (sample == null || sample.geometryFrame != frame || sample.entityId != entity.getId()
                || sample.root != poses[armature.rootJoint.getId()]) return false;
        var provider = renderer.getMeshProvider(patch);
        return (provider == Meshes.BIPED || provider == Meshes.ALEX || provider == Meshes.BIPED_OLD_TEX
                || provider == Meshes.SKELETON || provider == Meshes.SPIDER || provider == Meshes.IRON_GOLEM)
                && mesh == provider.get();
    }

    static boolean sameMirrorState(boolean cachedMirrored, boolean currentMirrored) {
        return cachedMirrored == currentMirrored;
    }

    static boolean eligibleAnimatorState(Object animator) {
        return animator instanceof ClientAnimatorAccess access && eligibleAnimatorState(access.awake$isSwitchingHands());
    }

    static boolean eligibleAnimatorState(boolean switchingHands) {
        return !switchingHands;
    }

    static boolean reuseWithin(int tick, int lastTick, int maxAge, float elapsed, float lastElapsed) {
        return tick >= lastTick && (long) tick - lastTick < maxAge && elapsed >= lastElapsed;
    }

    static boolean sameSamplingWindow(int lastTick, int tick, int age, int id) {
        return Math.floorDiv((long) lastTick + id, age) == Math.floorDiv((long) tick + id, age);
    }

    static boolean retainAfter(int draws, int ticks, int age) {
        return draws >= 5 && ticks == age;
    }

    static AnimationClip eligibleClip(Class<?> renderer, LivingEntityPatch<?> patch, LivingEntity entity, int age, boolean walk) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == entity || (!walk && patch.currentLivingMotion != LivingMotions.IDLE)
                || patch.getAnimator().getClass() != ClientAnimator.class) return null;

        AnimationPlayer player = patch.getClientAnimator().baseLayer.animationPlayer;
        AssetAccessor<?> clip = player.getAnimation();
        boolean remote = entity.getClass() == RemotePlayer.class;
        if (!isStockLocomotion(renderer, patch.getClass(), entity.getClass(), clip, walk)) return null;

        double limit = MAXIMUM ? Math.max(remote ? 18 : 12, (remote ? 32 : 26) - 4 * age) + (walk ? 8 : 0)
                : remote ? (age >= 2 ? 36 : 48) : (age >= 2 ? 24 : 36);
        if (!RenderBudget.distant(entity, limit)
                || RenderBudget.focused(entity) || mc.getEntityRenderDispatcher().shouldRenderHitBoxes()
                || mc.shouldEntityAppearGlowing(entity) || !entity.isAlive() || entity.isBaby()
                || entity.isSpectator() || entity.isPassenger() || entity.isUsingItem() || entity.swinging || entity.hurtTime > 0
                || (!walk && entity.walkAnimation.speed() > 0.03F) || entity.yBodyRot != entity.yBodyRotO
                || entity.yHeadRot != entity.yHeadRotO || entity.getXRot() != entity.xRotO
                || entity instanceof Mob mob && (mob.isAggressive() || mob.getTarget() != null)
                || remote && (entity.isCrouching() || entity.isSprinting())) return null;
        var state = patch.getEntityState();
        if (state.inaction() || state.attacking()) return null;

        ClientAnimator animator = patch.getClientAnimator();
        if (!eligibleAnimatorState(animator)) {
            return null;
        }
        if (animator.baseLayer.getNextAnimation() != null || player.isReversed()) return null;
        for (Layer.Priority layer : LAYERS) {
            if (!animator.getCompositeLayer(layer).isOff()) return null;
        }
        if (!(clip.get() instanceof StaticAnimation animation)
                || animation.getClass() != (walk ? MovementAnimation.class : StaticAnimation.class)
                || animation.getProperty(StaticAnimationProperty.POSE_MODIFIER).isPresent()) return null;
        return animation.getAnimationClip();
    }

    private static boolean isStockLocomotion(Class<?> renderer, Class<?> patch, Class<?> entity, AssetAccessor<?> clip, boolean walk) {
        if (renderer == PHumanoidRenderer.class) {
            return entity == Zombie.class && patch == ZombiePatch.class && clip == (walk ? Animations.ZOMBIE_WALK : Animations.ZOMBIE_IDLE)
                    || entity == Skeleton.class && patch == SkeletonPatch.class && clip == (walk ? Animations.BIPED_WALK : Animations.BIPED_IDLE)
                    || entity == WitherSkeleton.class && patch == WitherSkeletonPatch.class && clip == (walk ? Animations.WITHER_SKELETON_WALK : Animations.WITHER_SKELETON_IDLE);
        }
        return renderer == PSpiderRenderer.class && entity == Spider.class && patch == SpiderPatch.class && clip == (walk ? Animations.SPIDER_CRAWL : Animations.SPIDER_IDLE)
                || renderer == PIronGolemRenderer.class && entity == IronGolem.class && patch == IronGolemPatch.class && clip == (walk ? Animations.GOLEM_WALK : Animations.GOLEM_IDLE)
                || renderer == PPlayerRenderer.class && entity == RemotePlayer.class && patch == AbstractClientPlayerPatch.class && clip == (walk ? Animations.BIPED_WALK : Animations.BIPED_IDLE);
    }

    private static final class Sample {
        AnimationClip clip;
        long geometryFrame;
        int entityId;
        int tick;
        int age, draws;
        boolean retain;
        boolean mirrored;
        float elapsed;
        float begin, head, pitch;
        OpenMatrix4f root;
        InterpolatedPose blend;
    }
}
