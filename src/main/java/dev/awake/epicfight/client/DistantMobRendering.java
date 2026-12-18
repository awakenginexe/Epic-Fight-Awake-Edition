// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.mixin.client.VisualDecorationAccess;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.RenderLivingEvent;
import yesman.epicfight.api.client.model.Meshes;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.client.renderer.patched.entity.PHumanoidRenderer;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

public final class DistantMobRendering {
    private DistantMobRendering() {}

    public static boolean useVanilla(RenderEngine engine, RenderLivingEvent.Pre<?, ?> event, LivingEntityPatch<?> patch) {
        var entity = event.getEntity();
        if (event.isCanceled() || entity.getClass() != Zombie.class || entity.getType() != EntityType.ZOMBIE
                || event.getRenderer().getClass() != ZombieRenderer.class || !RenderSystem.isOnRenderThread()) return false;

        int distance = RenderBudget.distantMobDistance(entity);
        Zombie zombie = (Zombie) entity;
        if (distance == 0 || !RenderBudget.distant(entity, distance) || engine.shouldRenderVanillaModel()
                || entity.isInvisible() || entity.isOnFire() || entity.hasCustomName() || entity.isCustomNameVisible()
                || entity.isVehicle() || entity.getTicksFrozen() != 0 || entity.isInWaterOrBubble()
                || zombie.isLeashed() || zombie.isUnderWaterConverting() || !entity.getActiveEffects().isEmpty()
                || !entity.getMainHandItem().isEmpty() || !entity.getOffhandItem().isEmpty()) return false;
        for (ItemStack armor : entity.getArmorSlots()) {
            if (!armor.isEmpty()) return false;
        }
        var renderer = engine.getEntityRenderer(entity);
        if (renderer == null || renderer.getClass() != PHumanoidRenderer.class || renderer.getDefaultMesh() != Meshes.BIPED_OLD_TEX
                || IdleRendering.eligibleClip(renderer.getClass(), patch, entity, 3, false) == null) return false;

        Object decorations = patch.getEntityDecorations();
        if (!(decorations instanceof VisualDecorationAccess access) || !access.awake$overlayModifiers().isEmpty()
                || !access.awake$colorModifiers().isEmpty() || !access.awake$lightModifiers().isEmpty()
                || !access.awake$decorationOverlays().isEmpty()) return false;

        if (!DistantMobCompatibility.allows((ZombieRenderer) event.getRenderer(), (PHumanoidRenderer<?, ?, ?, ?, ?>) renderer,
                RenderBudget.frameFor(entity))) return false;
        RenderBudget.lightweightMobDraw();
        return true;
    }
}
