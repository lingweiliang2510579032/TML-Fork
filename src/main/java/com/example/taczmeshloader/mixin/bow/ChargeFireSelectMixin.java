package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.gameplay.LocalPlayerFireSelect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LocalPlayerFireSelect.class, remap = false)
public abstract class ChargeFireSelectMixin {
    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$chargeSwitchAmmo(CallbackInfo ci) {
        if (ChargeWeaponClient.isActive()) {
            ChargeWeaponClient.requestSwitchAmmo();
            ci.cancel();
        }
    }
}
