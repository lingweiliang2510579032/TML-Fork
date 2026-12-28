package com.example.taczmeshloader.util;

import com.tacz.guns.api.item.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;

/**
 * Helper resolving a weapon ID from TaCZ guns (and optionally LR Tactical melee weapons).
 */
public final class WeaponIdHelper {

    private WeaponIdHelper() {}

    @Nullable
    public static ResourceLocation weaponId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            ResourceLocation id = gun.getGunId(stack);
            return (id == null || id.getPath().isEmpty() || "empty".equals(id.getPath())) ? null : id;
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            return LrHelper.meleeId(stack);
        }
        return null;
    }

    @Nullable
    public static ResourceLocation displayId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            ResourceLocation disp = gun.getGunDisplayId(stack);
            return (disp == null || disp.getPath().isEmpty() || "empty".equals(disp.getPath())) ? null : disp;
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            ResourceLocation lrDisp = LrHelper.meleeDisplayId(stack);
            return lrDisp != null ? lrDisp : LrHelper.throwableDisplayId(stack);
        }
        return null;
    }

    private static final class LrHelper {
        @Nullable
        static ResourceLocation meleeId(ItemStack stack) {
            try {
                me.xjqsh.lrtactical.api.item.IMeleeWeapon mw = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                return mw != null ? mw.getId(stack) : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Nullable
        static ResourceLocation meleeDisplayId(ItemStack stack) {
            try {
                me.xjqsh.lrtactical.api.item.IMeleeWeapon mw = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                return mw != null ? mw.getDisplayId(stack) : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Nullable
        static ResourceLocation throwableDisplayId(ItemStack stack) {
            try {
                me.xjqsh.lrtactical.api.item.IThrowable thr = me.xjqsh.lrtactical.api.item.IThrowable.of(stack);
                if (thr == null) return null;
                ResourceLocation disp = thr.getDisplayId(stack);
                if (disp != null && !me.xjqsh.lrtactical.api.item.IThrowable.EMPTY.equals(disp) && !disp.getPath().isEmpty()) {
                    return disp;
                }
                ResourceLocation id = thr.getId(stack);
                return (id == null || me.xjqsh.lrtactical.api.item.IThrowable.EMPTY.equals(id) || id.getPath().isEmpty()) ? null : id;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
