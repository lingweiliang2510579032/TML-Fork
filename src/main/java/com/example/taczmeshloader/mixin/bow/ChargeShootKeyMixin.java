package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.input.ShootKey;
import net.minecraftforge.event.TickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShootKey.class, remap = false)
public abstract class ChargeShootKeyMixin {
    @Inject(method = "autoShoot", at = @At("HEAD"), cancellable = true)
    private static void tml$chargeAutoShoot(TickEvent.ClientTickEvent event, CallbackInfo ci) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (ChargeWeaponClient.handleClientTick()) {
            ci.cancel();
        }
    }
}
