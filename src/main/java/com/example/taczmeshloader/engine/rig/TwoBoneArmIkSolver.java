package com.example.taczmeshloader.engine.rig;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import javax.annotation.Nullable;

/**
 * Analytic two-bone inverse kinematics solver and contact-invariant pose generator strictly for
 * the player's own Minecraft first-person arms (Steve / Alex slim / YSM skin).
 *
 * <p>No external arm or glove meshes are ever used. All scratch state is instance-local for
 * zero-allocation per-frame evaluation on the render thread.</p>
 */
public final class TwoBoneArmIkSolver {
    /** Optional extension point for a future 2-segment hinged arm mesh sampling ONLY the player's MC skin UV. */
    public interface SegmentedMcArmHook {
        boolean renderSegmentedArm(Matrix4f upperArmPose, Matrix4f foreArmPose,
                                   boolean left, int packedLight);
    }

    public static final class SolvedArm {
        public final Vector3f shoulder = new Vector3f();
        public final Vector3f elbow = new Vector3f();
        public final Vector3f wrist = new Vector3f();
        public final Vector3f upperDir = new Vector3f(0f, 0f, -1f);
        public final Vector3f foreDir = new Vector3f(0f, 0f, -1f);
        public final Matrix4f upperPose = new Matrix4f();
        public final Matrix4f forePose = new Matrix4f();
        public boolean valid;
        public boolean capAdjusted;
    }

    private final Vector3f toTarget = new Vector3f();
    private final Vector3f targetDir = new Vector3f();
    private final Vector3f poleVec = new Vector3f();
    private final Vector3f bendAxis = new Vector3f();
    private final Vector3f bendNormal = new Vector3f();
    private final Vector3f xAxis = new Vector3f();
    private final Vector3f yAxis = new Vector3f();
    private final Vector3f zAxis = new Vector3f();
    private final Vector3f contactScratch = new Vector3f();
    private final Vector3f cornerScratch = new Vector3f();
    private final Vector3f safeShScratch = new Vector3f();
    private final Vector3f curAxisScratch = new Vector3f();
    private final Vector3f safeDirScratch = new Vector3f();
    private final Matrix3f basisScratch = new Matrix3f();
    private final Quaternionf rotOrig = new Quaternionf();
    private final Quaternionf rotTarget = new Quaternionf();
    private final Quaternionf rotBlend = new Quaternionf();
    private final Quaternionf swingQuat = new Quaternionf();
    private final Quaternionf swingStep = new Quaternionf();
    private final Matrix4f candidate = new Matrix4f();

