package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.input.ShootKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = ShootKey.class, remap = false)
public abstract class ScorpionShootKeyMixin {
    @Inject(method = "autoShoot", at = @At("HEAD"), cancellable = true)
    private static void tml$dualInput(CallbackInfo ci) { if (ScorpionClient.active()) ci.cancel(); }
}
