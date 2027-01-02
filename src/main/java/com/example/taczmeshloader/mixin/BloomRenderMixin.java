package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.OculusStateGuard;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Post-process bloom injection around GameRenderer#render for MC 1.21.1 NeoForge. */
@OnlyIn(Dist.CLIENT)
@Mixin(GameRenderer.class)
public class BloomRenderMixin {
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"), require = 0)
    private void tml$beginBloomFrame(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        OculusStateGuard.checkPipelineTransition();
        BloomPostProcessor.beginFrame();
    }

    @Inject(
            method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;bindWrite(Z)V",
                    shift = At.Shift.BEFORE
            ),
            require = 0
    )
    private void tml$bloomBeforePresent(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        try {
            BloomPostProcessor.render(deltaTracker.getGameTimeDeltaPartialTick(false));
        } catch (Throwable ignored) {
        } finally {
            OculusStateGuard.beforePresent();
        }
    }
}
