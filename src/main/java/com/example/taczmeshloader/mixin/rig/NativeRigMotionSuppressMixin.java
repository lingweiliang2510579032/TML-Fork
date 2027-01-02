package com.example.taczmeshloader.mixin.rig;

import com.example.taczmeshloader.engine.rig.ViewModelCameraController;
import com.tacz.guns.client.event.FirstPersonRenderGunEvent;
import com.tacz.guns.client.model.BedrockGunModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Opt-in suppression of TaCZ's procedural first-person weapon movements (shoot sway and jumping
 * sway) for weapons declaring {@code extras.native_rig.disable_default_bob = true}.
 * Zero overhead and zero behavioral change for all legacy packs.
 */
@Mixin(value = FirstPersonRenderGunEvent.class, remap = false)
public class NativeRigMotionSuppressMixin {

    @Inject(
            method = "applyGunMovements(Lcom/tacz/guns/client/model/BedrockGunModel;FF)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tml$suppressDefaultBobForNativeRig(
            BedrockGunModel model, float aimingProgress, float partialTicks, CallbackInfo ci) {
        if (ViewModelCameraController.shouldDisableDefaultBob()) {
            ci.cancel();
        }
    }
}
