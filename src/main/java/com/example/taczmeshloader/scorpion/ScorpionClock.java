package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.compat.TaczClockCompat;

/**
 * Monotonic millisecond clock backed by {@link TaczClockCompat#nowMillis()} and re-anchored
 * whenever TaCZ resets its clock epoch (e.g. singleplayer logout via GunTime.resetEpoch()).
 */
public final class ScorpionClock {
    interface Source {
        long wallMillis();
        long taczMillis();
        long taczEpoch();
    }

    private static final Source SYSTEM_SOURCE = new Source() {
        @Override public long wallMillis() { return System.currentTimeMillis(); }
        @Override public long taczMillis() { return TaczClockCompat.nowMillis(); }
        @Override public long taczEpoch() { return TaczClockCompat.epoch(); }
    };

    private static final Object LOCK = new Object();
    private static Source source = SYSTEM_SOURCE;
    private static boolean initialized;
    private static long anchorEpoch;
    private static long anchorWallMs;
    private static long anchorTaczMs;
    private static long lastTaczMs;
    private static long lastReturnedMs;

    private ScorpionClock() {}

    static void installSourceForTests(Source testSource) {
        synchronized (LOCK) {
            source = testSource == null ? SYSTEM_SOURCE : testSource;
            initialized = false;
            anchorEpoch = 0L;
            anchorWallMs = 0L;
            anchorTaczMs = 0L;
            lastTaczMs = 0L;
            lastReturnedMs = 0L;
        }
    }

    private static long sampleAndAdvanceLocked() {
        long e1 = source.taczEpoch();
        long tacz = source.taczMillis();
        long e2 = source.taczEpoch();
        for (int i = 0; i < 4 && e1 != e2; i++) {
            e1 = e2;
            tacz = source.taczMillis();
            e2 = source.taczEpoch();
        }
        if (!initialized) {
            long wall = source.wallMillis();
            initialized = true;
            anchorEpoch = e2;
            anchorTaczMs = tacz;
            anchorWallMs = wall;
            lastTaczMs = tacz;
            lastReturnedMs = wall;
            return lastReturnedMs;
        }
        if (e2 != anchorEpoch || tacz < lastTaczMs) {
            long wall = source.wallMillis();
            anchorEpoch = e2;
            anchorTaczMs = tacz;
            anchorWallMs = Math.max(lastReturnedMs, wall);
            lastTaczMs = tacz;
            lastReturnedMs = anchorWallMs;
            return lastReturnedMs;
        }
        lastTaczMs = tacz;
        long value = anchorWallMs + (tacz - anchorTaczMs);
        if (value < lastReturnedMs) {
            value = lastReturnedMs;
        } else {
            lastReturnedMs = value;
        }
        return value;
    }

    public static long nowMillis() {
        synchronized (LOCK) {
            return sampleAndAdvanceLocked();
        }
    }

    /** Converts a {@link #nowMillis()} timestamp into the TaCZ GunTime millisecond domain without jitter. */
    public static long toTaczMillis(long scorpionMs) {
        synchronized (LOCK) {
            sampleAndAdvanceLocked();
            return anchorTaczMs + (scorpionMs - anchorWallMs);
        }
    }
}
