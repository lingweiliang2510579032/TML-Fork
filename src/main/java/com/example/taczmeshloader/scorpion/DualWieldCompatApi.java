package com.example.taczmeshloader.scorpion;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Public zero-reflection extension API for third-party mods interacting with dual-control weapons.
 * Registered providers are invoked only when the gun explicitly enables the matching flag under
 * {@code script_param.tml_dual_control.external_ammo_hooks} (all flags default to {@code false}).
 */
public final class DualWieldCompatApi {
    @FunctionalInterface
    public interface RpmScaleProvider {
        /**
         * Returns an RPM multiplier: {@code > 1.0} increases fire rate (shorter shot interval),
         * {@code < 1.0} decreases fire rate. Non-finite or non-positive values are ignored.
         */
        double getRpmMultiplier(LivingEntity shooter, ItemStack stack, ScorpionState.Mode mode);
    }

    @FunctionalInterface
    public interface ReloadTimeScaleProvider {
        /**
         * Returns a reload duration multiplier: {@code < 1.0} shortens reload (faster),
         * {@code > 1.0} lengthens reload (slower). Non-finite or non-positive values are ignored.
         */
        double getReloadTimeScale(LivingEntity shooter, ItemStack stack, ScorpionState.Mode mode, ScorpionState.Target target);
    }

    private static final CopyOnWriteArrayList<RpmScaleProvider> RPM_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<ReloadTimeScaleProvider> RELOAD_PROVIDERS = new CopyOnWriteArrayList<>();

    private DualWieldCompatApi() {}

    public static void registerRpmScaleProvider(RpmScaleProvider provider) {
        Objects.requireNonNull(provider, "provider");
        RPM_PROVIDERS.addIfAbsent(provider);
    }

    public static boolean unregisterRpmScaleProvider(RpmScaleProvider provider) {
        return provider != null && RPM_PROVIDERS.remove(provider);
    }

    public static void registerReloadTimeScaleProvider(ReloadTimeScaleProvider provider) {
        Objects.requireNonNull(provider, "provider");
        RELOAD_PROVIDERS.addIfAbsent(provider);
    }

    public static boolean unregisterReloadTimeScaleProvider(ReloadTimeScaleProvider provider) {
        return provider != null && RELOAD_PROVIDERS.remove(provider);
    }

    public static double evaluateRpmMultiplier(LivingEntity shooter, ItemStack stack, ScorpionState.Mode mode) {
        double product = 1.0;
        for (RpmScaleProvider provider : RPM_PROVIDERS) {
            try {
                double value = provider.getRpmMultiplier(shooter, stack, mode);
                if (Double.isFinite(value) && value > 0.0) {
                    product *= value;
                }
            } catch (Throwable ignored) {
                // Third-party provider failures must never break or poison a weapon session.
            }
        }
        return clampScale(product);
    }

    public static double evaluateReloadTimeScale(LivingEntity shooter, ItemStack stack,
                                                 ScorpionState.Mode mode, ScorpionState.Target target) {
        double product = 1.0;
        for (ReloadTimeScaleProvider provider : RELOAD_PROVIDERS) {
            try {
                double value = provider.getReloadTimeScale(shooter, stack, mode, target);
                if (Double.isFinite(value) && value > 0.0) {
                    product *= value;
                }
            } catch (Throwable ignored) {
                // Third-party provider failures must never break or poison a weapon session.
            }
        }
        return clampScale(product);
    }

    public static boolean isDualManaged(ItemStack stack) {
        return ScorpionItems.isScorpion(stack);
    }

    public static double getEffectiveRpmScale(LivingEntity shooter, ItemStack stack) {
        return ScorpionServer.externalGetRpmScale(shooter, stack);
    }

    public static double getEffectiveReloadTimeScale(LivingEntity shooter, ItemStack stack) {
        return ScorpionServer.externalGetReloadTimeScale(shooter, stack);
    }

    public static boolean advanceActiveReload(LivingEntity shooter, ItemStack stack, long bonusMs) {
        return ScorpionServer.externalAdvanceReload(shooter, stack, bonusMs);
    }

    static void clearForTests() {
        RPM_PROVIDERS.clear();
        RELOAD_PROVIDERS.clear();
    }

    private static double clampScale(double raw) {
        if (!Double.isFinite(raw) || raw <= 0.0) {
            return 1.0;
        }
        return Math.max(ScorpionConfig.MIN_TIME_SCALE, Math.min(ScorpionConfig.MAX_TIME_SCALE, raw));
    }
}
