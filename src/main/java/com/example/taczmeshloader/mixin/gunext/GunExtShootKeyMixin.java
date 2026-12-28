package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.client.GunExtClient;
import com.tacz.guns.client.input.ShootKey;
import net.minecraftforge.event.TickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents primary auto-fire from sending shots while a {@code tml_minigun_spinup} barrel is still spinning up.
 */
@Mixin(value = ShootKey.class, remap = false)
public abstract class GunExtShootKeyMixin {

    @Inject(method = "autoShoot", at = @At("HEAD"), cancellable = true)
    private static void tml$blockAutoShootUntilSpunUp(TickEvent.ClientTickEvent event, CallbackInfo ci) {
        if (event.phase != TickEvent.Phase.END) return;
        if (GunExtClient.shouldBlockShoot()) {
            ci.cancel();
        }
    }
}
