package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Blocks melee attack execution on gravity-grabbed or thrown mobs while keeping their animations alive.
 */
@Mixin(Mob.class)
public abstract class GunExtGrabbedMobMixin {

    @Inject(method = "doHurtTarget", at = @At("HEAD"), cancellable = true)
    private void tml$blockGrabbedMobAttack(Entity target, CallbackInfoReturnable<Boolean> cir) {
        Mob self = (Mob) (Object) this;
        if (!self.level().isClientSide() && GunExtServer.isEntityGrabbedOrThrown(self)) {
            cir.setReturnValue(false);
        }
    }
}
