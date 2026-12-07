package com.example.taczmeshloader.scorpion;

import java.util.List;
import java.util.function.IntUnaryOperator;

/** Server-owned ammunition model. No Minecraft classes; all times are server wall-clock milliseconds. */
public final class ScorpionState {
    public enum Side { LEFT, RIGHT }
    public enum Mode { SMG, SHOTGUN }
    public enum Target { NONE, LEFT, RIGHT, BOTH }
    public enum Allocation { BALANCED, LEFT_FIRST, RIGHT_FIRST }

    public record DistanceDamageEntry(float distance, float damage) {
        public DistanceDamageEntry {
            if ((Float.isNaN(distance) || distance <= 0f) && distance != Float.POSITIVE_INFINITY) {
                throw new IllegalArgumentException("Invalid distance threshold: " + distance);
            }
            if (!Float.isFinite(damage) || damage < 0f || damage > 10000f) {
                throw new IllegalArgumentException("Invalid distance damage: " + damage);
            }
        }
    }

    public record ModeSpec(int capacity, long intervalMs, int pellets, int ammoCost,
                           float spread, float damageMultiplier, boolean automatic,
                           List<DistanceDamageEntry> damageAdjust) {
        public ModeSpec(int capacity, long intervalMs, int pellets, int ammoCost,
                        float spread, float damageMultiplier, boolean automatic) {
            this(capacity, intervalMs, pellets, ammoCost, spread, damageMultiplier, automatic, List.of());
        }

        public ModeSpec {
            if (capacity < 1 || capacity > 10000 || intervalMs < 1 || intervalMs > 60000
                    || pellets < 1 || pellets > 128 || ammoCost < 1 || ammoCost > capacity
                    || !Float.isFinite(spread) || spread < 0 || spread > 180
                    || !Float.isFinite(damageMultiplier) || damageMultiplier <= 0 || damageMultiplier > 100) {
                throw new IllegalArgumentException("Invalid Scorpion mode parameters");
            }
            damageAdjust = damageAdjust == null ? List.of() : List.copyOf(damageAdjust);
        }
    }

    public record Rules(ModeSpec smg, ModeSpec shotgun, long reloadCommitMs, long reloadDurationMs,
                        Allocation allocation) {
        public Rules {
            if (smg == null || shotgun == null || allocation == null || reloadCommitMs < 0
                    || (reloadCommitMs == 0 && reloadDurationMs != 0)
                    || reloadDurationMs < reloadCommitMs || reloadDurationMs > 60000) {
                throw new IllegalArgumentException("Invalid Scorpion reload parameters");
            }
        }
        public ModeSpec forMode(Mode mode) { return mode == Mode.SMG ? smg : shotgun; }
        public boolean reloadConfigured() { return reloadCommitMs > 0; }
    }

    public record Snapshot(long revision, Mode mode, int leftAmmo, int rightAmmo,
                           long leftShotAt, long rightShotAt, long leftShots, long rightShots,
                           Target reloadTarget, long reloadStartedAt, long reloadCommitAt,
                           long reloadEndsAt, boolean reloadCommitted, long modeChangedAt,
                           long modeChangedRevision, long modeLeftShots, long modeRightShots) {
        public int ammo(Side side) { return side == Side.LEFT ? leftAmmo : rightAmmo; }
        public long shotAt(Side side) { return side == Side.LEFT ? leftShotAt : rightShotAt; }
        public long shots(Side side) { return side == Side.LEFT ? leftShots : rightShots; }
        public boolean reloading() { return reloadTarget != Target.NONE; }
    }

    private int leftAmmo, rightAmmo;
    private long revision, leftShotAt = -1, rightShotAt = -1, leftShots, rightShots, modeChangedAt;
    private long modeChangedRevision, modeLeftShots, modeRightShots;
    private Mode mode = Mode.SMG;
    private Target reloadTarget = Target.NONE;
    private long reloadStartedAt, reloadCommitAt, reloadEndsAt;
    private int needLeft, needRight;
    private Allocation allocation;
    private boolean committed, extracting, cancelAfterExtraction, extractionFailed;

    /** Adopts existing ammunition without creating a second copy of the legacy magazine. */
    public ScorpionState(int existingTotal) {
        if (existingTotal < 0 || existingTotal > 20000) throw new IllegalArgumentException("Invalid ammunition total");
        leftAmmo = (existingTotal + 1) / 2;
        rightAmmo = existingTotal / 2;
    }

