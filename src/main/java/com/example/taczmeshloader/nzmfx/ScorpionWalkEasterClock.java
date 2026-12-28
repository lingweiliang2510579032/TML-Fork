package com.example.taczmeshloader.nzmfx;

/** Minecraft movement adaptation. These delays are not a recovered source-game scheduler. */
final class ScorpionWalkEasterClock {
    static final long INITIAL_DELAY_MS = 3000;
    static final long REPEAT_DELAY_MS = 8000;
    static final int NONE = 0, START = 1, STOP = 2;
    private long since = -1, last = -1;
    private boolean active;

    int sample(boolean eligible, long now) {
        if (!eligible || now < 0 || last >= 0 && now < last) return cancel();
        last = now;
        if (since < 0) { since = now; return NONE; }
        if (now - since < (active ? REPEAT_DELAY_MS : INITIAL_DELAY_MS)) return NONE;
        active = true;
        since = now; // At most one event after a delayed frame; never replay missed intervals.
        return START;
    }

    int cancel() {
        int result = active ? STOP : NONE;
        since = last = -1;
        active = false;
        return result;
    }
}
