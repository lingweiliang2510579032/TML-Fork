package com.example.taczmeshloader.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Bridges TaCZ 1.2.0+ monotonic GunTime.nowMillis() and System.currentTimeMillis().
 */
public final class TaczClockCompat {
    private static final MethodHandle GUN_TIME_NOW_MILLIS = resolveStaticLong("nowMillis");
    private static final MethodHandle GUN_TIME_EPOCH = resolveStaticLong("epoch");

    private TaczClockCompat() {}

    private static MethodHandle resolveStaticLong(String methodName) {
        try {
            Class<?> gunTime = Class.forName("com.tacz.guns.util.time.GunTime");
            return MethodHandles.publicLookup().findStatic(gunTime, methodName, MethodType.methodType(long.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static long nowMillis() {
        if (GUN_TIME_NOW_MILLIS != null) {
            try {
                return (long) GUN_TIME_NOW_MILLIS.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        return System.currentTimeMillis();
    }

    public static long epoch() {
        return epochMillis();
    }

    public static long epochMillis() {
        if (GUN_TIME_EPOCH != null) {
            try {
                return (long) GUN_TIME_EPOCH.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }
}
