package com.example.taczmeshloader.item;

import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.tacz.guns.api.item.IGun;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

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

    public static boolean isThrowable(@Nullable ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ModList.get() != null && ModList.get().isLoaded("lrtactical")
                && LrtBridge.isThrowable(stack);
    }

    @Nullable
    public static ResourceLocation throwableId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()
                || ModList.get() == null || !ModList.get().isLoaded("lrtactical")) {
            return null;
        }
        return LrtBridge.throwableId(stack);
    }

    /** Resolves weapon identity for Kill Icon slot (supports guns, melee, and LRTactical throwables). */
    @Nullable
    public static ResourceLocation killIconWeaponId(@Nullable ItemStack stack) {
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
        return canReachModePartner(targetWeaponId, cardWeaponId)
                || canReachModePartner(cardWeaponId, targetWeaponId);
    }

    private static boolean canReachModePartner(ResourceLocation start, ResourceLocation goal) {
        Set<ResourceLocation> visited = new HashSet<>();
        java.util.ArrayDeque<ResourceLocation> queue = new java.util.ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty() && visited.size() <= 16) {
            ResourceLocation cur = queue.poll();
            try {
                GunExtConfig cfg = GunExtConfig.ofGunId(cur);
                if (cfg != null) {
                    if (cfg.modeSwitch != null && cfg.modeSwitch.nextId != null) {
                        ResourceLocation n1 = cfg.modeSwitch.nextId;
                        if (goal.equals(n1)) return true;
                        if (visited.add(n1)) queue.add(n1);
                    }
                    if (cfg.pvePvpSwitch != null && cfg.pvePvpSwitch.nextId != null) {
                        ResourceLocation n2 = cfg.pvePvpSwitch.nextId;
                        if (goal.equals(n2)) return true;
                        if (visited.add(n2)) queue.add(n2);
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                    MeleeModeRegistry.ModeSwitchSpec spec = MeleeModeRegistry.get(cur);
                    if (spec != null && spec.nextId != null) {
                        if (goal.equals(spec.nextId)) return true;
                        if (visited.add(spec.nextId)) queue.add(spec.nextId);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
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

        @Nullable
        static ResourceLocation throwableId(ItemStack stack) {
            try {
                var thr = me.xjqsh.lrtactical.api.item.IThrowable.of(stack);
                if (thr == null) return null;
                ResourceLocation id = thr.getId(stack);
                return (id == null || me.xjqsh.lrtactical.api.item.IThrowable.EMPTY.equals(id) || id.getPath().isEmpty()) ? null : id;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static boolean isThrowable(ItemStack stack) {
            try {
                return me.xjqsh.lrtactical.api.item.IThrowable.of(stack) != null;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }
}
