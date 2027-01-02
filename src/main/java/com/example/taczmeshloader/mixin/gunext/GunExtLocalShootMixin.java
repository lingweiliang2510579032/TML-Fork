package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.client.GunExtClient;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.client.gameplay.LocalPlayerShoot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents client-side primary shoot animation/packet dispatch while a minigun is still spinning up.
 */
@Mixin(value = LocalPlayerShoot.class, remap = false)
public abstract class GunExtLocalShootMixin {

    @Inject(method = "shoot", at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$blockClientShootUntilSpunUp(CallbackInfoReturnable<ShootResult> cir) {
        if (GunExtClient.shouldBlockShoot()) {
            GunExtClient.onHoldThrowShootAttempt();
            cir.setReturnValue(ShootResult.COOL_DOWN);
        }
    }
}
