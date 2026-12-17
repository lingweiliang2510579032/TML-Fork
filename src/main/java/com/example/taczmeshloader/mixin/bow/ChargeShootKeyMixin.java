package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.input.ShootKey;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShootKey.class, remap = false)
public abstract class ChargeShootKeyMixin {
    @Inject(method = "autoShoot", at = @At("HEAD"), cancellable = true)
    private static void tml$chargeAutoShoot(ClientTickEvent.Post event, CallbackInfo ci) {
        if (ChargeWeaponClient.handleClientTick()) {
            ci.cancel();
        }
    }
}
