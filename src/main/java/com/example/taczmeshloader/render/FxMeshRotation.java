package com.example.taczmeshloader.render;

import org.joml.Matrix4f;

/** Absolute-age evaluation of mesh rotation rates; render passes never integrate twice. */
public final class FxMeshRotation {
    private FxMeshRotation() {}

    public static void evaluate(Matrix4f target, String order, float[] birthRadians,
                                float[] turnsPerSecond, float ageSeconds) {
        evaluateCurve(target, order, birthRadians, turnsPerSecond, null, 0f, ageSeconds, 0.5f);
    }

    /**
     * Evaluates mesh rotation at {@code ageSeconds} by integrating an optional normalized-lifetime
     * {@link FxCurveEvaluator} angular rate curve from 0 to {@code ageSeconds}.
     */
    public static void evaluateCurve(Matrix4f target, String order, float[] birthRadians,
                                     float[] baseTurnsPerSecond, FxCurveEvaluator rateCurve,
                                     float lifeSeconds, float ageSeconds, float seed01) {
        if (!Float.isFinite(ageSeconds) || ageSeconds < 0f) {
            throw new IllegalArgumentException("Invalid mesh rotation age");
        }
        double radians = Math.PI * 2.0;
        double tx, ty, tz;
        if (rateCurve == null) {
            tx = baseTurnsPerSecond[0] * (double) ageSeconds;
            ty = baseTurnsPerSecond[1] * (double) ageSeconds;
            tz = baseTurnsPerSecond[2] * (double) ageSeconds;
        } else if (lifeSeconds > 1e-6f) {
            float tClamped = Math.min(1f, ageSeconds / lifeSeconds);
            float base0 = baseTurnsPerSecond != null ? baseTurnsPerSecond[0] : 1f;
            float base1 = baseTurnsPerSecond != null ? baseTurnsPerSecond[1] : 1f;
            float base2 = baseTurnsPerSecond != null ? baseTurnsPerSecond[2] : 1f;
            double extra = Math.max(0.0, ageSeconds - lifeSeconds);
            tx = base0 * (lifeSeconds * rateCurve.integrate(tClamped, 0, seed01) + extra * rateCurve.eval(1f, 0, seed01));
            ty = base1 * (lifeSeconds * rateCurve.integrate(tClamped, 1, seed01) + extra * rateCurve.eval(1f, 1, seed01));
            tz = base2 * (lifeSeconds * rateCurve.integrate(tClamped, 2, seed01) + extra * rateCurve.eval(1f, 2, seed01));
        } else {
            tx = (baseTurnsPerSecond != null ? baseTurnsPerSecond[0] : 1f) * rateCurve.eval(0f, 0, seed01) * ageSeconds;
            ty = (baseTurnsPerSecond != null ? baseTurnsPerSecond[1] : 1f) * rateCurve.eval(0f, 1, seed01) * ageSeconds;
            tz = (baseTurnsPerSecond != null ? baseTurnsPerSecond[2] : 1f) * rateCurve.eval(0f, 2, seed01) * ageSeconds;
        }

        float x = (float) Math.IEEEremainder(birthRadians[0] + tx * radians, radians);
        float y = (float) Math.IEEEremainder(birthRadians[1] + ty * radians, radians);
        float z = (float) Math.IEEEremainder(birthRadians[2] + tz * radians, radians);
        target.identity();
        if ("roll_pitch_yaw_candidate".equals(order)) target.rotateZ(z).rotateY(-y).rotateX(-x);
        else if ("pitch_yaw_roll_candidate".equals(order)) target.rotateZ(y).rotateY(-x).rotateX(-z);
        else if ("xyz_euler".equals(order)) target.rotateZ(z).rotateY(y).rotateX(x);
        else throw new IllegalArgumentException("Explicit mesh rotation convention required");
    }
}
