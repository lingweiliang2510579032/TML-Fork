package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.render.FxParticles;
import com.example.taczmeshloader.render.dissolve.MeshDissolveLateQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Presents deferred dissolve passes after Iris composite passes and before hand particles. */
@Mixin(value = FxParticles.class, remap = false)
public class AfterHandDissolveMixin {

    @Inject(method = "renderAfterHand()V", at = @At("HEAD"), remap = false)
    private static void tml$presentDissolveAfterHand(CallbackInfo ci) {
        MeshDissolveLateQueue.present();
    }
}
