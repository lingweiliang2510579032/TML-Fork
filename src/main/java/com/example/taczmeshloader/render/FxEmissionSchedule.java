package com.example.taczmeshloader.render;

/** Finite Cascade emission. Birth times are independent of render/tick frequency. */
public final class FxEmissionSchedule {
    @FunctionalInterface public interface Birth { void emit(double time); }
    private final double start, duration;
    private final FxRateIntegral integral;
    private final double constantRate;
    private final float[][] bursts;
    private double previous = -1;
    private long consumedRateIndex;
    private boolean done;

    public FxEmissionSchedule(double start, double duration, double rate, float[][] bursts) {
        this(start, duration, rate, bursts, null, null);
    }

    public FxEmissionSchedule(double start, double duration, double rate, float[][] bursts,
                              float[][] rateCurve, float[][] rateScaleCurve) {
        this(start, duration, rate, bursts, rateCurve, rateScaleCurve, 128);
    }
    public FxEmissionSchedule(double start, double duration, double rate, float[][] bursts,
                              float[][] rateCurve, float[][] rateScaleCurve, double rateLimit) {
        this(start, duration, rate, bursts, rateCurve == null && rateScaleCurve == null ? null
                : new FxRateIntegral(duration, rate, rateCurve, rateScaleCurve, rateLimit), rateLimit);
    }

    FxEmissionSchedule(double start, double duration, double rate, float[][] bursts, FxRateIntegral integral) {
        this(start, duration, rate, bursts, integral, 128);
    }
    FxEmissionSchedule(double start, double duration, double rate, float[][] bursts, FxRateIntegral integral, double rateLimit) {
        if (!Double.isFinite(rateLimit) || rateLimit <= 0 || rateLimit > 4096)
            throw new IllegalArgumentException("Invalid emission rate limit");
        if (!Double.isFinite(start) || !Double.isFinite(duration) || duration < 0 || !Double.isFinite(rate))
            throw new IllegalArgumentException("Invalid emission timing/rate");
        this.start = start;
        this.duration = duration;
        this.constantRate = Math.max(0, Math.min(rateLimit, rate));
        this.integral = integral;
        this.bursts = bursts;
    }

    private double cumulative(double time) {
        return integral == null ? Math.max(0, Math.min(duration, time)) * constantRate : integral.cumulative(time);
    }
    /** Consumes missed events too; overload never creates a deferred particle avalanche. */
    public void advance(double now, double maxLife, int budget, Birth birth) {
        if (done || !Double.isFinite(now) || now < start) return;
        if (!Double.isFinite(maxLife) || maxLife < 0) throw new IllegalArgumentException("Invalid particle lifetime" );
        double elapsed = Math.max(0, now - start);
        if (elapsed < previous) return;
        int remaining = Math.max(0, Math.min(128, budget));
        if (bursts != null) for (float[] b : bursts) {
            if (b == null || b.length < 2 || !Float.isFinite(b[0]) || !Float.isFinite(b[1]) || b[0] < 0 || b[0] > duration
                    || b[0] <= previous || b[0] > elapsed) continue;
            if (start + b[0] + maxLife <= now) continue;
            int count = Math.min(remaining, Math.max(0, (int) b[1]));
            for (int n = 0; n < count; n++) birth.emit(start + b[0]);
            remaining -= count;
        }
        long first = Math.max(consumedRateIndex + 1, (long)Math.floor(cumulative(elapsed - maxLife)) + 1);
        long last = (long)Math.floor(cumulative(Math.min(elapsed, duration)) + (integral == null ? 1e-7 : 1e-9));
        for (long n = first; n <= last && remaining > 0; n++) {
            double t = integral == null ? n / constantRate : integral.birth(n);
            if (t >= duration || start + t + maxLife <= now) continue;
            birth.emit(start + t);
            remaining--;
        }
        consumedRateIndex = Math.max(consumedRateIndex, last);
        previous = elapsed;
        done = elapsed >= duration;
    }

    public boolean done() { return done; }
}
