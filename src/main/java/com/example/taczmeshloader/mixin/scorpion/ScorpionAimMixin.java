package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.gameplay.LocalPlayerAim;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = LocalPlayerAim.class, remap = false, priority = 1200)
public abstract class ScorpionAimMixin {
    @Shadow @Final private LocalPlayerDataHolder data;
    @Inject(method = {"aim", "tickAimingProgress"}, at = @At("HEAD"), cancellable = true)
    private void tml$noAds(CallbackInfo ci) {
        if (ScorpionClient.active()) {
            data.clientIsAiming = false; data.clientAimingProgress = 0; LocalPlayerDataHolder.oldAimingProgress = 0; ci.cancel();
        }
    }
}
