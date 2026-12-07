package com.example.taczmeshloader.item;

import com.tacz.guns.api.item.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

/** Shared identity check for skin cards; no client resource access on the server. */
public final class SkinWeapon {
    private SkinWeapon() {}
    public static ResourceLocation id(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) return gun.getGunId(stack);
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            return LrtBridge.meleeId(stack);
        }
        return null;
    }
    public static boolean isMelee(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ModList.get() != null && ModList.get().isLoaded("lrtactical")
                && LrtBridge.isMelee(stack);
    }

    private static final class LrtBridge {
        static ResourceLocation meleeId(ItemStack stack) {
            var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
            return melee != null ? melee.getId(stack) : null;
        }

        static boolean isMelee(ItemStack stack) {
            return me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack) != null;
        }
    }
}
