package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.AimCycle;
import com.tacz.guns.client.input.ZoomKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ZoomKey.class, remap = false)
public class ZoomKeyMixin {

    @Inject(method = "onZoomPress()Z", at = @At("TAIL"), require = 0)
    private static void tml$countZoomChange(CallbackInfoReturnable<Boolean> cir) {
        AimCycle.onZoomChanged();
    }
}
