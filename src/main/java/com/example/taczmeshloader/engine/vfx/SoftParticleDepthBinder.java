package com.example.taczmeshloader.engine.vfx;

/**
 * Depth linearization and soft-particle fade helpers compatible with both standard {@code [0, 1]}
 * depth buffers and Iris/Oculus compressed hand depth windows ({@code [0.4375, 0.5625]}).
 */
public final class SoftParticleDepthBinder {
    private SoftParticleDepthBinder() {}

    /** Converts a hardware depth sample {@code [0, 1]} to positive view-space linear distance. */
    public static float linearizeDepth(float depth01, float near, float far, boolean irisHandCompressed) {
        if (!Float.isFinite(depth01) || !Float.isFinite(near) || !Float.isFinite(far) || far <= near || near <= 0f) {
            return far;
        }
        float ndc = depth01 * 2f - 1f;
        if (irisHandCompressed) {
            ndc /= 0.125f;
        }
        ndc = Math.max(-1f, Math.min(1f, ndc));
        float denom = far + near - ndc * (far - near);
        if (Math.abs(denom) < 1e-6f) return far;
        return (2f * near * far) / denom;
    }

    /** Computes soft-particle fade factor {@code [0, 1]} from linear depth delta and {@code invFade}. */
    public static float computeSoftFade(float sceneLinearZ, float particleLinearZ, float invFade) {
        if (!Float.isFinite(invFade) || invFade <= 0f) return 1f;
        float diff = sceneLinearZ - particleLinearZ;
        if (diff <= 0f) return 0f;
        float t = Math.min(1f, diff * invFade);
        return t * t * (3f - 2f * t);
    }
}
