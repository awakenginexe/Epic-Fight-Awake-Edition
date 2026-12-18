// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.shader.compute.backend.program.Uniform;

/**
 * Skips a program uniform upload when the value equals the one this handle uploaded last. Handles are cached per
 * program by {@link ComputeUniformMixin} and dropped on relink, so a handle never outlives the values it uploaded.
 */
@Mixin(value = Uniform.class, remap = false)
abstract class ComputeUniformValueMixin {
    @Unique private boolean awake$vecSet, awake$intSet;
    @Unique private int awake$r, awake$g, awake$b, awake$a, awake$int;

    @Inject(method = "uploadVec4", at = @At("HEAD"), cancellable = true)
    private void awake$sameVec(float x, float y, float z, float w, CallbackInfo callback) {
        int r = Float.floatToRawIntBits(x), g = Float.floatToRawIntBits(y), b = Float.floatToRawIntBits(z), a = Float.floatToRawIntBits(w);
        if (awake$vecSet && r == awake$r && g == awake$g && b == awake$b && a == awake$a) {
            callback.cancel();
            return;
        }
        awake$vecSet = true;
        awake$r = r; awake$g = g; awake$b = b; awake$a = a;
    }

    @Inject(method = "uploadUnsignedInt", at = @At("HEAD"), cancellable = true)
    private void awake$sameInt(int value, CallbackInfo callback) {
        if (awake$intSet && value == awake$int) {
            callback.cancel();
            return;
        }
        awake$intSet = true;
        awake$int = value;
    }
}
