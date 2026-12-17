package com.example.taczmeshloader.render;

/** End provenance belongs to a runner playback, never inferred from terminal progress. */
public final class FxAnimationEndReason {
    public static final int NONE = 0, NATURAL = 1, CANCELLED = 2;
    private FxAnimationEndReason() {}
    public interface State { int tml$animationEndReason(); }
    public static int reason(Object runner) {
        return runner instanceof State state ? state.tml$animationEndReason() : NONE;
    }
    public static boolean isNatural(Object runner) { return reason(runner) == NATURAL; }
}
