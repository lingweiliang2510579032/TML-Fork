package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.compat.TaczClockCompat;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.tacz.guns.entity.shooter.LivingEntityAim;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = LivingEntityAim.class, remap = false)
public abstract class ScorpionServerAimMixin {
    @Shadow @Final private LivingEntity shooter;
    @Shadow @Final private ShooterDataHolder data;
    @Inject(method = {"aim", "tickAimingProgress"}, at = @At("HEAD"), cancellable = true)
    private void tml$noAds(CallbackInfo ci) {
        if (ScorpionItems.isScorpion(shooter.getMainHandItem())) {
            data.isAiming = false; data.aimingProgress = 0; data.aimingTimestamp = TaczClockCompat.nowMillis(); ci.cancel();
        }
    }
}
