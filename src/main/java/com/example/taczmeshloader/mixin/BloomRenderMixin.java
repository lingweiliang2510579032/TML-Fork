package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.OculusStateGuard;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Post-process bloom injection around GameRenderer#render. */
@OnlyIn(Dist.CLIENT)
@Mixin(GameRenderer.class)
public class BloomRenderMixin {
    @Inject(method = "render(FJZ)V", at = @At("HEAD"), require = 0)
    private void tml$beginBloomFrame(float partialTick, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        OculusStateGuard.checkPipelineTransition();
        BloomPostProcessor.beginFrame();
    }

    @Inject(
            method = "render(FJZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;bindWrite(Z)V",
                    shift = At.Shift.BEFORE
            ),
            require = 0
    )
    private void tml$bloomBeforePresent(float partialTick, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        try {
            BloomPostProcessor.render(partialTick);
        } catch (Throwable ignored) {
        } finally {
            OculusStateGuard.beforePresent();
        }
    }
}