    /**
     * Solves elbow and wrist positions in view space using the law of cosines with safe reach
     * clamping to eliminate singularities, NaNs, or arm popping on extreme animations.
     */
    public boolean solve(Vector3f shoulder, Vector3f targetWrist, @Nullable Vector3f poleHint,
                         float upperLen, float foreLen, boolean left, SolvedArm out) {
        out.valid = false;
        out.capAdjusted = false;
        if (!shoulder.isFinite() || !targetWrist.isFinite()
                || !Float.isFinite(upperLen) || !Float.isFinite(foreLen)
                || upperLen <= 1e-4f || foreLen <= 1e-4f) {
            return false;
        }
        out.shoulder.set(shoulder);
        out.wrist.set(targetWrist);

        toTarget.set(targetWrist).sub(shoulder);
        float rawDist = toTarget.length();
        float minDist = Math.abs(upperLen - foreLen) + 1e-4f;
        float maxDist = (upperLen + foreLen) - 1e-4f;
        if (rawDist < 1e-5f) {
            targetDir.set(left ? -0.3f : 0.3f, -0.4f, -0.86f).normalize();
        } else {
            targetDir.set(toTarget).div(rawDist);
        }
        float dist = Math.max(minDist, Math.min(maxDist, rawDist));

        // Outward/downward default pole keeps elbows cleanly outside the camera centerline.
        if (poleHint != null && poleHint.isFinite()) {
            poleVec.set(poleHint).sub(shoulder);
        } else {
            poleVec.set(left ? -0.65f : 0.65f, -0.85f, 0.25f);
        }
        // Project pole vector perpendicular to targetDir.
        float proj = poleVec.dot(targetDir);
        bendNormal.set(poleVec).fma(-proj, targetDir);
        if (bendNormal.lengthSquared() < 1e-6f) {
            bendNormal.set(left ? -0.7f : 0.7f, -0.7f, 0f);
            float p2 = bendNormal.dot(targetDir);
            bendNormal.fma(-p2, targetDir);
        }
        if (bendNormal.lengthSquared() < 1e-6f) {
            bendNormal.set(0f, -1f, 0f);
            float p3 = bendNormal.dot(targetDir);
            bendNormal.fma(-p3, targetDir);
        }
        bendNormal.normalize();

        float cosAngle = (upperLen * upperLen + dist * dist - foreLen * foreLen) / (2f * upperLen * dist);
        cosAngle = Math.max(-1f, Math.min(1f, cosAngle));
        float sinAngle = (float) Math.sqrt(Math.max(0f, 1f - cosAngle * cosAngle));

        out.elbow.set(shoulder)
                .fma(upperLen * cosAngle, targetDir)
                .fma(upperLen * sinAngle, bendNormal);

        out.upperDir.set(out.elbow).sub(shoulder);
        if (out.upperDir.lengthSquared() < 1e-8f) {
            out.upperDir.set(targetDir);
        } else {
            out.upperDir.normalize();
        }
        out.foreDir.set(targetWrist).sub(out.elbow);
        if (out.foreDir.lengthSquared() < 1e-8f) {
            out.foreDir.set(targetDir);
        } else {
            out.foreDir.normalize();
        }

        // Upper-arm matrix (useful for optional 2-segment MC-skin-UV elbow renderer).
        buildArmPoseFromDirection(out.elbow, out.upperDir, null, null, 1.0f, 0f, -0.75f, 0f, out.upperPose);
        out.valid = true;
        return true;
    }

    /**
     * Computes the final MC first-person arm {@link Matrix4f} anchored strictly at the calibrated
     * wrist contact point ({@code -armOffset}), blending smoothly toward the solved IK forearm
     * axis and guarding the open shoulder cap against poking into the camera frustum.
     */
    public boolean solveMcArmPose(Matrix4f rawHandWorld, @Nullable Vector3f poleWorld,
                                  RigBoneProfile profile, boolean left,
                                  float aspect, float fovDegrees,
                                  SolvedArm out) {
        Vector3f wrist = rawHandWorld.getTranslation(contactScratch);
        Vector3f shoulder = left ? profile.leftShoulderAnchor : profile.rightShoulderAnchor;
        if (!solve(shoulder, wrist, poleWorld, profile.upperArmLength, profile.foreArmLength, left, out)) {
            return false;
        }
        Vector3f off = left ? profile.leftArmOffset : profile.rightArmOffset;
        float ox = -off.x;
        float oy = -off.y;
        float oz = -off.z;
        Quaternionf foreOffset = left ? profile.leftForeArmOffsetQuat : profile.rightForeArmOffsetQuat;

        rawHandWorld.getNormalizedRotation(rotOrig);
        buildLevelArmRotation(out.foreDir, foreOffset, rotTarget);
        rotBlend.set(rotOrig).slerp(rotTarget, profile.forearmAlignWeight).normalize();

        out.forePose.translationRotate(wrist, rotBlend);
        if (profile.armScale != 1.0f) {
            out.forePose.scale(profile.armScale);
        }
        out.forePose.translate(-ox, -oy, -oz);

        if (profile.hideOutOfViewCap) {
            guardShoulderCap(out.forePose, wrist, ox, oy, oz, left, aspect, fovDegrees, out);
        }
        return true;
    }

    private void buildArmPoseFromDirection(Vector3f wrist, Vector3f foreDir,
                                           @Nullable Quaternionf origRot, @Nullable Quaternionf extraOffset,
                                           float blendWeight, float ox, float oy, float oz,
                                           Matrix4f outPose) {
        buildLevelArmRotation(foreDir, extraOffset, rotTarget);
        if (origRot != null && blendWeight < 0.999f) {
            rotBlend.set(origRot).slerp(rotTarget, blendWeight).normalize();
        } else {
            rotBlend.set(rotTarget);
        }
        outPose.translationRotate(wrist, rotBlend).translate(-ox, -oy, -oz);
    }

