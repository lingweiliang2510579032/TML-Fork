package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.tacz.guns.client.event.RenderCrosshairEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses TaCZ's default gun crosshair while holding a charge weapon that enables custom
 * crosshair bars ({@code hud_crosshair_bars: true}), preserving TaCZ's hit-marker rendering.
 */
@Mixin(value = RenderCrosshairEvent.class, remap = false)
public abstract class ChargeCrosshairMixin {
    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private static void tml$suppressDefaultCrosshairForChargeWeapon(CallbackInfo ci) {
        if (ChargeWeaponClient.hasCustomCrosshair()) {
            ci.cancel();
        }
    }
}
