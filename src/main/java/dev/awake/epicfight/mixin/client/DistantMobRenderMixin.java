// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import dev.awake.epicfight.client.DistantMobRendering;
import net.minecraftforge.client.event.RenderLivingEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.client.events.engine.RenderEngine;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

@Mixin(value = RenderEngine.Events.class, remap = false)
abstract class DistantMobRenderMixin {
    @Shadow static RenderEngine renderEngine;

    @Redirect(method = "renderLivingEvent", require = 0, at = @At(value = "INVOKE", ordinal = 1,
            target = "Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;overrideRender()Z"))
    private static boolean awake$chooseBodyRenderer(LivingEntityPatch<?> patch, RenderLivingEvent.Pre<?, ?> event) {
        return patch.overrideRender() && !DistantMobRendering.useVanilla(renderEngine, event, patch);
    }
}
