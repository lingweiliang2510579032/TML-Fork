package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.NativeLatePass;
import com.example.taczmeshloader.render.FxParticles;
import net.minecraft.client.renderer.GameRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flush deferred native first-person passes right after renderLevel finishes hand rendering. */
@OnlyIn(Dist.CLIENT)
@Mixin(GameRenderer.class)
public class FxAfterHandRenderMixin {
    @Inject(
            method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V",
                    shift = At.Shift.AFTER
            ),
            require = 1
    )
    private void tml$drawFxAfterHand(net.minecraft.client.DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        NativeLatePass.present();
        FxParticles.renderAfterHand();
    }
}
