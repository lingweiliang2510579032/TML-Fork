package com.example.taczmeshloader.animation;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Generic zero-GC damped Verlet spring-bone chain solver with strict cone & planar constraints.
 *
 * <p>Designed for hanging charms, chains, tassels, straps, and similar secondary motion attached to
 * any socket pose. Completely data-driven with zero hardcoded bone or gun names.</p>
 */
public final class SpringBoneChainSolver {

    public static final float MAX_CLAMPED_DT_SEC = 0.05f;
    public static final float DEFAULT_SEGMENT_LENGTH = 0.0625f;
    public static final float DEFAULT_CONE_LIMIT_DEG = 10.0f;
    public static final float DEFAULT_RESET_DISTANCE = 2.0f;
    public static final float DEFAULT_MAX_SUBSTEP_DT = 0.016f;

    private SpringBoneChainSolver() {}

    /**
     * Convenience factory for a per-instance {@link ChainState}.
     */
    public static ChainState createState(ChainConfig config) {
        return new ChainState(config);
    }

    /**
     * Immutable spring chain configuration.
     */
    public static final class ChainConfig {
        public final List<String> bones;
        public final int boneCount;
        public final float gravityX;
        public final float gravityY;
        public final float gravityZ;
        public final float stiffness;
        public final float damping;
        public final float coneLimitDeg;
        public final boolean planarLimit;
        public final float planarNormalX;
        public final float planarNormalY;
        public final float planarNormalZ;
        public final float planarOffset;
        public final float parentVelocityScale;
        public final float windStrength;
        public final float resetDistance;
        public final float maxSubstepDt;

        private final float[] segmentLengths;
        private final Vector3f[] restDirections;
        private final float coneCosMax;
        private final float coneSinMax;

        private ChainConfig(Builder b) {
            List<String> boneList = b.bones == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(b.bones));
            int inferredCount = b.boneCount > 0 ? b.boneCount
                    : (!boneList.isEmpty() ? boneList.size()
                    : (b.segmentLengths != null && b.segmentLengths.length > 0 ? b.segmentLengths.length : 0));
            if (inferredCount <= 0) {
                throw new IllegalArgumentException("SpringBoneChainSolver.ChainConfig requires at least 1 bone or segment");
            }
            this.bones = boneList;
            this.boneCount = inferredCount;

            this.segmentLengths = new float[inferredCount];
            float fallbackLen = b.uniformSegmentLength > 1e-4f ? b.uniformSegmentLength : DEFAULT_SEGMENT_LENGTH;
            for (int i = 0; i < inferredCount; i++) {
                float len = (b.segmentLengths != null && i < b.segmentLengths.length) ? b.segmentLengths[i] : fallbackLen;
                this.segmentLengths[i] = Float.isFinite(len) ? Math.max(1e-4f, len) : fallbackLen;
            }

            this.restDirections = new Vector3f[inferredCount];
            Vector3f defaultDir = new Vector3f(b.defaultRestDir);
            if (!defaultDir.isFinite() || defaultDir.lengthSquared() < 1e-12f) {
                defaultDir.set(0f, -1f, 0f);
            } else {
                defaultDir.normalize();
            }
            for (int i = 0; i < inferredCount; i++) {
                Vector3f dir = (b.restDirections != null && i < b.restDirections.length && b.restDirections[i] != null)
                        ? new Vector3f(b.restDirections[i])
                        : new Vector3f(defaultDir);
                if (!dir.isFinite() || dir.lengthSquared() < 1e-12f) {
                    dir.set(defaultDir);
                } else {
                    dir.normalize();
                }
                this.restDirections[i] = dir;
            }

            this.gravityX = finiteOr(b.gravityX, 0f);
            this.gravityY = finiteOr(b.gravityY, -9.81f);
            this.gravityZ = finiteOr(b.gravityZ, 0f);
            this.stiffness = Math.max(0f, finiteOr(b.stiffness, 0.25f));
            this.damping = Math.max(0f, finiteOr(b.damping, 0.45f));
            this.coneLimitDeg = Math.max(0f, Math.min(179.9f, finiteOr(b.coneLimitDeg, DEFAULT_CONE_LIMIT_DEG)));
            double coneRad = Math.toRadians(this.coneLimitDeg);
            this.coneCosMax = (float) Math.cos(coneRad);
            this.coneSinMax = (float) Math.sin(coneRad);

