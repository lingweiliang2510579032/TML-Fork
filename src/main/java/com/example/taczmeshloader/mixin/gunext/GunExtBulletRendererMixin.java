package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtBulletAccess;
import com.example.taczmeshloader.gunext.GunExtBulletData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.renderer.entity.EntityBulletRenderer;
import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses default TaCZ bullet/tracer geometry for GunExt special projectiles
 * (energy orbs, bounce grenades, homing missiles, ricochet crescent waves) rendered via {@code GunExtWorldVfxRenderer}.
 */
@Mixin(value = EntityBulletRenderer.class, remap = false)
public abstract class GunExtBulletRendererMixin {

    @Inject(method = "render(Lcom/tacz/guns/entity/EntityKineticBullet;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"), cancellable = true)
    private void tml$skipDefaultModelForSpecialBullet(EntityKineticBullet bullet, float entityYaw, float partialTicks,
                                                      PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                                                      CallbackInfo ci) {
        if ((Object) bullet instanceof GunExtBulletAccess access) {
            GunExtBulletData data = access.tml$getGunExtBulletData();
            if (data != null && data.mode != GunExtBulletData.Mode.NONE) {
                ci.cancel();
            }
        }
    }
}
