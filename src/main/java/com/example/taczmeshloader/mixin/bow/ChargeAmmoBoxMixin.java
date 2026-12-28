package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeWeaponAmmoHelper;
import com.tacz.guns.item.AmmoBoxItem;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents worn recovered charge-weapon arrows (carrying {@link ChargeWeaponAmmoHelper#TAG_RECOVER_USED})
 * from being inserted into TaCZ {@link AmmoBoxItem} containers, which track integer counts only and
 * would otherwise strip durability metadata.
 */
@Mixin(AmmoBoxItem.class)
public abstract class ChargeAmmoBoxMixin {

    @Inject(method = "overrideStackedOnOther", at = @At("HEAD"), cancellable = true)
    private void tml$blockWornAmmoInsertToSlot(ItemStack ammoBox, Slot slot, ClickAction action,
                                               Player player, CallbackInfoReturnable<Boolean> cir) {
        if (slot != null && ChargeWeaponAmmoHelper.getRecoverUsed(slot.getItem()) > 0) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "overrideOtherStackedOnMe", at = @At("HEAD"), cancellable = true)
    private void tml$blockWornAmmoInsertCarried(ItemStack ammoBox, ItemStack carried, Slot slot,
                                                ClickAction action, Player player, SlotAccess access,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (ChargeWeaponAmmoHelper.getRecoverUsed(carried) > 0) {
            cir.setReturnValue(false);
        }
    }
}
