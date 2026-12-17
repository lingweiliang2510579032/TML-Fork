package com.example.taczmeshloader.item;

import com.tacz.guns.api.item.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;

/**
 * Shared identity helper for skin and kill-icon cards; avoids linking client or optional mod
 * classes on the server.
 */
public final class SkinWeapon {

    private SkinWeapon() {}

    @Nullable
    public static ResourceLocation id(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            ResourceLocation gid = gun.getGunId(stack);
            return (gid == null || gid.getPath().isEmpty() || "empty".equals(gid.getPath())) ? null : gid;
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            return LrtBridge.meleeId(stack);
        }
        return null;
    }

    public static boolean isMelee(@Nullable ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ModList.get() != null && ModList.get().isLoaded("lrtactical")
                && LrtBridge.isMelee(stack);
    }

    private static final class LrtBridge {
        @Nullable
        static ResourceLocation meleeId(ItemStack stack) {
            try {
                var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                return melee != null ? melee.getId(stack) : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static boolean isMelee(ItemStack stack) {
            try {
                return me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack) != null;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }
}
