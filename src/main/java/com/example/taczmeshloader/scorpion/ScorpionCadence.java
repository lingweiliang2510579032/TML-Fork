package com.example.taczmeshloader.scorpion;

import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Server-thread trigger clock. Packets arm edges; only a player tick may spend due slots. */
public final class ScorpionCadence {
    public static final long MAX_LAG_MS = 100;
    private final long[] next = {-1, -1};
    private int held, spent;
    private int lastTick = Integer.MIN_VALUE;
    private long lastTime = -1;
    @FunctionalInterface public interface Shot { boolean fire(Side side, long due); }

    public void held(int mask, long now) {
        for (Side side : Side.values()) {
            int bit = 1 << side.ordinal();
            if ((mask & bit) == 0) { next[side.ordinal()] = -1; spent &= ~bit; }
            else if ((held & bit) == 0) next[side.ordinal()] = now;
        }
        held = mask & 3;
    }
    public void clear() { held = spent = 0; next[0] = next[1] = -1; }

    public void tick(int tick, long now, Rules rules, Snapshot state, Shot shot) {
        if (tick == lastTick) return;
        lastTick = tick;
        if (lastTime >= 0 && now < lastTime) { clear(); lastTime = now; return; }
        boolean stalled = lastTime >= 0 && now - lastTime > MAX_LAG_MS;
        lastTime = now;
        for (Side side : Side.values()) {
            int i = side.ordinal(), bit = 1 << i;
            ModeSpec spec = rules.forMode(state.mode());
            if ((held & bit) == 0 || (!spec.automatic() && (spent & bit) != 0)) continue;
            if (stalled || now - next[i] > MAX_LAG_MS) next[i] = now;
            if (state.shotAt(side) >= 0) next[i] = Math.max(next[i], state.shotAt(side) + spec.intervalMs());
            boolean rejected = false;
            for (int count = 0; count < 2 && next[i] <= now; count++) {
                long due = next[i]; next[i] += spec.intervalMs(); spent |= bit;
                if (!shot.fire(side, due)) {
                    rejected = true;
                    next[i] = now + 1;
                    break;
                }
                if (!spec.automatic() || (held & bit) == 0) break;
            }
            // A slow tick never leaves an unbounded backlog, even for a misconfigured interval.
            if (!rejected && next[i] <= now) next[i] = now + spec.intervalMs();
        }
    }
}
