package com.example.taczmeshloader.client;

import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.animation.statemachine.GunAnimationStateContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Lightweight Principle-0 client compatibility helper providing {@code getDrawAnimation()}
 * and {@code getDrawDurationSeconds()} for TaCZ gunpacks whose state machines query
 * TML draw profiles (MC 1.21.1 NeoForge).
 */
@OnlyIn(Dist.CLIENT)
public final class DrawProfileCompat {

    private static final double DEFAULT_DRAW_FIRST_SEC = 3.0;
    private static final double DEFAULT_DRAW_SEC = 1.0;

    private static final Set<ItemStack> DRAWN_STACKS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private DrawProfileCompat() {}

    public static String resolveDrawAnimation(@Nullable GunAnimationStateContext ctx, @Nullable ItemStack currentGun) {
        if (ctx == null) {
            return "draw";
        }
        boolean hasDrawFirst = false;
        try {
            hasDrawFirst = ctx.hasAnimationPrototype("draw_first");
        } catch (Throwable ignored) {
        }
        if (!hasDrawFirst) {
            return "draw";
        }
        if (currentGun == null || currentGun.isEmpty() || IGun.getIGunOrNull(currentGun) == null) {
            return "draw";
        }
        synchronized (DRAWN_STACKS) {
            if (DRAWN_STACKS.add(currentGun)) {
                return "draw_first";
            }
        }
        return "draw";
    }

    public static double resolveDrawDurationSeconds(@Nullable String animation) {
        return "draw_first".equals(animation) ? DEFAULT_DRAW_FIRST_SEC : DEFAULT_DRAW_SEC;
    }

    public static boolean isManagedGun(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        IGun iGun = IGun.getIGunOrNull(stack);
        if (iGun == null) return false;
        ResourceLocation id = iGun.getGunId(stack);
        return id != null && !id.getPath().isEmpty() && !"empty".equals(id.getPath());
    }
}
