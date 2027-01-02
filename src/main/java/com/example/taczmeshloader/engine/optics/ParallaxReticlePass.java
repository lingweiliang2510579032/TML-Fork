package com.example.taczmeshloader.engine.optics;

import org.joml.Vector2f;
import org.joml.Vector3f;

/**
 * Pure virtual-infinity parallax reticle projection helper for collimator/holographic optics.
 * Offsets reticle UV coordinates opposite the eye-to-lens tangent ray so the aiming mark stays
 * optically locked on infinity regardless of head sway or recoil offset.
 */
public final class ParallaxReticlePass {
    private ParallaxReticlePass() {}

    /**
     * Computes parallax-shifted reticle UV centered at {@code (0.5, 0.5)}, clamping strictly inside
     * the circular lens aperture radius so off-axis angles never tear or wrap outside the glass.
     *
     * @param rayLocal       unit or non-unit vector from eye toward the lens sample in lens-local space (+Z out toward eye)
     * @param reticleScale   angular-to-UV scale factor (positive)
     * @param apertureRadius max normalized UV radius from {@code (0.5, 0.5)} (e.g. {@code 0.48f})
     * @param outUv          destination vector
     * @return {@code true} if the projected reticle stays inside the visible lens aperture
     */
    public static boolean projectReticleUv(Vector3f rayLocal, float reticleScale,
                                           float apertureRadius, Vector2f outUv) {
        if (rayLocal == null || !rayLocal.isFinite() || !Float.isFinite(reticleScale)) {
            outUv.set(0.5f, 0.5f);
            return false;
        }
        float safeZ = Math.max(0.15f, Math.abs(rayLocal.z));
        float dx = (rayLocal.x / safeZ) * reticleScale;
        float dy = (rayLocal.y / safeZ) * reticleScale;
        float maxR = Math.max(0.05f, Math.min(0.5f, apertureRadius));
        float rSq = dx * dx + dy * dy;
        boolean inside = rSq <= maxR * maxR;
        if (!inside) {
            float inv = maxR / (float) Math.sqrt(rSq);
            dx *= inv;
            dy *= inv;
        }
        outUv.set(0.5f + dx, 0.5f + dy);
        return inside;
    }
}
