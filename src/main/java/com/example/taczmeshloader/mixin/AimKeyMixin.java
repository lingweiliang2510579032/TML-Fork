package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.AimCycle;
import com.tacz.guns.client.input.AimKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AimKey.class, remap = false)
public class AimKeyMixin {

    @Inject(method = "onAimPress()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$cycleZoomOnAimPress(CallbackInfoReturnable<Boolean> cir) {
        if (AimCycle.interceptAimPress()) {
            cir.setReturnValue(false);
        }
    }
}
