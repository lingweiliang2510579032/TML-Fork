package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeArrowAccess;
import com.example.taczmeshloader.bow.ChargeArrowData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.renderer.entity.EntityBulletRenderer;
import com.tacz.guns.entity.EntityKineticBullet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses TaCZ's elongated tracer cylinder for charge-weapon arrows unless the ammo spec
 * explicitly opts in via {@code enable_tracer: true}. Regular gun bullets are unaffected.
 */
@Mixin(value = EntityBulletRenderer.class, remap = false)
public abstract class ChargeTracerMixin {

    @Inject(method = "renderTracerAmmo", at = @At("HEAD"), cancellable = true)
    private void tml$suppressChargeArrowTracer(
            EntityKineticBullet bullet, float[] tracerColor, float partialTicks,
            PoseStack poseStack, int packedLight, CallbackInfo ci) {
        if (bullet != null && (Object) bullet instanceof ChargeArrowAccess acc) {
            ChargeArrowData data = acc.tml$getChargeArrowData();
            if (data != null && !data.enableTracer) {
                ci.cancel();
            }
        }
    }
}
