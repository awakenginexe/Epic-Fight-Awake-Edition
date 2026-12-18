// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client.tick;

import dev.awake.epicfight.client.tick.ApoliClientFastPath;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Fast-returns {@code baseValue} from {@code IPowerContainer.modify(...)} on the client render thread ONLY when
 * the entity has 0 powers of {@code powerType}, 0 {@code ATTRIBUTE_MODIFY_TRANSFER} powers, and live
 * {@code ModifyValueEvent} listener count on {@code MinecraftForge.EVENT_BUS} is 0.
 */
@Pseudo
@Mixin(targets = "io.github.edwinmindcraft.apoli.api.component.IPowerContainer", remap = false)
interface ApoliPowerModifyMixin {
    @Inject(method = "modify(Lnet/minecraft/world/entity/Entity;Lio/github/edwinmindcraft/apoli/api/power/factory/PowerFactory;DLjava/util/function/Predicate;Ljava/util/function/Consumer;)D",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$fastModifyFiltered(Entity entity, @Coerce Object powerType, double baseValue,
                                                 Predicate<?> filter, Consumer<?> consumer,
                                                 CallbackInfoReturnable<Double> ci) {
        if (ApoliClientFastPath.canSkipModify(entity, powerType, null)) {
            ci.setReturnValue(baseValue);
        }
    }

    @Inject(method = "modify(Lnet/minecraft/world/entity/Entity;Lio/github/edwinmindcraft/apoli/api/power/factory/PowerFactory;Ljava/lang/Iterable;DLjava/util/function/Consumer;)D",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void awake$fastModifyIterable(Entity entity, @Coerce Object powerType, Iterable<?> powers,
                                                 double baseValue, Consumer<?> consumer,
                                                 CallbackInfoReturnable<Double> ci) {
        if (ApoliClientFastPath.canSkipModify(entity, powerType, powers)) {
            ci.setReturnValue(baseValue);
        }
    }
}
