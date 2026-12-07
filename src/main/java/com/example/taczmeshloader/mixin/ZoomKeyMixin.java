package com.example.taczmeshloader.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = com.tacz.guns.client.input.ZoomKey.class, remap = false)
public class ZoomKeyMixin {

    @SuppressWarnings("target")
    @Inject(method = "doZoomLogic()V", at = @At("TAIL"), require = 0)
    private static void tml$countZoomChangeLegacy(CallbackInfo ci) {
        com.example.taczmeshloader.client.AimCycle.onZoomChanged();
    }

    @Inject(method = "onZoomPress()Z", at = @At("TAIL"), require = 0)
    private static void tml$countZoomChange(CallbackInfoReturnable<Boolean> cir) {
        com.example.taczmeshloader.client.AimCycle.onZoomChanged();
    }
}
