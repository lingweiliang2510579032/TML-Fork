package com.example.taczmeshloader.scorpion;

import java.util.Objects;
import com.example.taczmeshloader.scorpion.ScorpionState.ModeSpec;
import com.example.taczmeshloader.scorpion.NativeDualControl.ModePolicy;
import com.example.taczmeshloader.scorpion.NativeDualControl.LastVolley;

/** Pure preparation only: no ammunition mutation, cadence, callback or gameplay integration. */
public final class NativeShotPolicy {
    private NativeShotPolicy() {}

    public record Projection(boolean ammoEligible, int pellets, int ammoCost,
                             float spread, float damageMultiplier) {
        public Projection {
            if (pellets < 0 || ammoCost < 0 || (ammoEligible && pellets == 0)
                    || (!ammoEligible && (pellets != 0 || ammoCost != 0))
                    || !Float.isFinite(spread) || spread < 0
                    || !Float.isFinite(damageMultiplier) || damageMultiplier <= 0 || damageMultiplier > 100) {
                throw new IllegalArgumentException("Invalid shot projection");
            }
        }
    }

    /** A positive airborne binary64 product outside [Float.MIN_VALUE, Float.MAX_VALUE] is rejected.
     * Zero input bypasses multiplication and preserves signed zero. Otherwise the finite in-range
     * binary64 product is rounded once to binary32 by Java's float cast (ties to even).
     * This check also applies to an ammo-ineligible shot; invalid spread is never hidden by dry fire.
     */
    public static Projection project(ModeSpec spec, ModePolicy policy, int preparedAmmo,
                                     boolean consumesAmmo, boolean onGround) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(policy, "policy");
        if (preparedAmmo < 0) throw new IllegalArgumentException("preparedAmmo must be nonnegative");
        float spread = onGround ? spec.spread() : airborneSpread(spec.spread(), policy.airborneSpreadMultiplier());
        LastVolley volley = policy.lastVolley();
        boolean eligible = !consumesAmmo || preparedAmmo >= (volley == LastVolley.FULL_COST ? spec.ammoCost() : 1);
        int pellets = !eligible ? 0 : !consumesAmmo || volley == LastVolley.FULL_COST
                ? spec.pellets() : Math.min(spec.pellets(), preparedAmmo);
        int cost = !eligible || !consumesAmmo ? 0 : volley == LastVolley.FULL_COST
                ? spec.ammoCost() : Math.min(spec.ammoCost(), preparedAmmo);
        return new Projection(eligible, pellets, cost, spread, spec.damageMultiplier());
    }

    public static final class SpreadRepresentationException extends ArithmeticException {
        private static final long serialVersionUID = 1L;
        private SpreadRepresentationException() {
            super("Airborne spread product is outside the finite positive float range");
        }
    }

    private static float airborneSpread(float base, double multiplier) {
        if (base == 0f) return base;
        double product = (double) base * multiplier;
        if (!Double.isFinite(product) || product < Float.MIN_VALUE || product > Float.MAX_VALUE) {
            throw new SpreadRepresentationException();
        }
        return (float) product;
    }
}
