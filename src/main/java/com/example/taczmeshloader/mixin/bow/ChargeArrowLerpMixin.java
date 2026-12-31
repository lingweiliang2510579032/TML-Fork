package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeArrowAccess;
import com.example.taczmeshloader.bow.ChargeArrowData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents client entity interpolation ({@code lerpTo}) from pulling embedded charge-weapon
 * arrows away from their pinned impact transform or introducing ghost trails.
 * Targets {@link Entity} because {@code EntityKineticBullet} inherits {@code lerpTo}.
 */
@Mixin(Entity.class)
public abstract class ChargeArrowLerpMixin {

    @Inject(method = "lerpTo", at = @At("HEAD"), cancellable = true)
    private void tml$pinStuckArrowOnLerp(
            double x, double y, double z, float yRot, float xRot,
            int lerpSteps, boolean teleport, CallbackInfo ci) {
        if (!((Object) this instanceof ChargeArrowAccess acc)) {
            return;
        }
        ChargeArrowData data = acc.tml$getChargeArrowData();
        if (data == null || !data.stuck) {
            return;
        }
        Entity self = (Entity) (Object) this;
        self.setPos(data.stuckX, data.stuckY, data.stuckZ);
        self.setYRot(data.stuckYRot);
        self.setXRot(data.stuckXRot);
        self.setOldPosAndRot();
        self.setDeltaMovement(Vec3.ZERO);
        if ((Object) self instanceof ChargeBulletAccessor bulletAcc) {
            bulletAcc.tml$setIsTracerAmmo(false);
        }
        ci.cancel();
    }
}
