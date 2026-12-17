package com.example.taczmeshloader.render;

import java.util.function.DoubleSupplier;

/** Bounded per-point payload; ring slots match RibbonHistory. */
public final class RibbonBirthAttributes {
    private final float[] values;

    public RibbonBirthAttributes(int capacity) {
        values = new float[capacity * 5];
    }

    public void set(int slot, float seed, float alphaSeed, float r, float g, float b) {
        int i = slot * 5;
        values[i] = seed;
        values[i + 1] = alphaSeed;
        values[i + 2] = r;
        values[i + 3] = g;
        values[i + 4] = b;
    }

    public void sample(int slot, DoubleSupplier random, float[] min, float[] max, float[][] curve, float emitterAge) {
        sample(slot, random, min, max, curve, null, emitterAge);
    }

    public void sample(int slot, DoubleSupplier random, float[] min, float[] max,
                       float[][] curve, FxCurveEvaluator curveEval, float emitterAge) {
        float seed = (float) random.getAsDouble(), alpha = (float) random.getAsDouble();
        float r = min[0] + (float) random.getAsDouble() * (max[0] - min[0]);
        float g = min[1] + (float) random.getAsDouble() * (max[1] - min[1]);
        float b = min[2] + (float) random.getAsDouble() * (max[2] - min[2]);
        if (curveEval != null) {
            r = curveEval.eval(emitterAge, 0, seed);
            g = curveEval.eval(emitterAge, 1, seed);
            b = curveEval.eval(emitterAge, 2, seed);
        } else if (curve != null) {
            r = FxCurveMotion.value(curve, emitterAge, 1);
            g = FxCurveMotion.value(curve, emitterAge, 2);
            b = FxCurveMotion.value(curve, emitterAge, 3);
        }
        set(slot, seed, alpha, r, g, b);
    }

    public void mix(int a, int b, double amount, float[] out) {
        float t = (float) amount;
        for (int i = 0; i < 5; i++) {
            out[i] = values[a * 5 + i] + (values[b * 5 + i] - values[a * 5 + i]) * t;
        }
    }
}
