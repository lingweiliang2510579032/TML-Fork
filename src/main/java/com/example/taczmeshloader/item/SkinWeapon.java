package com.example.taczmeshloader.item;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.tacz.guns.api.item.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

/** Shared identity check for skin/cosmetic cards; no client resource access on the server. */
public final class SkinWeapon {
    private SkinWeapon() {}

    @Nullable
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

    public static boolean isThrowable(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ModList.get() != null && ModList.get().isLoaded("lrtactical")
                && LrtBridge.isThrowable(stack);
    }

    @Nullable
    public static ResourceLocation throwableId(ItemStack stack) {
        if (stack == null || stack.isEmpty()
                || ModList.get() == null || !ModList.get().isLoaded("lrtactical")) {
            return null;
        }
        return LrtBridge.throwableId(stack);
    }

    /** Resolves weapon identity for Kill Icon slot (supports guns, melee, and LRTactical throwables). */
    @Nullable
    public static ResourceLocation killIconWeaponId(ItemStack stack) {
        ResourceLocation primary = id(stack);
        return primary != null ? primary : throwableId(stack);
    }

    /**
     * Checks whether a skin card targeting {@code cardWeaponId} applies to {@code targetStack},
     * walking data-driven {@code tml_mode_switch} partners cleanly without cycles.
     */
    public static boolean matchesWeaponOrModePartner(
            @Nullable ResourceLocation cardWeaponId,
            @Nullable ItemStack targetStack
    ) {
        if (cardWeaponId == null || targetStack == null || targetStack.isEmpty()) return false;
        return matchesWeaponOrModePartner(cardWeaponId, id(targetStack));
    }

    public static boolean matchesWeaponOrModePartner(
            @Nullable ResourceLocation cardWeaponId,
            @Nullable ResourceLocation targetWeaponId
    ) {
        if (cardWeaponId == null || targetWeaponId == null) return false;
        if (cardWeaponId.equals(targetWeaponId)) return true;

        Set<ResourceLocation> visited = new HashSet<>();
        ResourceLocation cur = targetWeaponId;
        for (int hop = 0; hop < 8 && cur != null && visited.add(cur); hop++) {
            ResourceLocation next = resolveNextModePartner(cur);
            if (next == null) break;
            if (cardWeaponId.equals(next)) return true;
            cur = next;
        }

        visited.clear();
        cur = cardWeaponId;
        for (int hop = 0; hop < 8 && cur != null && visited.add(cur); hop++) {
            ResourceLocation next = resolveNextModePartner(cur);
            if (next == null) break;
            if (targetWeaponId.equals(next)) return true;
            cur = next;
        }
        return false;
    }

    @Nullable
    private static ResourceLocation resolveNextModePartner(ResourceLocation id) {
        try {
            GunExtConfig cfg = GunExtConfig.ofGunId(id);
            if (cfg != null && cfg.modeSwitch != null && cfg.modeSwitch.nextId != null) {
                return cfg.modeSwitch.nextId;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                MeleeModeRegistry.ModeSwitchSpec spec = MeleeModeRegistry.get(id);
                if (spec != null && spec.nextId != null) {
                    return spec.nextId;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static final class LrtBridge {
        static ResourceLocation meleeId(ItemStack stack) {
            var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
            return melee != null ? melee.getId(stack) : null;
        }

        static boolean isMelee(ItemStack stack) {
            return me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack) != null;
        }

        static ResourceLocation throwableId(ItemStack stack) {
            var thr = me.xjqsh.lrtactical.api.item.IThrowable.of(stack);
            return thr != null ? thr.getId(stack) : null;
        }

        static boolean isThrowable(ItemStack stack) {
            return me.xjqsh.lrtactical.api.item.IThrowable.of(stack) != null;
        }
    }
}
