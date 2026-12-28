package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtServer;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.entity.shooter.LivingEntityShoot;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

/**
 * Enforces minigun spinup readiness on the server before shots are permitted.
 */
@Mixin(value = LivingEntityShoot.class, remap = false)
public abstract class GunExtShootServerMixin {

    @Shadow @Final private LivingEntity shooter;
    @Shadow @Final private ShooterDataHolder data;

    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$gateSpinupShoot(Supplier<Float> pitch, Supplier<Float> yaw, long timestamp,
                                     float spreadMult, boolean needCheckAmmo,
                                     CallbackInfoReturnable<ShootResult> cir) {
        if (shooter == null || data == null || data.currentGunItem == null) return;
        ItemStack stack = data.currentGunItem.get();
        if (!GunExtServer.isSpunUp(shooter, stack)) {
            cir.setReturnValue(ShootResult.COOL_DOWN);
        }
    }
}
