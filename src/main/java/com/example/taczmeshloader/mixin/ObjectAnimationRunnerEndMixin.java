package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.FxAnimationEndReason;
import com.tacz.guns.api.client.animation.ObjectAnimationRunner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ObjectAnimationRunner.class, remap = false)
public abstract class ObjectAnimationRunnerEndMixin implements FxAnimationEndReason.State {
    @Unique private boolean tml$naturalEndPending;
    @Unique private int tml$endReason;

    @Inject(method = "updateProgress(J)V", at = {
            @At(value = "INVOKE", target = "Lcom/tacz/guns/api/client/animation/ObjectAnimationRunner;stop()V"),
            @At(value = "INVOKE", target = "Lcom/tacz/guns/api/client/animation/ObjectAnimationRunner;hold()V")
    }, require = 2)
    private void tml$beforeNaturalEnd(long deltaNs, CallbackInfo ci) {
        ObjectAnimationRunner runner = (ObjectAnimationRunner)(Object)this;
        tml$naturalEndPending = runner.isRunning() || tml$endReason == FxAnimationEndReason.NATURAL;
    }

    @Inject(method = {"stop()V", "hold()V"}, at = @At("TAIL"), require = 2)
    private void tml$recordEnd(CallbackInfo ci) {
        tml$endReason = tml$naturalEndPending ? FxAnimationEndReason.NATURAL : FxAnimationEndReason.CANCELLED;
        tml$naturalEndPending = false;
    }

    @Inject(method = "reset()V", at = @At("HEAD"), require = 1)
    private void tml$resetEnd(CallbackInfo ci) {
        tml$naturalEndPending = false;
        tml$endReason = FxAnimationEndReason.NONE;
    }

    @Inject(method = "run()V", at = @At("HEAD"), require = 1)
    private void tml$restartEnd(CallbackInfo ci) {
        tml$naturalEndPending = false;
        tml$endReason = FxAnimationEndReason.NONE;
    }

    @Override public int tml$animationEndReason() { return tml$endReason; }
}


