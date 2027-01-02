package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.NativeLatePass;
import com.example.taczmeshloader.render.FxParticles;
import com.example.taczmeshloader.render.GunSurfacePass;
import com.example.taczmeshloader.render.MeleeSurfaceRenderer;
import com.example.taczmeshloader.render.MeleeTranslucentHandPass;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flush deferred VFX and surface passes right after renderLevel finishes hand rendering. */
@OnlyIn(Dist.CLIENT)
@Mixin(GameRenderer.class)
public class FxAfterHandRenderMixin {
    @Inject(
            method = "render(FJZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V",
                    shift = At.Shift.AFTER
            ),
            require = 1
    )
    private void tml$drawFxAfterHand(float partialTick, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        MeleeSurfaceRenderer.present();
        GunSurfacePass.presentOpaque();
        MeleeTranslucentHandPass.present();
        NativeLatePass.present();
        com.example.taczmeshloader.gunext.client.GunExtWorldVfxRenderer.renderAfterHand();
        FxParticles.renderAfterHand();
        GunSurfacePass.present();
    }
}
