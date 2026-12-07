package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.animation.statemachine.GunAnimationStateContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = GunAnimationStateContext.class, remap = false)
public abstract class ChargeAnimContextMixin {
    @Inject(method = "getChargeProgress", at = @At("HEAD"), cancellable = true)
    private void tml$chargeProgress(CallbackInfoReturnable<Float> cir) {
        if (ChargeWeaponClient.isActive()) {
            cir.setReturnValue(ChargeWeaponClient.getChargeProgress());
        }
    }
}