    /** Persistent fields only. In-flight reloads are deliberately never resumed after load/transfer. */
    public static ScorpionState restore(int left, int right, Mode mode, long leftAt, long rightAt,
                                        long leftShots, long rightShots, long revision) {
        if (left < 0 || right < 0 || left > 20000 || right > 20000 || mode == null
                || leftShots < 0 || rightShots < 0 || revision < 0) throw new IllegalArgumentException("Invalid saved Scorpion state");
        ScorpionState state = new ScorpionState(0);
        state.leftAmmo = left; state.rightAmmo = right; state.mode = mode;
        state.leftShotAt = leftAt; state.rightShotAt = rightAt;
        state.leftShots = leftShots; state.rightShots = rightShots; state.revision = revision;
        return state;
    }

    public Snapshot snapshot() {
        return new Snapshot(revision, mode, leftAmmo, rightAmmo, leftShotAt, rightShotAt,
                leftShots, rightShots, reloadTarget, reloadStartedAt, reloadCommitAt,
                reloadEndsAt, committed, modeChangedAt, modeChangedRevision, modeLeftShots, modeRightShots);
    }

    /** Detached observation, including current reload/animation fields. Never a save grant. */
    ScorpionState copyForObservation() {
        ScorpionState copy = restore(leftAmmo, rightAmmo, mode, leftShotAt, rightShotAt, leftShots, rightShots, revision);
        copy.modeChangedAt = modeChangedAt; copy.modeChangedRevision = modeChangedRevision;
        copy.modeLeftShots = modeLeftShots; copy.modeRightShots = modeRightShots;
        copy.reloadTarget = reloadTarget; copy.reloadStartedAt = reloadStartedAt;
        copy.reloadCommitAt = reloadCommitAt; copy.reloadEndsAt = reloadEndsAt;
        copy.needLeft = needLeft; copy.needRight = needRight; copy.allocation = allocation;
        copy.committed = committed; copy.extracting = extracting;
        copy.cancelAfterExtraction = cancelAfterExtraction; copy.extractionFailed = extractionFailed;
        return copy;
    }

    /** Explicit mode policy is mandatory; no semantic choice is inferred from the ABI slot name. */
    public boolean canShoot(Side side, Rules rules, NativeDualControl.ModePolicy policy,
                            long now, boolean consumeAmmo, boolean onGround) {
        return canShoot(side, rules, policy, now, consumeAmmo, onGround, false);
    }

    /** Opt-in independent fire; legacy callers retain the full reload lock. */
    public boolean canShoot(Side side, Rules rules, NativeDualControl.ModePolicy policy,
                            long now, boolean consumeAmmo, boolean onGround, boolean independentReload) {
        java.util.Objects.requireNonNull(side, "side");
        ModeSpec spec = rules.forMode(mode);
        NativeShotPolicy.Projection projection = NativeShotPolicy.project(spec, policy, ammo(side), consumeAmmo, onGround);
        long previous = side == Side.LEFT ? leftShotAt : rightShotAt;
        boolean reloadAllowsShot = reloadTarget == Target.NONE || independentReload
                && (reloadTarget == Target.LEFT && side == Side.RIGHT
                    || reloadTarget == Target.RIGHT && side == Side.LEFT);
        return reloadAllowsShot && !extracting && !extractionFailed && (previous < 0 || now - previous >= spec.intervalMs())
                && projection.ammoEligible();
    }

    /** Old descriptor kept fail-closed for stale binary callers; every new caller must supply policy. */
    @Deprecated
    public boolean canShoot(Side side, Rules rules, long now, boolean consumeAmmo) { return false; }

    /** Called exactly once for an actual native GunFire callback, never merely for an accepted request. */
    public void recordNativeShot(Side side, int nativeRemaining, long now) {
        if (nativeRemaining < 0 || nativeRemaining > ammo(side)) throw new IllegalArgumentException("Native shot created ammunition");
        if (side == Side.LEFT) { leftAmmo = nativeRemaining; leftShotAt = now; leftShots++; }
        else { rightAmmo = nativeRemaining; rightShotAt = now; rightShots++; }
        revision++;
    }

