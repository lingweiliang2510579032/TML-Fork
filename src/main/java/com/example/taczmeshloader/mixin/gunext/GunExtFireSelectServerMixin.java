package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.tacz.guns.entity.shooter.LivingEntityFireSelect;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents default TaCZ fire-mode cycling when the held gun uses {@code tml_mode_switch}.
 */
@Mixin(value = LivingEntityFireSelect.class, remap = false)
public abstract class GunExtFireSelectServerMixin {

    @Shadow @Final private LivingEntity shooter;

    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$suppressDefaultFireSelect(CallbackInfo ci) {
        if (shooter == null) return;
        GunExtConfig cfg = GunExtConfig.of(shooter.getMainHandItem());
        if (cfg != null && cfg.modeSwitch != null) {
            ci.cancel();
        }
    }
}
