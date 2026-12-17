package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeWeaponConfig;
import com.tacz.guns.entity.shooter.LivingEntityFireSelect;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LivingEntityFireSelect.class, remap = false)
public abstract class ChargeServerFireSelectMixin {
    @Shadow @Final private LivingEntity shooter;

    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$blockDefaultFireSelect(CallbackInfo ci) {
        if (shooter != null && ChargeWeaponConfig.of(shooter.getMainHandItem()) != null) {
            ci.cancel();
        }
    }
}