            this.planarLimit = b.planarLimit;
            Vector3f pNorm = new Vector3f(b.planarNormalX, b.planarNormalY, b.planarNormalZ);
            if (!pNorm.isFinite() || pNorm.lengthSquared() < 1e-12f) {
                pNorm.set(1f, 0f, 0f);
            } else {
                pNorm.normalize();
            }
            this.planarNormalX = pNorm.x;
            this.planarNormalY = pNorm.y;
            this.planarNormalZ = pNorm.z;
            this.planarOffset = finiteOr(b.planarOffset, 0f);

            this.parentVelocityScale = Math.max(0f, Math.min(2f, finiteOr(b.parentVelocityScale, 0.5f)));
            this.windStrength = Math.max(0f, finiteOr(b.windStrength, 0f));
            float rd = finiteOr(b.resetDistance, DEFAULT_RESET_DISTANCE);
            this.resetDistance = rd > 1e-4f ? rd : DEFAULT_RESET_DISTANCE;
            float sub = finiteOr(b.maxSubstepDt, DEFAULT_MAX_SUBSTEP_DT);
            this.maxSubstepDt = Math.max(0.001f, Math.min(MAX_CLAMPED_DT_SEC, sub));
        }

        public static Builder builder() {
            return new Builder();
        }

        public List<String> getBones() { return bones; }
        public int getBoneCount() { return boneCount; }

        public float getSegmentLength(int index) {
            return segmentLengths[index];
        }

        public float[] getSegmentLengths() {
            return Arrays.copyOf(segmentLengths, segmentLengths.length);
        }

        public Vector3f getRestDirection(int index, Vector3f dest) {
            return dest.set(restDirections[index]);
        }

        public Vector3f getGravity(Vector3f dest) {
            return dest.set(gravityX, gravityY, gravityZ);
        }

        public float getStiffness() { return stiffness; }
        public float getDamping() { return damping; }
        public float getConeLimitDeg() { return coneLimitDeg; }
        public boolean isPlanarLimitEnabled() { return planarLimit; }

        public Vector3f getPlanarNormal(Vector3f dest) {
            return dest.set(planarNormalX, planarNormalY, planarNormalZ);
        }

        public float getPlanarOffset() { return planarOffset; }
        public float getParentVelocityScale() { return parentVelocityScale; }
        public float getWindStrength() { return windStrength; }
        public float getResetDistance() { return resetDistance; }
        public float getMaxSubstepDt() { return maxSubstepDt; }

        private static float finiteOr(float v, float fallback) {
            return Float.isFinite(v) ? v : fallback;
        }

        public static final class Builder {
            private List<String> bones;
            private int boneCount;
            private float[] segmentLengths;
            private float uniformSegmentLength = DEFAULT_SEGMENT_LENGTH;
            private Vector3f[] restDirections;
            private final Vector3f defaultRestDir = new Vector3f(0f, -1f, 0f);
            private float gravityX = 0f;
            private float gravityY = -9.81f;
            private float gravityZ = 0f;
            private float stiffness = 0.25f;
            private float damping = 0.45f;
            private float coneLimitDeg = DEFAULT_CONE_LIMIT_DEG;
            private boolean planarLimit = false;
            private float planarNormalX = 1f;
            private float planarNormalY = 0f;
            private float planarNormalZ = 0f;
            private float planarOffset = 0f;
            private float parentVelocityScale = 0.5f;
            private float windStrength = 0f;
            private float resetDistance = DEFAULT_RESET_DISTANCE;
            private float maxSubstepDt = DEFAULT_MAX_SUBSTEP_DT;

            public Builder bones(List<String> bones) {
                if (bones == null) {
                    this.bones = null;
                } else {
                    List<String> copy = new ArrayList<>(bones.size());
                    for (String b : bones) {
                        if (b != null && !b.isEmpty()) copy.add(b);
                    }
                    this.bones = copy;
                }
                return this;
            }

