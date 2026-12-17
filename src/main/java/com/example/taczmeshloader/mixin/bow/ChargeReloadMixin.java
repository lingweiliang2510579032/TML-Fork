package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.gameplay.LocalPlayerReload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LocalPlayerReload.class, remap = false)
public abstract class ChargeReloadMixin {
    @Inject(method = "reload", at = @At("HEAD"), cancellable = true)
    private void tml$chargeCancelOrSuppressReload(CallbackInfo ci) {
        if (ChargeWeaponClient.handleReloadKey()) {
            ci.cancel();
        }
    }
}
