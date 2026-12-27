// SPDX-License-Identifier: GPL-3.0-or-later
package dev.awake.epicfight.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.awake.epicfight.client.ModelSnapshotPool;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import yesman.epicfight.api.client.model.rebake.ModelSnapshot;

import java.util.List;

@Mixin(value = ModelSnapshot.class, remap = false)
abstract class ModelSnapshotMixin implements ModelSnapshotPool.Access {
    @Shadow @Final private List<ModelPart> parts;
    @Shadow @Final private List<float[]> transforms;
    @Shadow @Final private List<boolean[]> flags;
    @Shadow private HumanoidModel<?> humanoid;

    @Unique private ModelSnapshotPool.Data awake$data;
    @Unique private boolean awake$inPool;

    @Override
    public ModelSnapshotPool.Data awake$data() {
        return awake$data;
    }

    @Override
    public void awake$setData(ModelSnapshotPool.Data data) {
        awake$data = data;
    }

    @Override
    public boolean awake$isInPool() {
        return awake$inPool;
    }

    @Override
    public void awake$setInPool(boolean inPool) {
        awake$inPool = inPool;
    }

    @Inject(method = "of", at = @At("HEAD"), cancellable = true)
    private static void awake$acquirePooled(Model model, CallbackInfoReturnable<ModelSnapshot> cir) {
        if (!RenderSystem.isOnRenderThread() || !ModelSnapshotPool.supported()) return;
        if (!(model instanceof HumanoidModel<?> humanoid)) {
            cir.setReturnValue(null);
            return;
        }
        ModelSnapshot pooled = ModelSnapshotPool.acquire();
        if (pooled == null) return;
        ModelSnapshotPool.Data data = ModelSnapshotPool.ensureData((ModelSnapshotPool.Access) (Object) pooled);
        if (!data.capture(humanoid)) {
            ModelSnapshotPool.release(pooled);
            cir.setReturnValue(null);
            return;
        }
        cir.setReturnValue(pooled);
    }

    @Inject(method = "of", at = @At("RETURN"))
    private static void awake$attachPoolData(Model model, CallbackInfoReturnable<ModelSnapshot> cir) {
        if (!RenderSystem.isOnRenderThread() || !ModelSnapshotPool.supported()) return;
        ModelSnapshot created = cir.getReturnValue();
        if (created != null) {
            ModelSnapshotPool.ensureData((ModelSnapshotPool.Access) (Object) created);
        }
    }

    @Inject(method = "restore", at = @At("HEAD"), cancellable = true)
    private void awake$restorePooled(CallbackInfo ci) {
        ModelSnapshotPool.Data data = awake$data;
        if (data == null || !data.isActive()) return;
        data.restore();
        if (RenderSystem.isOnRenderThread() && ModelSnapshotPool.supported()) {
            ModelSnapshotPool.release((ModelSnapshot) (Object) this);
        } else {
            data.clear();
        }
        ci.cancel();
    }

    @Inject(method = "restore", at = @At("RETURN"))
    private void awake$poolAfterInitialRestore(CallbackInfo ci) {
        if (awake$data != null && !awake$inPool && RenderSystem.isOnRenderThread() && ModelSnapshotPool.supported()) {
            parts.clear();
            transforms.clear();
            flags.clear();
            humanoid = null;
            ModelSnapshotPool.release((ModelSnapshot) (Object) this);
        }
    }
}