            public Builder bones(String... bones) {
                return bones(bones == null ? null : Arrays.asList(bones));
            }

            public Builder boneCount(int boneCount) {
                this.boneCount = boneCount;
                return this;
            }

            public Builder segmentLengths(float... lengths) {
                this.segmentLengths = lengths == null ? null : Arrays.copyOf(lengths, lengths.length);
                return this;
            }

            public Builder uniformSegmentLength(float length) {
                this.uniformSegmentLength = length;
                return this;
            }

            public Builder restDirection(float x, float y, float z) {
                this.defaultRestDir.set(x, y, z);
                return this;
            }

            public Builder restDirection(Vector3fc dir) {
                if (dir != null) this.defaultRestDir.set(dir);
                return this;
            }

            public Builder restDirections(Vector3fc... dirs) {
                if (dirs == null) {
                    this.restDirections = null;
                } else {
                    this.restDirections = new Vector3f[dirs.length];
                    for (int i = 0; i < dirs.length; i++) {
                        this.restDirections[i] = dirs[i] == null ? null : new Vector3f(dirs[i]);
                    }
                }
                return this;
            }

            /** Sets world-space Y gravity acceleration (negative = downward, e.g. -9.81f). */
            public Builder gravity(float gravityY) {
                this.gravityX = 0f;
                this.gravityY = gravityY;
                this.gravityZ = 0f;
                return this;
            }

            public Builder gravity(float gx, float gy, float gz) {
                this.gravityX = gx;
                this.gravityY = gy;
                this.gravityZ = gz;
                return this;
            }

            public Builder gravity(Vector3fc gravity) {
                if (gravity != null) {
                    this.gravityX = gravity.x();
                    this.gravityY = gravity.y();
                    this.gravityZ = gravity.z();
                }
                return this;
            }

            public Builder stiffness(float stiffness) {
                this.stiffness = stiffness;
                return this;
            }

            public Builder damping(float damping) {
                this.damping = damping;
                return this;
            }

            public Builder coneLimitDeg(float coneLimitDeg) {
                this.coneLimitDeg = coneLimitDeg;
                return this;
            }

            public Builder planarLimit(boolean enabled) {
                this.planarLimit = enabled;
                return this;
            }

            public Builder planarLimit(float offset) {
                this.planarLimit = true;
                this.planarNormalX = 1f;
                this.planarNormalY = 0f;
                this.planarNormalZ = 0f;
                this.planarOffset = offset;
                return this;
            }

            public Builder planarLimit(float nx, float ny, float nz, float offset) {
                this.planarLimit = true;
                this.planarNormalX = nx;
                this.planarNormalY = ny;
                this.planarNormalZ = nz;
                this.planarOffset = offset;
                return this;
            }

            public Builder planarLimit(Vector3fc normal, float offset) {
                if (normal != null) {
                    return planarLimit(normal.x(), normal.y(), normal.z(), offset);
                }
                return planarLimit(offset);
            }

            public Builder parentVelocityScale(float parentVelocityScale) {
                this.parentVelocityScale = parentVelocityScale;
                return this;
            }

            public Builder windStrength(float windStrength) {
                this.windStrength = windStrength;
                return this;
            }

            public Builder resetDistance(float resetDistance) {
                this.resetDistance = resetDistance;
                return this;
            }

            public Builder maxSubstepDt(float maxSubstepDt) {
                this.maxSubstepDt = maxSubstepDt;
                return this;
            }