    public int ammo(Side side) { return side == Side.LEFT ? leftAmmo : rightAmmo; }
    public Target reloadTarget(Rules rules) {
        int capacity = rules.forMode(mode).capacity();
        boolean left = leftAmmo < capacity, right = rightAmmo < capacity;
        return left ? (right ? Target.BOTH : Target.LEFT) : (right ? Target.RIGHT : Target.NONE);
    }

    public boolean startReload(Rules rules, long now) {
        return startReload(rules, now, reloadTarget(rules));
    }

    /** Freeze only the requested deficits; opposite-side shots cannot enlarge the extraction. */
    public boolean startReload(Rules rules, long now, Target target) {
        java.util.Objects.requireNonNull(target, "target");
        if (extractionFailed || extracting || reloadTarget != Target.NONE || !rules.reloadConfigured()) return false;
        if (target == Target.NONE) return false;
        int capacity = rules.forMode(mode).capacity();
        int left = target == Target.LEFT || target == Target.BOTH ? Math.max(0, capacity - leftAmmo) : 0;
        int right = target == Target.RIGHT || target == Target.BOTH ? Math.max(0, capacity - rightAmmo) : 0;
        if (target == Target.LEFT && left == 0 || target == Target.RIGHT && right == 0
                || target == Target.BOTH && (left == 0 || right == 0)) return false;
        needLeft = left; needRight = right;
        reloadTarget = target; allocation = rules.allocation(); committed = false;
        reloadStartedAt = now; reloadCommitAt = now + rules.reloadCommitMs();
        reloadEndsAt = now + rules.reloadDurationMs(); revision++;
        return true;
    }

    /** Reserve provider MUST return the amount actually extracted; called at most once per reload. */
    public boolean tickReload(long now, IntUnaryOperator extractReserve) {
        if (extractionFailed) throw new IllegalStateException("Uncertain reserve extraction; no retry permitted");
        if (extracting || reloadTarget == Target.NONE) return false;
        boolean changed = false;
        if (!committed && now >= reloadCommitAt) {
            int needed = needLeft + needRight;
            // Reserve at-most-once before invoking external inventory code. An exceptional provider
            // may already have removed inventory; the owning Session must quarantine, never retry.
            committed = true; extracting = true;
            int obtained;
            try { obtained = extractReserve.applyAsInt(needed); }
            catch (RuntimeException | Error failure) { extractionFailed = true; extracting = false; throw failure; }
            if (obtained < 0 || obtained > needed) { extractionFailed = true; extracting = false; throw new IllegalStateException("Reserve extraction outside requested range"); }
            int left;
            if (allocation == Allocation.LEFT_FIRST) left = Math.min(needLeft, obtained);
            else if (allocation == Allocation.RIGHT_FIRST) left = Math.max(0, obtained - needRight);
            else {
                left = (int) ((long) obtained * needLeft / needed);
                // The odd remaining round goes left; neither side receives more than its frozen deficit.
                left = Math.max(left, obtained - needRight);
                if (left < needLeft && obtained - left > 0 && (long) obtained * needLeft % needed != 0) left++;
            }
            leftAmmo += left; rightAmmo += obtained - left;
            extracting = false; revision++; changed = true;
            if (cancelAfterExtraction) { cancelAfterExtraction = false; cancelReload(); }
        }
        if (now >= reloadEndsAt) { reloadTarget = Target.NONE; revision++; changed = true; }
        return changed;
    }

    public void cancelReload() {
        if (extracting) { cancelAfterExtraction = true; return; }
        if (reloadTarget != Target.NONE) { reloadTarget = Target.NONE; revision++; }
    }

    public boolean toggleMode(long now) {
        if (extractionFailed || extracting || reloadTarget != Target.NONE) return false;
        mode = mode == Mode.SMG ? Mode.SHOTGUN : Mode.SMG;
        modeChangedAt = now; revision++;
        // Order accepted events even when their wall-clock timestamps are identical.
        modeChangedRevision = revision;
        modeLeftShots = leftShots; modeRightShots = rightShots;
        return true;
    }

    /** Clears persisted/corrupted shot timestamps that lie in the future so firing never locks out. */
    public boolean clearFutureShotTimes(long now) {
        boolean changed = false;
        if (leftShotAt > now) { leftShotAt = -1; changed = true; }
        if (rightShotAt > now) { rightShotAt = -1; changed = true; }
        if (changed) revision++;
        return changed;
    }
}
