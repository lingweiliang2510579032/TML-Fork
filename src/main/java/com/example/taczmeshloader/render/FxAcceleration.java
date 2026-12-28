package com.example.taczmeshloader.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.function.DoubleSupplier;

/** Birth-sampled acceleration with optional lifetime scale curve, separate from legacy world_acceleration_* semantics. */
public final class FxAcceleration {
    private final float[] min, max;
    public final boolean worldSpace;
    public final FxCurveEvaluator scaleCurve;

    private FxAcceleration(JsonObject json) {
        FxSpawnContract.keys(json, "min", "max", "world_space", "apply_owner_scale", "scale_curve", "curve");
        min = FxSpawnContract.vector(json, "min");
        max = FxSpawnContract.vector(json, "max");
        worldSpace = FxSpawnContract.bool(json, "world_space");
        if (FxSpawnContract.bool(json, "apply_owner_scale")) {
            throw new IllegalArgumentException("Particle owner-scale acceleration is not supported");
        }
        JsonElement curveEl = json.has("scale_curve") ? json.get("scale_curve") : json.get("curve");
        scaleCurve = curveEl != null && !curveEl.isJsonNull() ? FxCurveEvaluator.parse(curveEl, 3) : null;
    }

    public static FxAcceleration parse(JsonObject json) {
        return new FxAcceleration(json);
    }

    public static final class State {
        public final Vector3f displacement = new Vector3f(), velocity = new Vector3f();
        private final Vector3f acceleration = new Vector3f(), scratch = new Vector3f();
        private final Matrix4f inverse = new Matrix4f();
        private final FxCurveEvaluator scaleCurve;
        private final boolean inverseCurrentPose;
        private float elapsed;

        public State(FxAcceleration definition, DoubleSupplier random, boolean localParticles,
                     Matrix4f motionBasis, Matrix4f birthPose) {
            this.scaleCurve = definition.scaleCurve;
            for (int axis = 0; axis < 3; axis++) {
                float a = definition.min[axis], b = definition.max[axis];
                acceleration.setComponent(axis, a == b ? a : a + (b - a) * (float) random.getAsDouble());
            }
            if (!definition.worldSpace) {
                motionBasis.transformDirection(acceleration);
                if (!localParticles) birthPose.transformDirection(acceleration);
            }
            inverseCurrentPose = definition.worldSpace && localParticles;
        }

        /** Equivalent update order: V += acceleration*dt, then Location += V*dt. No allocation. */
        public void advance(float age, Matrix4f currentPose) {
            advance(age, 0f, 0.5f, currentPose);
        }

        /** Curve-aware update over normalized particle lifetime when {@code life > 0}. */
        public void advance(float age, float life, float seed01, Matrix4f currentPose) {
            if (!Float.isFinite(age) || age <= elapsed) return;
            float normAge = life > 1e-6f ? Math.max(0f, Math.min(1f, age / life)) : 0f;
            if (!sampleAcceleration(currentPose, normAge, seed01, scratch)) return;
            float dt = age - elapsed;
            velocity.fma(dt, scratch);
            displacement.fma(dt, velocity);
            elapsed = age;
        }

        /** Shared immutable birth sample for ordered BaseVelocity updates; does not advance age. */
        public boolean sampleAcceleration(Matrix4f currentPose, Vector3f out) {
            return sampleAcceleration(currentPose, 0f, 0.5f, out);
        }

        public boolean sampleAcceleration(Matrix4f currentPose, float normalizedAge, float seed01, Vector3f out) {
            out.set(acceleration);
            if (scaleCurve != null) {
                out.mul(scaleCurve.eval(normalizedAge, 0, seed01),
                        scaleCurve.eval(normalizedAge, 1, seed01),
                        scaleCurve.eval(normalizedAge, 2, seed01));
            }
            if (!inverseCurrentPose) return true;
            if (currentPose == null || !currentPose.isFinite()
                    || Math.abs(currentPose.determinant()) < 1e-30f) {
                return false;
            }
            inverse.set(currentPose).invert().transformDirection(out);
            return true;
        }
    }
}