            public ChainConfig build() {
                return new ChainConfig(this);
            }
        }
    }

    /**
     * Per-instance mutable simulation state. All vectors, quaternions, and matrices are
     * preallocated at construction time so {@link #step} performs zero heap allocations.
     */
    public static final class ChainState {
        private final ChainConfig config;
        private final int boneCount;

        private final Vector3f[] currPos;
        private final Vector3f[] prevPos;
        private final Quaternionf[] boneWorldRot;
        private final Quaternionf[] boneLocalDeltaRot;
        private final Matrix4f[] boneWorldReadCache;

        private final Vector3f prevSocketPos = new Vector3f();
        private final Quaternionf prevSocketRot = new Quaternionf();
        private boolean initialized = false;
        private boolean resetLastStep = false;
        private float windTimeSec = 0f;

        // Preallocated zero-GC scratch space
        private final Vector3f scratchSocketPos = new Vector3f();
        private final Quaternionf scratchSocketRot = new Quaternionf();
        private final Vector3f scratchSubSocketPos = new Vector3f();
        private final Vector3f scratchPrevSubSocketPos = new Vector3f();
        private final Quaternionf scratchSubSocketRot = new Quaternionf();
        private final Vector3f scratchStepDelta = new Vector3f();
        private final Vector3f scratchVel = new Vector3f();
        private final Vector3f scratchRestTarget = new Vector3f();
        private final Vector3f scratchRestDirLocal = new Vector3f();
        private final Vector3f scratchRestWorldDir = new Vector3f();
        private final Vector3f scratchDir = new Vector3f();
        private final Vector3f scratchPerp = new Vector3f();
        private final Vector3f scratchLocalDir = new Vector3f();
        private final Vector3f scratchAccel = new Vector3f();
        private final Vector3f scratchWorldPlaneNormal = new Vector3f();
        private final Vector3f scratchPlaneDiff = new Vector3f();
        private final Quaternionf scratchParentRot = new Quaternionf();
        private final Quaternionf scratchParentRotInv = new Quaternionf();
        private final Quaternionf scratchDeltaWorld = new Quaternionf();

        public ChainState(ChainConfig config) {
            if (config == null) throw new IllegalArgumentException("ChainConfig must not be null");
            this.config = config;
            this.boneCount = config.boneCount;
            this.currPos = new Vector3f[boneCount + 1];
            this.prevPos = new Vector3f[boneCount + 1];
            for (int i = 0; i <= boneCount; i++) {
                this.currPos[i] = new Vector3f();
                this.prevPos[i] = new Vector3f();
            }
            this.boneWorldRot = new Quaternionf[boneCount];
            this.boneLocalDeltaRot = new Quaternionf[boneCount];
            this.boneWorldReadCache = new Matrix4f[boneCount];
            for (int i = 0; i < boneCount; i++) {
                this.boneWorldRot[i] = new Quaternionf();
                this.boneLocalDeltaRot[i] = new Quaternionf();
                this.boneWorldReadCache[i] = new Matrix4f();
            }
        }

        public ChainConfig getConfig() { return config; }
        public int getBoneCount() { return boneCount; }
        public boolean isInitialized() { return initialized; }
        public boolean wasResetLastStep() { return resetLastStep; }

        /**
         * Resets simulation state so the next {@link #step} snaps cleanly to rest pose.
         */
        public void reset() {
            initialized = false;
            resetLastStep = false;
            windTimeSec = 0f;
            prevSocketPos.zero();
            prevSocketRot.identity();
            for (int i = 0; i <= boneCount; i++) {
                currPos[i].zero();
                prevPos[i].zero();
            }
            for (int i = 0; i < boneCount; i++) {
                boneWorldRot[i].identity();
                boneLocalDeltaRot[i].identity();
            }
        }

        /**
         * Immediately resets and snaps all chain nodes to rest pose at the given socket transform.
         */
        public void reset(Vector3fc socketPos, Quaternionfc socketRot) {
            if (!isFiniteVec(socketPos) || !isFiniteQuat(socketRot)) {
                reset();
                return;
            }
            scratchSocketRot.set(socketRot);
            normalizeSafe(scratchSocketRot);
            snapToRest(socketPos, scratchSocketRot);
            initialized = true;
            resetLastStep = true;
        }

        public void step(float dtSec, Vector3fc socketPos, Quaternionfc socketRot) {
            step(dtSec, socketPos, socketRot, false);
        }

        public void step(float dtSec, Matrix4fc socketWorldOrViewTransform) {
            step(dtSec, socketWorldOrViewTransform, false, null);
        }

        public void step(float dtSec, Matrix4fc socketWorldOrViewTransform, boolean forceReset) {
            step(dtSec, socketWorldOrViewTransform, forceReset, null);
        }

        /**
         * Advances physics from a socket transform matrix and optionally writes local delta
         * quaternions {@code [qx, qy, qz, qw]} into {@code outBoneLocalQuatsXYZW}.
         */
        public void step(float dtSec, Matrix4fc socketWorldOrViewTransform, @Nullable float[] outBoneLocalQuatsXYZW) {
            step(dtSec, socketWorldOrViewTransform, false, outBoneLocalQuatsXYZW);
        }

        public void step(float dtSec, Matrix4fc socketWorldOrViewTransform, boolean forceReset,
                         @Nullable float[] outBoneLocalQuatsXYZW) {
            if (socketWorldOrViewTransform == null || !extractSocketPose(socketWorldOrViewTransform, scratchSocketPos, scratchSocketRot)) {
                reset();
                resetLastStep = true;
                writeOutQuats(outBoneLocalQuatsXYZW);
                return;
            }
            step(dtSec, scratchSocketPos, scratchSocketRot, forceReset);
            writeOutQuats(outBoneLocalQuatsXYZW);
        }

        /**
         * Advances damped Verlet pendulum simulation with substepping, cone clamping,
         * optional planar limit, and teleport/NaN snap-reset protection.
         */
        public void step(float dtSec, Vector3fc socketPos, Quaternionfc socketRot, boolean forceReset) {
            if (!isFiniteVec(socketPos) || !isFiniteQuat(socketRot)) {
                reset();
                resetLastStep = true;
                return;
            }
            scratchSocketPos.set(socketPos);
            scratchSocketRot.set(socketRot);
            normalizeSafe(scratchSocketRot);

            boolean needReset = forceReset || !initialized || !areInternalNodesFinite();
            if (!needReset && scratchSocketPos.distance(prevSocketPos) > config.resetDistance) {
                needReset = true;
            }

            if (needReset) {
                snapToRest(scratchSocketPos, scratchSocketRot);
                initialized = true;
                resetLastStep = true;
                return;
            }
            resetLastStep = false;

            if (!Float.isFinite(dtSec) || dtSec <= 0f) {
                // Re-project constraints at the current socket without advancing time.
                currPos[0].set(scratchSocketPos);
                prevPos[0].set(scratchSocketPos);
                solveConstraints(scratchSocketPos, scratchSocketRot);
                prevSocketPos.set(scratchSocketPos);
                prevSocketRot.set(scratchSocketRot);
                return;
            }

            float clampedDt = Math.min(dtSec, MAX_CLAMPED_DT_SEC);
            int substeps = Math.max(1, (int) Math.ceil(clampedDt / config.maxSubstepDt));
            float subDt = clampedDt / substeps;
            float subDtSq = subDt * subDt;
            float dampingFactor = (float) Math.exp(-config.damping * 8.0f * subDt);
            float springAlpha = config.stiffness > 0f
                    ? Math.min(0.45f, config.stiffness * 100.0f * subDtSq)
                    : 0f;
            float shiftFactor = 1f - config.parentVelocityScale;

            scratchPrevSubSocketPos.set(prevSocketPos);

            for (int s = 0; s < substeps; s++) {
                float frac = (s + 1f) / substeps;
                scratchSubSocketPos.set(prevSocketPos).lerp(scratchSocketPos, frac);
                scratchSubSocketRot.set(prevSocketRot).slerp(scratchSocketRot, frac);
                normalizeSafe(scratchSubSocketRot);

                if (Math.abs(shiftFactor) > 1e-6f) {
                    scratchStepDelta.set(scratchSubSocketPos).sub(scratchPrevSubSocketPos).mul(shiftFactor);
                    for (int i = 1; i <= boneCount; i++) {
                        currPos[i].add(scratchStepDelta);
                        prevPos[i].add(scratchStepDelta);
                    }
                }
                scratchPrevSubSocketPos.set(scratchSubSocketPos);

                currPos[0].set(scratchSubSocketPos);
                prevPos[0].set(scratchSubSocketPos);

                scratchAccel.set(config.gravityX, config.gravityY, config.gravityZ);
                if (config.windStrength > 0f) {
                    windTimeSec += subDt;
                    float wx = (float) (Math.sin(windTimeSec * 2.3) + 0.5 * Math.cos(windTimeSec * 4.1)) * config.windStrength;
                    float wz = (float) (Math.cos(windTimeSec * 1.7) * 0.7 + 0.3 * Math.sin(windTimeSec * 3.7)) * config.windStrength;
                    scratchAccel.add(wx, 0f, wz);
                }

                for (int i = 1; i <= boneCount; i++) {
                    scratchVel.set(currPos[i]).sub(prevPos[i]).mul(dampingFactor);

                    if (springAlpha > 0f) {
                        Quaternionfc parentRot = (i == 1) ? scratchSubSocketRot : boneWorldRot[i - 2];
                        config.getRestDirection(i - 1, scratchRestDirLocal);
                        parentRot.transform(scratchRestDirLocal, scratchRestWorldDir);
                        normalizeSafe(scratchRestWorldDir, scratchRestDirLocal);
                        scratchRestTarget.set(currPos[i - 1]).fma(config.getSegmentLength(i - 1), scratchRestWorldDir);
                    }

                    prevPos[i].set(currPos[i]);
                    currPos[i].add(scratchVel).fma(subDtSq, scratchAccel);
                    if (springAlpha > 0f) {
                        currPos[i].lerp(scratchRestTarget, springAlpha);
                    }
                }

                solveConstraints(scratchSubSocketPos, scratchSubSocketRot);
            }

            if (!areInternalNodesFinite()) {
                snapToRest(scratchSocketPos, scratchSocketRot);
                resetLastStep = true;
            } else {
                prevSocketPos.set(scratchSocketPos);
                prevSocketRot.set(scratchSocketRot);
            }
        }

        /**
         * Copies bone {@code index}'s local delta rotation (relative to rest pose) into {@code dest}.
         * Apply this via {@code poseStack.mulPose(dest)} or {@code part.additionalQuaternion.set(dest)}.
         */
        public Quaternionf getBoneLocalDeltaRotation(int index, Quaternionf dest) {
            return dest.set(boneLocalDeltaRot[index]);
        }

        /**
         * Copies bone {@code index}'s local delta rotation as XYZ Euler angles (radians) into {@code dest}.
         */
        public Vector3f getBoneLocalEulerXYZ(int index, Vector3f dest) {
            return boneLocalDeltaRot[index].getEulerAnglesXYZ(dest);
        }

        /**
         * Writes bone {@code index}'s world/view transform {@code T(nodePos[index]) * R(worldRot[index])} into {@code dest}.
         */
        public Matrix4f getBoneWorldTransform(int index, Matrix4f dest) {
            return dest.identity().translate(currPos[index]).rotate(boneWorldRot[index]);
        }

        /**
         * Returns a reusable per-bone matrix view of bone {@code index}'s world/view transform.
         */
        public Matrix4f getBoneWorldTransform(int index) {
            return getBoneWorldTransform(index, boneWorldReadCache[index]);
        }

        /**
         * Copies particle node {@code index} position ({@code 0 <= index <= boneCount}) into {@code dest}.
         */
        public Vector3f getParticlePosition(int index, Vector3f dest) {
            return dest.set(currPos[index]);
        }

        private void solveConstraints(Vector3fc socketPos, Quaternionfc socketRot) {
            if (config.planarLimit) {
                scratchWorldPlaneNormal.set(config.planarNormalX, config.planarNormalY, config.planarNormalZ);
                socketRot.transform(scratchWorldPlaneNormal);
                normalizeSafe(scratchWorldPlaneNormal, null);
            }

            for (int i = 0; i < boneCount; i++) {
                Quaternionfc parentRot = (i == 0) ? socketRot : boneWorldRot[i - 1];
                config.getRestDirection(i, scratchRestDirLocal);
                parentRot.transform(scratchRestDirLocal, scratchRestWorldDir);
                normalizeSafe(scratchRestWorldDir, scratchRestDirLocal);

                scratchDir.set(currPos[i + 1]).sub(currPos[i]);
                if (scratchDir.lengthSquared() < 1e-12f) {
                    scratchDir.set(scratchRestWorldDir);
                } else {
                    scratchDir.normalize();
                }

                clampDirectionToCone(scratchDir, scratchRestWorldDir, config.coneCosMax, config.coneSinMax);
                float segLen = config.getSegmentLength(i);
                currPos[i + 1].set(currPos[i]).fma(segLen, scratchDir);

                if (config.planarLimit) {
                    float dist = scratchPlaneDiff.set(currPos[i + 1]).sub(socketPos).dot(scratchWorldPlaneNormal) - config.planarOffset;
                    if (dist < 0f) {
                        float hParent = Math.max(0f, Math.min(segLen,
                                scratchPlaneDiff.set(currPos[i]).sub(socketPos).dot(scratchWorldPlaneNormal) - config.planarOffset));
                        float compN = -hParent / segLen;
                        float rDir = (float) Math.sqrt(Math.max(0f, 1f - compN * compN));

                        // Tangent of current dir within the plane orthogonal to scratchWorldPlaneNormal
                        float curN = scratchDir.dot(scratchWorldPlaneNormal);
                        scratchDir.fma(-curN, scratchWorldPlaneNormal);
                        if (scratchDir.lengthSquared() < 1e-12f) {
                            float refN0 = scratchRestWorldDir.dot(scratchWorldPlaneNormal);
                            scratchDir.set(scratchRestWorldDir).fma(-refN0, scratchWorldPlaneNormal);
                            if (scratchDir.lengthSquared() < 1e-12f) {
                                if (Math.abs(scratchWorldPlaneNormal.x) < 0.9f) {
                                    scratchDir.set(1f, 0f, 0f).cross(scratchWorldPlaneNormal);
                                } else {
                                    scratchDir.set(0f, 1f, 0f).cross(scratchWorldPlaneNormal);
                                }
                            }
                        }
                        scratchDir.normalize();

                        // Closed-form clamp of tangential direction t so reconstructed dir satisfies coneCosMax
                        if (rDir > 1e-6f) {
                            float refN = scratchRestWorldDir.dot(scratchWorldPlaneNormal);
                            scratchPerp.set(scratchRestWorldDir).fma(-refN, scratchWorldPlaneNormal);
                            float refTanLenSq = scratchPerp.lengthSquared();
                            if (refTanLenSq > 1e-12f) {
                                float refTanLen = (float) Math.sqrt(refTanLenSq);
                                scratchPerp.div(refTanLen); // scratchPerp is now unit refTanUnit
                                float neededDotT = (config.coneCosMax - compN * refN) / (rDir * refTanLen);
                                if (neededDotT > -1f) {
                                    float clampedMinDotT = Math.min(1f, neededDotT);
                                    float dotT = scratchDir.dot(scratchPerp);
                                    if (dotT < clampedMinDotT) {
                                        // Re-project scratchDir toward refTanUnit in plane
                                        scratchDir.fma(-dotT, scratchPerp);
                                        if (scratchDir.lengthSquared() < 1e-12f) {
                                            scratchDir.set(scratchPerp);
                                        } else {
                                            float sinT = (float) Math.sqrt(Math.max(0f, 1f - clampedMinDotT * clampedMinDotT));
                                            scratchDir.normalize().mul(sinT).fma(clampedMinDotT, scratchPerp).normalize();
                                        }
                                    }
                                }
                            }
                        }

                        scratchDir.mul(rDir).fma(compN, scratchWorldPlaneNormal).normalize();
                        currPos[i + 1].set(currPos[i]).fma(segLen, scratchDir);
                    }
                }

                scratchDeltaWorld.rotationTo(scratchRestWorldDir, scratchDir);
                boneWorldRot[i].set(scratchDeltaWorld).mul(parentRot);
                normalizeSafe(boneWorldRot[i]);

                scratchParentRotInv.set(parentRot).conjugate();
                scratchParentRotInv.transform(scratchDir, scratchLocalDir);
                normalizeSafe(scratchLocalDir, scratchRestDirLocal);
                boneLocalDeltaRot[i].rotationTo(scratchRestDirLocal, scratchLocalDir);
                normalizeSafe(boneLocalDeltaRot[i]);
            }
        }

        private void clampDirectionToCone(Vector3f dir, Vector3fc refDir, float cosMax, float sinMax) {
            float dot = Math.max(-1f, Math.min(1f, dir.dot(refDir)));
            if (dot >= cosMax) return;

            scratchPerp.set(dir).fma(-dot, refDir);
            float perpLenSq = scratchPerp.lengthSquared();
            if (perpLenSq < 1e-12f) {
                if (Math.abs(refDir.x()) < 0.9f) {
                    scratchPerp.set(1f, 0f, 0f).cross(refDir);
                } else {
                    scratchPerp.set(0f, 1f, 0f).cross(refDir);
                }
                if (scratchPerp.lengthSquared() < 1e-12f) {
                    scratchPerp.set(0f, 0f, 1f).cross(refDir);
                }
            }
            scratchPerp.normalize();
            dir.set(refDir).mul(cosMax).fma(sinMax, scratchPerp).normalize();
        }

        private void snapToRest(Vector3fc socketPos, Quaternionfc socketRot) {
            prevSocketPos.set(socketPos);
            prevSocketRot.set(socketRot);
            currPos[0].set(socketPos);
            prevPos[0].set(socketPos);
            scratchParentRot.set(socketRot);
            for (int i = 0; i < boneCount; i++) {
                config.getRestDirection(i, scratchRestDirLocal);
                scratchParentRot.transform(scratchRestDirLocal, scratchDir);
                normalizeSafe(scratchDir, scratchRestDirLocal);
                currPos[i + 1].set(currPos[i]).fma(config.getSegmentLength(i), scratchDir);
                prevPos[i + 1].set(currPos[i + 1]);
                boneWorldRot[i].set(scratchParentRot);
                boneLocalDeltaRot[i].identity();
                scratchParentRot.set(boneWorldRot[i]);
            }
        }

        private boolean areInternalNodesFinite() {
            for (int i = 0; i <= boneCount; i++) {
                if (!isFiniteVec(currPos[i]) || !isFiniteVec(prevPos[i])) return false;
            }
            for (int i = 0; i < boneCount; i++) {
                if (!isFiniteQuat(boneWorldRot[i]) || !isFiniteQuat(boneLocalDeltaRot[i])) return false;
            }
            return true;
        }

        private void writeOutQuats(@Nullable float[] out) {
            if (out == null || out.length < boneCount * 4) return;
            for (int i = 0; i < boneCount; i++) {
                int base = i * 4;
                Quaternionf q = boneLocalDeltaRot[i];
                out[base] = q.x;
                out[base + 1] = q.y;
                out[base + 2] = q.z;
                out[base + 3] = q.w;
            }
        }

        private static boolean extractSocketPose(Matrix4fc m, Vector3f outPos, Quaternionf outRot) {
            m.getTranslation(outPos);
            if (!isFiniteVec(outPos)) return false;
            float c0 = m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02();
            float c1 = m.m10() * m.m10() + m.m11() * m.m11() + m.m12() * m.m12();
            float c2 = m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22();
            if (!Float.isFinite(c0) || !Float.isFinite(c1) || !Float.isFinite(c2)
                    || c0 <= 1e-12f || c1 <= 1e-12f || c2 <= 1e-12f) {
                return false;
            }
            m.getNormalizedRotation(outRot);
            if (!isFiniteQuat(outRot)) return false;
            normalizeSafe(outRot);
            return true;
        }

        private static boolean isFiniteVec(@Nullable Vector3fc v) {
            return v != null && Float.isFinite(v.x()) && Float.isFinite(v.y()) && Float.isFinite(v.z());
        }

        private static boolean isFiniteQuat(@Nullable Quaternionfc q) {
            return q != null && Float.isFinite(q.x()) && Float.isFinite(q.y())
                    && Float.isFinite(q.z()) && Float.isFinite(q.w());
        }

        private static void normalizeSafe(Quaternionf q) {
            float lenSq = q.lengthSquared();
            if (!Float.isFinite(lenSq) || lenSq < 1e-12f) {
                q.identity();
            } else {
                q.normalize();
            }
        }

        private static void normalizeSafe(Vector3f v, @Nullable Vector3fc fallback) {
            float lenSq = v.lengthSquared();
            if (!Float.isFinite(lenSq) || lenSq < 1e-12f) {
                if (fallback != null) v.set(fallback);
                else v.set(0f, -1f, 0f);
            } else {
                v.normalize();
            }
        }
    }
}
