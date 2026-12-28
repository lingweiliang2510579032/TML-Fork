package com.example.taczmeshloader.nzmrender.material;

/**
 * Immutable draw snapshot; -1 pattern / NaN ratio retain source defaults.
 * patternBlend: NaN keeps the discrete pattern; otherwise the 0..1 switch ratio away from {@code pattern}
 * (the start pattern) that pattern-switching materials use for their transition.
 */
public record DrawState(double seconds, int packedLight, int packedOverlay, float alpha,
                        float changeRatio, int pattern, boolean linearTarget, float patternBlend) {
    private static final long ORIGIN = System.nanoTime();
    public DrawState {
        if (!Double.isFinite(seconds) || seconds < 0 || seconds > Float.MAX_VALUE
                || !Float.isFinite(alpha) || alpha < 0 || alpha > 1
                || (!Float.isNaN(changeRatio) && (!Float.isFinite(changeRatio) || changeRatio<0 || changeRatio>1))
                || (!Float.isNaN(patternBlend) && (!Float.isFinite(patternBlend) || patternBlend<0 || patternBlend>1))
                || pattern < -1 || pattern > 1) throw new IllegalArgumentException("Invalid NZM draw state");
    }
    public DrawState(double seconds, int packedLight, int packedOverlay, float alpha,
                     float changeRatio, int pattern, boolean linearTarget) {
        this(seconds,packedLight,packedOverlay,alpha,changeRatio,pattern,linearTarget,Float.NaN);
    }
    public static double monotonicSeconds() { return (System.nanoTime()-ORIGIN)*1e-9; }
    public static DrawState now(int light, int overlay, float alpha) {
        return new DrawState(monotonicSeconds(),light,overlay,alpha,Float.NaN,-1,false,Float.NaN);
    }
    public DrawState withSelection(float ratio, int selectedPattern) {
        return new DrawState(seconds,packedLight,packedOverlay,alpha,ratio,selectedPattern,linearTarget,patternBlend);
    }
    public DrawState withPatternBlend(float blend) {
        return new DrawState(seconds,packedLight,packedOverlay,alpha,changeRatio,pattern,linearTarget,blend);
    }
    public DrawState withLinearTarget(boolean linear) {
        return new DrawState(seconds,packedLight,packedOverlay,alpha,changeRatio,pattern,linear,patternBlend);
    }
    /** Shader pattern slot: 0/1 discrete, or 2 + 2*startPattern + switchRatio during a transition. */
    public float patternUniform(int resolvedPattern) {
        return Float.isNaN(patternBlend) ? (float) resolvedPattern
                : 2f + 2f * resolvedPattern + Math.min(patternBlend, 0.999f);
    }
    /** Pattern-dependent texture choice (e.g. RAM mask) follows the dominant side of a transition. */
    public int dominantPattern(int resolvedPattern) {
        return Float.isNaN(patternBlend) || patternBlend < 0.5f ? resolvedPattern : 1 - resolvedPattern;
    }
}
