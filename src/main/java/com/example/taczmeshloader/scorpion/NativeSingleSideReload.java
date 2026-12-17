package com.example.taczmeshloader.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionState.Side;
import com.example.taczmeshloader.scorpion.ScorpionState.Target;

/** Decision only; invoke after a confirmed native shot, using its frozen input mask. */
public final class NativeSingleSideReload {
    /** Native max(interval - age - tolerance, 0), shifted from newest to selected-side time. */
    public static long cooldown(long nativeCooldown, long newestShot, long sideShot) {
        if (nativeCooldown < 0) return nativeCooldown;
        if (sideShot < 0 || newestShot < sideShot) return -1;
        try {
            long ageDifference = Math.subtractExact(newestShot, sideShot);
            return Math.max(0, nativeCooldown - ageDifference);
        } catch (ArithmeticException invalidTime) { return -1; }
    }
    private NativeSingleSideReload() {}
    public static Target afterConfirmedShot(boolean enabled, int heldMask, Side side,
                                            boolean consumesAmmo, int before, int after) {
        if (!enabled || side == null || !consumesAmmo || before <= 0 || after != 0) return Target.NONE;
        return side == Side.LEFT ? Target.LEFT : Target.RIGHT;
    }
}
