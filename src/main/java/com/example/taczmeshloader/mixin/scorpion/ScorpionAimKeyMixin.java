package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.tacz.guns.client.input.AimKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = AimKey.class, remap = false, priority = 1200)
public abstract class ScorpionAimKeyMixin {
    @SuppressWarnings("target")
    @Inject(method = "onAimPress(Lnet/minecraftforge/client/event/InputEvent$MouseButton$Post;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$rightTriggerLegacy(CallbackInfo ci) { if (ScorpionClient.active()) ci.cancel(); }

    @Inject(method = "onAimPress()Z",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$rightTrigger(CallbackInfoReturnable<Boolean> cir) {
        if (ScorpionClient.active()) cir.setReturnValue(false);
    }

    @Inject(method = "onAimControllerPress(Z)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tml$controllerNoAds(CallbackInfoReturnable<Boolean> cir) {
        if (ScorpionClient.active()) cir.setReturnValue(false);
    }
}
