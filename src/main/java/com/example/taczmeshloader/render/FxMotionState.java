package com.example.taczmeshloader.render;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** UE BaseVelocity reset, ordered module updates, optional drag/attractor, then Location += Velocity*dt. */
public final class FxMotionState {
    public final Vector3f displacement = new Vector3f(), velocity = new Vector3f();
    private final Vector3f base = new Vector3f(), a = new Vector3f(), factor = new Vector3f(), work = new Vector3f();
    private final Matrix4f basis, inverseBasis, sourceBasis, worldBasis, birthPose, inversePose = new Matrix4f();
    private final FxAcceleration.State acceleration;
    private final float[][] curve;
    private final FxCurveEvaluator curveEval;
    private final float life;
    private final float seed01;
    private final boolean local, curveWorld, accelerationFirst;
    private float elapsed;

    public FxMotionState(Vector3f initialVelocity, FxAcceleration.State acceleration, float[][] curve,
                         float life, boolean local, boolean curveWorld, boolean accelerationFirst,
                         Matrix4f sourceBasis, Matrix4f worldBasis, Matrix4f birthPose) {
        this(initialVelocity, acceleration, curve, null, life, 0.5f,
                local, curveWorld, accelerationFirst, sourceBasis, worldBasis, birthPose);
    }

    public FxMotionState(Vector3f initialVelocity, FxAcceleration.State acceleration,
                         float[][] curve, FxCurveEvaluator curveEval, float life, float seed01,
                         boolean local, boolean curveWorld, boolean accelerationFirst,
                         Matrix4f sourceBasis, Matrix4f worldBasis, Matrix4f birthPose) {
        this.acceleration = acceleration;
        this.curve = curve;
        this.curveEval = curveEval;
        this.life = life;
        this.seed01 = seed01;
        this.local = local;
        this.curveWorld = curveWorld;
        this.accelerationFirst = accelerationFirst;
        this.sourceBasis = sourceBasis;
        this.worldBasis = worldBasis;
        this.birthPose = birthPose;
        basis = local ? sourceBasis : worldBasis;
        inverseBasis = new Matrix4f(basis).invert();
        base.set(initialVelocity);
        velocity.set(initialVelocity);
    }

    public void advance(float age, Matrix4f currentPose) {
        advance(age, currentPose, null, 0f);
    }

    public void advance(float age, Matrix4f currentPose, Vector3f extraAcceleration, float drag) {
        if (!Float.isFinite(age) || age <= elapsed) return;
        float dt = age - elapsed;
        if (local && curveWorld && (currentPose == null || !currentPose.isFinite()
                || Math.abs(currentPose.determinant()) < 1e-30f)) {
            return;
        }
        float relative = life > 1e-6f ? Math.max(0f, Math.min(1f, age / life)) : 0f;
        if (acceleration != null && !acceleration.sampleAcceleration(currentPose, relative, seed01, a)) return;
        velocity.set(base);
        if (acceleration != null && accelerationFirst) addAcceleration(dt);
        if (curveEval != null) {
            curveEval.evalVec3(relative, seed01, factor);
        } else {
            for (int axis = 0; axis < 3; axis++) {
                factor.setComponent(axis, FxCurveMotion.value(curve, relative, axis + 1));
            }
        }
        if (local && curveWorld) {
            worldBasis.transformDirection(factor);
            inversePose.set(currentPose).invert().transformDirection(factor);
            inverseBasis.transformDirection(factor);
        } else if (!local && !curveWorld) {
            sourceBasis.transformDirection(factor);
            (currentPose == null ? birthPose : currentPose).transformDirection(factor);
            inverseBasis.transformDirection(factor);
        }
        inverseBasis.transformDirection(velocity, work);
        work.mul(factor);
        basis.transformDirection(work, velocity);
        if (acceleration != null && !accelerationFirst) addAcceleration(dt);
        if (extraAcceleration != null && extraAcceleration.isFinite()) {
            base.fma(dt, extraAcceleration);
            velocity.fma(dt, extraAcceleration);
        }
        if (drag > 0f) {
            float damp = (float) Math.exp(-drag * dt);
            base.mul(damp);
            velocity.mul(damp);
        }
        displacement.fma(dt, velocity);
        elapsed = age;
    }

    private void addAcceleration(float dt) {
        base.fma(dt, a);
        velocity.fma(dt, a);
    }
}
