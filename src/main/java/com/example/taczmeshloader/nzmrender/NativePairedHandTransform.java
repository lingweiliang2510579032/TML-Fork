package com.example.taczmeshloader.nzmrender;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Converts actual item-render frames into the two native attachment frames. */
final class NativePairedHandTransform {
    private final Matrix4f inverseCurrent = new Matrix4f();
    private final Matrix4f inverseLeft = new Matrix4f(), inverseRight = new Matrix4f();
    private final Matrix4f left = new Matrix4f(), right = new Matrix4f();
    private boolean valid;

    boolean place(Matrix4fc current, Matrix4fc leftTarget, Matrix4fc rightTarget,
                  Matrix4fc leftCalibration, Matrix4fc rightCalibration,
                  Matrix4fc leftSourceHand, Matrix4fc rightSourceHand,
                  Matrix4fc leftAttachment, Matrix4fc rightAttachment) {
        valid = false;
        if (!affine(current) || !affine(leftTarget) || !affine(rightTarget)
                || !affine(leftCalibration) || !affine(rightCalibration)
                || !affine(leftSourceHand) || !affine(rightSourceHand)
                || !affine(leftAttachment) || !affine(rightAttachment)
                || current.determinant() == 0 || leftSourceHand.determinant() == 0
                || rightSourceHand.determinant() == 0) return false;
        inverseCurrent.set(current).invert();
        inverseLeft.set(leftSourceHand).invert();
        inverseRight.set(rightSourceHand).invert();
        left.set(inverseCurrent).mul(leftTarget).mul(leftCalibration).mul(inverseLeft).mul(leftAttachment);
        right.set(inverseCurrent).mul(rightTarget).mul(rightCalibration).mul(inverseRight).mul(rightAttachment);
        valid = affine(left) && affine(right);
        return valid;
    }

    Matrix4fc left() { requireValid(); return left; }
    Matrix4fc right() { requireValid(); return right; }
    private void requireValid() { if (!valid) throw new IllegalStateException("No valid paired hand placement"); }
    private static boolean affine(Matrix4fc matrix) {
        return matrix != null && matrix.isFinite() && matrix.m03() == 0 && matrix.m13() == 0
                && matrix.m23() == 0 && matrix.m33() == 1;
    }
}
