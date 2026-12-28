package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeWeaponAmmoHelper;
import com.tacz.guns.item.AmmoItem;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Displays a vanilla-style durability bar on recovered charge-weapon arrows carrying
 * {@link ChargeWeaponAmmoHelper#TAG_RECOVER_USED} NBT. Fresh arrows and regular TaCZ bullets
 * delegate directly to {@code super}.
 */
@Mixin(AmmoItem.class)
public abstract class ChargeAmmoItemMixin extends Item {

    protected ChargeAmmoItemMixin(Properties properties) {
        super(properties);
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        if (ChargeWeaponAmmoHelper.getRecoverUsed(stack) > 0
                && ChargeWeaponAmmoHelper.getRecoverMax(stack) > 0) {
            return true;
        }
        return super.isBarVisible(stack);
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        int used = ChargeWeaponAmmoHelper.getRecoverUsed(stack);
        int max = ChargeWeaponAmmoHelper.getRecoverMax(stack);
        if (used > 0 && max > 0) {
            float remain = Math.max(0.0f, Math.min(1.0f, (float) (max - used) / (float) max));
            return Math.max(2, Math.min(13, Math.round(13.0f * remain)));
        }
        return super.getBarWidth(stack);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        int used = ChargeWeaponAmmoHelper.getRecoverUsed(stack);
        int max = ChargeWeaponAmmoHelper.getRecoverMax(stack);
        if (used > 0 && max > 0) {
            float remain = Math.max(0.0f, Math.min(1.0f, (float) (max - used) / (float) max));
            return Mth.hsvToRgb(remain / 3.0f, 1.0f, 1.0f);
        }
        return super.getBarColor(stack);
    }
}
