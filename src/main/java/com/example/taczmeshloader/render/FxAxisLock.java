package com.example.taczmeshloader.render;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** UE3 GetAxisLockValues signed sprite axes, before the existing roll operation. */
public final class FxAxisLock {
    private FxAxisLock() {}

    public static int parse(String value) {
        return switch (value) {
            case "EPAL_NONE" -> 0;
            case "EPAL_X" -> 1;
            case "EPAL_Y" -> 2;
            case "EPAL_Z" -> 3;
            case "EPAL_NEGATIVE_X" -> 4;
            case "EPAL_NEGATIVE_Y" -> 5;
            case "EPAL_NEGATIVE_Z" -> 6;
            default -> throw new IllegalArgumentException("Unsupported axis_lock: " + value);
        };
    }

    public static void basis(int axis, Matrix4f motion, Matrix4f pose, Vector3f right, Vector3f up) {
        switch (axis) {
            case 1 -> { right.set(0, 1, 0); up.set(0, 0, 1); }
            case 2 -> { right.set(-1, 0, 0); up.set(0, 0, 1); }
            case 3 -> { right.set(0, -1, 0); up.set(1, 0, 0); }
            case 4 -> { right.set(0, -1, 0); up.set(0, 0, 1); }
            case 5 -> { right.set(1, 0, 0); up.set(0, 0, 1); }
            case 6 -> { right.set(0, 1, 0); up.set(1, 0, 0); }
            default -> throw new IllegalArgumentException("Unsupported axis_lock code");
        }
        motion.transformDirection(right); motion.transformDirection(up);
        if (pose != null) { pose.transformDirection(right); pose.transformDirection(up); }
        right.normalize(); up.normalize();
    }
}
