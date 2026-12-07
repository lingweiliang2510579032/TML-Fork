package com.example.taczmeshloader.nzmrender;

import org.joml.Matrix4f;

/** ABI bridge only. All calibration must come from the caller's presentation. */
final class NativeUserLayout {
    private NativeUserLayout() {}

    static Matrix4f correction(Matrix4f view, String skin, boolean left, float weight) {
        throw new IllegalStateException("Explicit native calibration is required");
    }

    static Matrix4f correction(Matrix4f view, String skin, boolean left, float weight,
                               NativeCalibration calibration) {
        return java.util.Objects.requireNonNull(calibration, "calibration")
                .correction(view, skin, left, weight);
    }
}
