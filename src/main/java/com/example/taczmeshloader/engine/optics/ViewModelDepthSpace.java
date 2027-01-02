package com.example.taczmeshloader.engine.optics;

/**
 * Deterministic render queue ordering and depth-range mapping helpers for first-person weapon
 * optics, holograms, glass lenses, and additive reticles across Vanilla and Iris/Oculus.
 */
public final class ViewModelDepthSpace {
    /** Iris/Oculus hand-pass depth compression factor ({@code NDC Z * 0.125}). */
    public static final float IRIS_HAND_Z_SCALE = 0.125f;
    public static final float IRIS_HAND_DEPTH_MIN = 0.4375f;
    public static final float IRIS_HAND_DEPTH_MAX = 0.5625f;

    public enum RenderQueue {
        OPAQUE(0, 0.0f),
        ALPHA_CUTOUT(1, 0.0f),
        HOLOGRAM(2, 0.00018f),
        GLASS(3, 0.00026f),
        ADDITIVE(4, 0.00034f);

        public final int order;
        public final float defaultDepthBias;

        RenderQueue(int order, float defaultDepthBias) {
            this.order = order;
            this.defaultDepthBias = defaultDepthBias;
        }
    }

    private ViewModelDepthSpace() {}

    /** Maps a standard NDC depth ({@code [-1, 1]}) into the compressed Iris/Oculus hand window depth ({@code [0.4375, 0.5625]}). */
    public static float mapNdcToIrisHandDepth(float ndcZ) {
        float clamped = Math.max(-1f, Math.min(1f, ndcZ));
        return 0.5f + 0.5f * (clamped * IRIS_HAND_Z_SCALE);
    }

    /** Resolves effective clip-space depth bias preserving explicit pack overrides. */
    public static float resolveDepthBias(float explicitBias, RenderQueue queue) {
        if (Float.isFinite(explicitBias) && Math.abs(explicitBias) > 1e-7f) {
            return explicitBias;
        }
        return queue != null ? queue.defaultDepthBias : 0f;
    }

    /** Classifies render queue consistently for weapons and optics without asset-name hardcoding. */
    public static RenderQueue classify(boolean additive, boolean isGlass, boolean isHologram, boolean isCutout) {
        if (additive) return RenderQueue.ADDITIVE;
        if (isGlass) return RenderQueue.GLASS;
        if (isHologram) return RenderQueue.HOLOGRAM;
        if (isCutout) return RenderQueue.ALPHA_CUTOUT;
        return RenderQueue.OPAQUE;
    }
}
