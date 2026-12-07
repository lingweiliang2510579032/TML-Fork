package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionNetwork;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.gameplay.LocalPlayerReload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = LocalPlayerReload.class, remap = false)
public abstract class ScorpionLocalReloadMixin {
    @Inject(method = "reload", at = @At("HEAD"), cancellable = true)
    private void tml$reload(CallbackInfo ci) {
        if (ScorpionClient.active()) { ScorpionClient.request(ScorpionNetwork.Action.RELOAD); ci.cancel(); }
    }
    @Inject(method = "cancelReload()V", at = @At("HEAD"), cancellable = true)
    private void tml$cancel(CallbackInfo ci) {
        if (ScorpionClient.active()) { ScorpionClient.request(ScorpionNetwork.Action.CANCEL); ci.cancel(); }
    }
}
