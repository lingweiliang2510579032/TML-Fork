package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Disables manual magazine reloads on self-recharging {@code tml_auto_recharge} weapons.
 */
@Mixin(value = AbstractGunItem.class, remap = false)
public abstract class GunExtReloadServerMixin {

    @Inject(method = "canReload", at = @At("HEAD"), cancellable = true)
    private void tml$blockManualReloadWhenAutoRecharged(LivingEntity shooter, ItemStack stack,
                                                        CallbackInfoReturnable<Boolean> cir) {
        GunExtConfig cfg = GunExtConfig.of(stack);
        if (cfg != null && cfg.autoRecharge != null && cfg.autoRecharge.disableManualReload) {
            cir.setReturnValue(false);
        }
    }
}
