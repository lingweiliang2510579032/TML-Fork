package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.input.ReloadKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = ReloadKey.class, remap = false)
public abstract class ScorpionAutoReloadMixin {
    @Inject(method = "autoReload", at = @At("HEAD"), cancellable = true)
    private static void tml$manualReload(CallbackInfo ci) { if (ScorpionClient.active()) ci.cancel(); }
}
