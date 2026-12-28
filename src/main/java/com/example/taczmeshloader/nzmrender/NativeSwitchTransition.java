package com.example.taczmeshloader.nzmrender;

/** Settle the end of a source switch into the live idle clock, preserving source event timing. */
public final class NativeSwitchTransition {
    private NativeSwitchTransition() {}

    public static float weight(float seconds, float duration) {
        if (!Float.isFinite(seconds) || !Float.isFinite(duration))
            throw new IllegalArgumentException("Non-finite NZM switch time");
        if (duration <= 0) return 0;
        float window = Math.min(.1f, duration * .2f);
        float t = Math.max(0, Math.min(1, (seconds - (duration - window)) / window));
        return t * t * (3 - 2 * t);
    }
}
