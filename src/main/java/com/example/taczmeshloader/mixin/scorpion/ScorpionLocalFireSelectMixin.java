package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionNetwork;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.gameplay.LocalPlayerFireSelect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = LocalPlayerFireSelect.class, remap = false)
public abstract class ScorpionLocalFireSelectMixin {
    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$mode(CallbackInfo ci) {
        if (ScorpionClient.active()) { ScorpionClient.request(ScorpionNetwork.Action.MODE); ci.cancel(); }
    }
}
