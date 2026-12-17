package com.example.taczmeshloader.scorpion.client;

import com.example.taczmeshloader.scorpion.ScorpionState.Snapshot;

/** Immutable local starts, anchored once per authoritative event rather than once per equip. */
public record ScorpionEventTimes(long leftFireAtMs, long rightFireAtMs, long modeChangedAtMs,
                                 long reloadStartedAtMs, long reloadCommitAtMs, long reloadEndsAtMs) {
    public static ScorpionEventTimes advance(Snapshot previous, ScorpionEventTimes old, Snapshot next,
                                             long serverTimeMs, long receivedAtMs) {
        long left = local(next.leftShotAt(), serverTimeMs, receivedAtMs);
        long right = local(next.rightShotAt(), serverTimeMs, receivedAtMs);
        long mode = local(next.modeChangedAt(), serverTimeMs, receivedAtMs);
        long start = local(next.reloadStartedAt(), serverTimeMs, receivedAtMs);
        long commit = local(next.reloadCommitAt(), serverTimeMs, receivedAtMs);
        long end = local(next.reloadEndsAt(), serverTimeMs, receivedAtMs);
        if (previous != null && old != null) {
            if (previous.leftShots() == next.leftShots()) left = old.leftFireAtMs;
            if (previous.rightShots() == next.rightShots()) right = old.rightFireAtMs;
            if (previous.modeChangedRevision() == next.modeChangedRevision()) mode = old.modeChangedAtMs;
            // Commit/completion are phases of one reload, not new starts. A witnessed restart is new.
            boolean restart = !previous.reloading() && next.reloading();
            boolean sameTarget = !previous.reloading() || !next.reloading()
                    || previous.reloadTarget() == next.reloadTarget();
            if (!restart && sameTarget && previous.reloadStartedAt() == next.reloadStartedAt()
                    && previous.reloadCommitAt() == next.reloadCommitAt()
                    && previous.reloadEndsAt() == next.reloadEndsAt()) {
                start = old.reloadStartedAtMs; commit = old.reloadCommitAtMs; end = old.reloadEndsAtMs;
            }
        }
        return new ScorpionEventTimes(left, right, mode, start, commit, end);
    }

    private static long local(long eventAt, long serverTime, long receivedAt) {
        // Preserve old/future saved timestamps as such; never invent a fresh shot by clamping to now.
        return eventAt <= 0 ? -1 : receivedAt + (eventAt - serverTime);
    }
}
