package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents grabbed entities and nearby actors from pushing each other away during rapid camera movement.
 */
@Mixin(LivingEntity.class)
public abstract class GunExtGrabbedPushMixin {

    @Inject(method = "doPush", at = @At("HEAD"), cancellable = true)
    private void tml$preventGrabbedPush(Entity other, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (GunExtServer.isEntityGrabbed(self) || GunExtServer.isEntityGrabbed(other)) {
            ci.cancel();
        }
    }
}