    /**
     * Local {@code +Y} points elbow -> wrist (forward); local {@code -Y} points toward shoulder;
     * local {@code +Z} aligns toward world {@code +Y} so the flat MC arm stays level and ergonomic.
     */
    private void buildLevelArmRotation(Vector3f foreDir, @Nullable Quaternionf extraOffset, Quaternionf out) {
        yAxis.set(foreDir).normalize();
        xAxis.set(yAxis).cross(0f, 1f, 0f);
        if (xAxis.lengthSquared() < 1e-6f) {
            xAxis.set(1f, 0f, 0f);
        } else {
            xAxis.normalize();
        }
        zAxis.set(xAxis).cross(yAxis).normalize();
        // Re-orthogonalize X in case of near-collinear cross product.
        bendAxis.set(yAxis).cross(zAxis).normalize();
        basisScratch.set(
                bendAxis.x, bendAxis.y, bendAxis.z,
                yAxis.x, yAxis.y, yAxis.z,
                zAxis.x, zAxis.y, zAxis.z);
        out.setFromNormalized(basisScratch).normalize();
        if (extraOffset != null && extraOffset.lengthSquared() > 1e-8f) {
            out.mul(extraOffset).normalize();
        }
    }

    private void guardShoulderCap(Matrix4f pose, Vector3f wrist, float ox, float oy, float oz,
                                  boolean left, float aspect, float fovDegrees, SolvedArm out) {
        float safeAspect = Math.max(1.2f, aspect);
        float halfFovRad = (float) Math.toRadians(Math.max(20f, Math.min(110f, fovDegrees)) * 0.5f);
        float tanY = (float) Math.tan(halfFovRad);
        float tanX = tanY * safeAspect;
        if (!anyCapCornerVisible(pose, ox, oz, tanX, tanY)) {
            return;
        }
        safeShScratch.set(
                left ? Math.min(wrist.x - 0.22f, -0.48f) : Math.max(wrist.x + 0.22f, 0.48f),
                Math.min(-0.72f, wrist.y - 0.56f),
                Math.max(0.24f, wrist.z + 0.65f));
        pose.getNormalizedRotation(rotOrig);
        curAxisScratch.set(0f, -1f, 0f);
        rotOrig.transform(curAxisScratch).normalize();
        safeDirScratch.set(safeShScratch).sub(wrist);
        if (safeDirScratch.lengthSquared() < 1e-6f) return;
        safeDirScratch.normalize();
        swingQuat.rotationTo(curAxisScratch, safeDirScratch);

        float lo = 0f;
        float hi = 1f;
        for (int iter = 0; iter < 14; iter++) {
            float mid = 0.5f * (lo + hi);
            swingStep.identity().slerp(swingQuat, mid).mul(rotOrig).normalize();
            candidate.translationRotate(wrist, swingStep).translate(-ox, -oy, -oz);
            if (!anyCapCornerVisible(candidate, ox, oz, tanX, tanY)) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        swingStep.identity().slerp(swingQuat, hi).mul(rotOrig).normalize();
        pose.translationRotate(wrist, swingStep).translate(-ox, -oy, -oz);
        out.capAdjusted = true;
    }

    private boolean anyCapCornerVisible(Matrix4f pose, float ox, float oz, float tanX, float tanY) {
        for (int i = 0; i < 4; i++) {
            float cx = ox + ((i & 1) == 0 ? 0.14f : -0.14f);
            float cz = oz + ((i & 2) == 0 ? 0.14f : -0.14f);
            pose.transformPosition(cx, 0f, cz, cornerScratch);
            if (cornerScratch.z < -0.05f
                    && Math.abs(cornerScratch.x / (-cornerScratch.z * tanX)) <= 1.02f
                    && Math.abs(cornerScratch.y / (-cornerScratch.z * tanY)) <= 1.02f) {
                return true;
            }
        }
        return false;
    }
}
