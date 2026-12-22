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
                           long modeChangedRevision, long modeLeftShots, long modeRightShots,
                           boolean splitReload,
                           long leftReloadStartedAt, long leftReloadCommitAt, long leftReloadEndsAt, boolean leftReloadCommitted,
                           long rightReloadStartedAt, long rightReloadCommitAt, long rightReloadEndsAt, boolean rightReloadCommitted) {
        public Snapshot(long revision, Mode mode, int leftAmmo, int rightAmmo,
                        long leftShotAt, long rightShotAt, long leftShots, long rightShots,
                        Target reloadTarget, long reloadStartedAt, long reloadCommitAt,
                        long reloadEndsAt, boolean reloadCommitted, long modeChangedAt,
                        long modeChangedRevision, long modeLeftShots, long modeRightShots) {
            this(revision, mode, leftAmmo, rightAmmo, leftShotAt, rightShotAt, leftShots, rightShots,
                    reloadTarget, reloadStartedAt, reloadCommitAt, reloadEndsAt, reloadCommitted,
                    modeChangedAt, modeChangedRevision, modeLeftShots, modeRightShots,
                    false,
                    reloadTarget == Target.LEFT ? reloadStartedAt : 0L,
                    reloadTarget == Target.LEFT ? reloadCommitAt : 0L,
                    reloadTarget == Target.LEFT ? reloadEndsAt : 0L,
                    reloadTarget == Target.LEFT && reloadCommitted,
                    reloadTarget == Target.RIGHT ? reloadStartedAt : 0L,
                    reloadTarget == Target.RIGHT ? reloadCommitAt : 0L,
                    reloadTarget == Target.RIGHT ? reloadEndsAt : 0L,
                    reloadTarget == Target.RIGHT && reloadCommitted);
        }
        public int ammo(Side side) { return side == Side.LEFT ? leftAmmo : rightAmmo; }
        public long shotAt(Side side) { return side == Side.LEFT ? leftShotAt : rightShotAt; }
        public long shots(Side side) { return side == Side.LEFT ? leftShots : rightShots; }
        public boolean reloading() { return reloadTarget != Target.NONE; }
        public boolean isSyncBothReload() { return reloadTarget == Target.BOTH && !splitReload; }
        public boolean reloading(Side side) {
            return reloadTarget == Target.BOTH
                    || (reloadTarget == Target.LEFT && side == Side.LEFT)
                    || (reloadTarget == Target.RIGHT && side == Side.RIGHT);
        }
        public boolean sideReloading(Side side) {
            return isSyncBothReload() || (side == Side.LEFT ? leftReloadEndsAt > 0L : rightReloadEndsAt > 0L);
        }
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
    private boolean splitReload;
    private boolean leftRelActive, rightRelActive;
    private long leftRelStart, leftRelCommit, leftRelEnd;
    private long rightRelStart, rightRelCommit, rightRelEnd;
    private boolean leftRelCommitted, rightRelCommitted;
    private int leftRelNeed, rightRelNeed;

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
                reloadEndsAt, committed, modeChangedAt, modeChangedRevision, modeLeftShots, modeRightShots,
                splitReload,
                leftRelActive ? leftRelStart : 0L, leftRelActive ? leftRelCommit : 0L, leftRelActive ? leftRelEnd : 0L, leftRelActive && leftRelCommitted,
                rightRelActive ? rightRelStart : 0L, rightRelActive ? rightRelCommit : 0L, rightRelActive ? rightRelEnd : 0L, rightRelActive && rightRelCommitted);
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
        copy.splitReload = splitReload;
        copy.leftRelActive = leftRelActive; copy.rightRelActive = rightRelActive;
        copy.leftRelStart = leftRelStart; copy.leftRelCommit = leftRelCommit; copy.leftRelEnd = leftRelEnd;
        copy.rightRelStart = rightRelStart; copy.rightRelCommit = rightRelCommit; copy.rightRelEnd = rightRelEnd;
        copy.leftRelCommitted = leftRelCommitted; copy.rightRelCommitted = rightRelCommitted;
        copy.leftRelNeed = leftRelNeed; copy.rightRelNeed = rightRelNeed;
        return copy;
    }

    private boolean isSyncBothActive() {
        return reloadTarget == Target.BOTH && !splitReload && !leftRelActive && !rightRelActive;
    }

    private void clearLeftRel() {
        leftRelActive = false; leftRelStart = leftRelCommit = leftRelEnd = 0L;
        leftRelCommitted = false; leftRelNeed = 0;
    }

    private void clearRightRel() {
        rightRelActive = false; rightRelStart = rightRelCommit = rightRelEnd = 0L;
        rightRelCommitted = false; rightRelNeed = 0;
    }

    private void syncAggregateReloadFields() {
        if (leftRelActive && rightRelActive) {
            splitReload = true;
            reloadTarget = Target.BOTH;
            reloadStartedAt = Math.min(leftRelStart, rightRelStart);
            reloadCommitAt = (!leftRelCommitted && !rightRelCommitted)
                    ? Math.min(leftRelCommit, rightRelCommit)
                    : (!leftRelCommitted ? leftRelCommit : rightRelCommit);
            reloadEndsAt = Math.max(leftRelEnd, rightRelEnd);
            committed = leftRelCommitted && rightRelCommitted;
        } else if (leftRelActive) {
            splitReload = false;
            reloadTarget = Target.LEFT;
            reloadStartedAt = leftRelStart;
            reloadCommitAt = leftRelCommit;
            reloadEndsAt = leftRelEnd;
            committed = leftRelCommitted;
        } else if (rightRelActive) {
            splitReload = false;
            reloadTarget = Target.RIGHT;
            reloadStartedAt = rightRelStart;
            reloadCommitAt = rightRelCommit;
            reloadEndsAt = rightRelEnd;
            committed = rightRelCommitted;
        } else {
            splitReload = false;
            reloadTarget = Target.NONE;
            reloadStartedAt = reloadCommitAt = reloadEndsAt = 0L;
            committed = false;
        }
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
        boolean sideBusy = (reloadTarget == Target.BOTH && !splitReload)
                || (side == Side.LEFT ? leftRelActive : rightRelActive);
        boolean reloadAllowsShot = reloadTarget == Target.NONE || (independentReload && !sideBusy);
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

    /** Opt-in external-ammo shot outcome; clamps within [0, maxCapacity] without bypassing ownership. */
    public void recordExternalShotOutcome(Side side, int nativeRemaining, int maxCapacity, long now) {
        if (maxCapacity < 0 || nativeRemaining < 0 || nativeRemaining > maxCapacity) {
            throw new IllegalArgumentException("External shot outcome outside capacity bounds");
        }
        if (side == Side.LEFT) { leftAmmo = nativeRemaining; leftShotAt = now; leftShots++; }
        else { rightAmmo = nativeRemaining; rightShotAt = now; rightShots++; }
        revision++;
    }

    /**
     * Controlled ammo refund guarded against concurrent reload commits and over-capacity writes.
     * Returns the exact number of rounds actually added to the authoritative ledger.
     */
    public int refundAmmo(NativeDualControl.RefundTarget target, int amount, int maxCapacity, Side preferredSide) {
        java.util.Objects.requireNonNull(target, "target");
        if (extractionFailed || extracting || amount <= 0 || maxCapacity <= 0 || isSyncBothActive()) return 0;
        boolean leftEligible = !leftRelActive && leftAmmo < maxCapacity;
        boolean rightEligible = !rightRelActive && rightAmmo < maxCapacity;
        if (!leftEligible && !rightEligible) return 0;
        int added = 0;
        switch (target) {
            case LEFT -> {
                if (leftEligible) {
                    added = Math.min(amount, maxCapacity - leftAmmo);
                    leftAmmo += added;
                }
            }
            case RIGHT -> {
                if (rightEligible) {
                    added = Math.min(amount, maxCapacity - rightAmmo);
                    rightAmmo += added;
                }
            }
            case PROJECTILE_SIDE, LAST_FIRED -> {
                Side chosen = target == NativeDualControl.RefundTarget.PROJECTILE_SIDE && preferredSide != null
                        ? preferredSide
                        : (rightShotAt > leftShotAt ? Side.RIGHT : Side.LEFT);
                if (chosen == Side.LEFT && leftEligible) {
                    added = Math.min(amount, maxCapacity - leftAmmo);
                    leftAmmo += added;
                } else if (chosen == Side.RIGHT && rightEligible) {
                    added = Math.min(amount, maxCapacity - rightAmmo);
                    rightAmmo += added;
                }
            }
            case LOWEST -> {
                Side chosen;
                if (leftEligible && rightEligible) {
                    chosen = leftAmmo <= rightAmmo ? Side.LEFT : Side.RIGHT;
                } else {
                    chosen = leftEligible ? Side.LEFT : Side.RIGHT;
                }
                if (chosen == Side.LEFT) {
                    added = Math.min(amount, maxCapacity - leftAmmo);
                    leftAmmo += added;
                } else {
                    added = Math.min(amount, maxCapacity - rightAmmo);
                    rightAmmo += added;
                }
            }
            case BALANCED -> {
                int remaining = amount;
                while (remaining > 0) {
                    boolean canL = !leftRelActive && leftAmmo < maxCapacity;
                    boolean canR = !rightRelActive && rightAmmo < maxCapacity;
                    if (!canL && !canR) break;
                    if (canL && (!canR || leftAmmo <= rightAmmo)) {
                        leftAmmo++;
                    } else {
                        rightAmmo++;
                    }
                    added++;
                    remaining--;
                }
            }
        }
        if (added > 0) revision++;
        return added;
    }

    /**
     * Reconciles a signed external native magazine delta into eligible non-reloading sides.
     * Positive deltas fill lowest-first up to maxCapacity; negative deltas drain highest-first down to 0.
     * Returns the exact signed delta applied to the authoritative ledger.
     */
    public int applyExternalDelta(int delta, int maxCapacity) {
        if (delta == 0 || extractionFailed || extracting || maxCapacity <= 0 || isSyncBothActive()) return 0;
        if (delta > 0) {
            return refundAmmo(NativeDualControl.RefundTarget.BALANCED, delta, maxCapacity, null);
        }
        int remaining = delta == Integer.MIN_VALUE ? Integer.MAX_VALUE : -delta;
        int removed = 0;
        while (remaining > 0) {
            boolean canL = !leftRelActive && leftAmmo > 0;
            boolean canR = !rightRelActive && rightAmmo > 0;
            if (!canL && !canR) break;
            if (canR && (!canL || rightAmmo >= leftAmmo)) {
                rightAmmo--;
            } else {
                leftAmmo--;
            }
            removed++;
            remaining--;
        }
        if (removed > 0) revision++;
        return -removed;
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
        if (target == Target.LEFT) {
            int left = Math.max(0, capacity - leftAmmo);
            if (left == 0) return false;
            clearRightRel();
            leftRelActive = true; leftRelNeed = left; leftRelCommitted = false;
            leftRelStart = now; leftRelCommit = now + rules.reloadCommitMs(); leftRelEnd = now + rules.reloadDurationMs();
            needLeft = left; needRight = 0; allocation = rules.allocation();
            syncAggregateReloadFields();
            revision++;
            return true;
        }
        if (target == Target.RIGHT) {
            int right = Math.max(0, capacity - rightAmmo);
            if (right == 0) return false;
            clearLeftRel();
            rightRelActive = true; rightRelNeed = right; rightRelCommitted = false;
            rightRelStart = now; rightRelCommit = now + rules.reloadCommitMs(); rightRelEnd = now + rules.reloadDurationMs();
            needLeft = 0; needRight = right; allocation = rules.allocation();
            syncAggregateReloadFields();
            revision++;
            return true;
        }
        int left = Math.max(0, capacity - leftAmmo);
        int right = Math.max(0, capacity - rightAmmo);
        if (left == 0 || right == 0) return false;
        clearLeftRel(); clearRightRel();
        splitReload = false;
        needLeft = left; needRight = right;
        reloadTarget = Target.BOTH; allocation = rules.allocation(); committed = false;
        reloadStartedAt = now; reloadCommitAt = now + rules.reloadCommitMs();
        reloadEndsAt = now + rules.reloadDurationMs(); revision++;
        return true;
    }

    /** Start an independent reload on the opposite side while a single-side reload is already running. */
    public boolean startSecondarySideReload(Rules rules, long now, Side side) {
        java.util.Objects.requireNonNull(side, "side");
        if (extractionFailed || extracting || !rules.reloadConfigured() || isSyncBothActive()) return false;
        if (side == Side.LEFT && leftRelActive || side == Side.RIGHT && rightRelActive) return false;
        int capacity = rules.forMode(mode).capacity();
        int deficit = Math.max(0, capacity - ammo(side));
        if (deficit == 0) return false;
        if (side == Side.LEFT) {
            leftRelActive = true; leftRelNeed = deficit; leftRelCommitted = false;
            leftRelStart = now; leftRelCommit = now + rules.reloadCommitMs(); leftRelEnd = now + rules.reloadDurationMs();
            needLeft = deficit;
        } else {
            rightRelActive = true; rightRelNeed = deficit; rightRelCommitted = false;
            rightRelStart = now; rightRelCommit = now + rules.reloadCommitMs(); rightRelEnd = now + rules.reloadDurationMs();
            needRight = deficit;
        }
        allocation = rules.allocation();
        syncAggregateReloadFields();
        revision++;
        return true;
    }

    /** Reserve provider MUST return the amount actually extracted; called at most once per reload. */
    public boolean tickReload(long now, IntUnaryOperator extractReserve) {
        if (extractionFailed) throw new IllegalStateException("Uncertain reserve extraction; no retry permitted");
        if (extracting || reloadTarget == Target.NONE) return false;
        boolean changed = false;
        if (isSyncBothActive()) {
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
                if (cancelAfterExtraction) { cancelAfterExtraction = false; cancelReload(); return true; }
            }
            if (now >= reloadEndsAt) { reloadTarget = Target.NONE; splitReload = false; reloadStartedAt = reloadCommitAt = reloadEndsAt = 0L; committed = false; revision++; changed = true; }
            return changed;
        }
        if (leftRelActive) {
            if (!leftRelCommitted && now >= leftRelCommit) {
                int needed = leftRelNeed;
                leftRelCommitted = true; extracting = true;
                int obtained;
                try { obtained = extractReserve.applyAsInt(needed); }
                catch (RuntimeException | Error failure) { extractionFailed = true; extracting = false; throw failure; }
                if (obtained < 0 || obtained > needed) { extractionFailed = true; extracting = false; throw new IllegalStateException("Reserve extraction outside requested range"); }
                leftAmmo += obtained;
                extracting = false; changed = true;
                if (cancelAfterExtraction) { cancelAfterExtraction = false; cancelReload(); return true; }
            }
            if (now >= leftRelEnd) {
                clearLeftRel();
                changed = true;
            }
        }
        if (rightRelActive) {
            if (!rightRelCommitted && now >= rightRelCommit) {
                int needed = rightRelNeed;
                rightRelCommitted = true; extracting = true;
                int obtained;
                try { obtained = extractReserve.applyAsInt(needed); }
                catch (RuntimeException | Error failure) { extractionFailed = true; extracting = false; throw failure; }
                if (obtained < 0 || obtained > needed) { extractionFailed = true; extracting = false; throw new IllegalStateException("Reserve extraction outside requested range"); }
                rightAmmo += obtained;
                extracting = false; changed = true;
                if (cancelAfterExtraction) { cancelAfterExtraction = false; cancelReload(); return true; }
            }
            if (now >= rightRelEnd) {
                clearRightRel();
                changed = true;
            }
        }
        if (changed) {
            syncAggregateReloadFields();
            revision++;
        }
        return changed;
    }

    /**
     * Shifts active reload commit/end deadlines without modifying {@code startedAt}, so client
     * reload audio tracks keyed on {@code startedAt} stay continuous without restarting.
     * Positive {@code deltaMs} accelerates (pulls deadlines earlier); negative {@code deltaMs}
     * decelerates (pushes deadlines later).
     */
    public boolean shiftActiveReloadClock(long deltaMs) {
        if (deltaMs == 0L || extractionFailed || extracting || reloadTarget == Target.NONE) return false;
        long clamped = Math.max(-60000L, Math.min(60000L, deltaMs));
        if (isSyncBothActive()) {
            long[] shifted = shiftTrack(reloadStartedAt, reloadCommitAt, reloadEndsAt, committed, clamped);
            if (shifted[0] == reloadCommitAt && shifted[1] == reloadEndsAt) return false;
            reloadCommitAt = shifted[0];
            reloadEndsAt = shifted[1];
            revision++;
            return true;
        }
        boolean changed = false;
        if (leftRelActive) {
            long[] shifted = shiftTrack(leftRelStart, leftRelCommit, leftRelEnd, leftRelCommitted, clamped);
            if (shifted[0] != leftRelCommit || shifted[1] != leftRelEnd) {
                leftRelCommit = shifted[0];
                leftRelEnd = shifted[1];
                changed = true;
            }
        }
        if (rightRelActive) {
            long[] shifted = shiftTrack(rightRelStart, rightRelCommit, rightRelEnd, rightRelCommitted, clamped);
            if (shifted[0] != rightRelCommit || shifted[1] != rightRelEnd) {
                rightRelCommit = shifted[0];
                rightRelEnd = shifted[1];
                changed = true;
            }
        }
        if (changed) {
            syncAggregateReloadFields();
            revision++;
        }
        return changed;
    }

    private static long[] shiftTrack(long start, long commit, long end, boolean isCommitted, long delta) {
        if (delta > 0L) {
            long newEnd = Math.max(start + 1L, end - delta);
            long newCommit = isCommitted ? Math.min(commit, newEnd) : Math.max(start + 1L, Math.min(newEnd, commit - delta));
            return new long[]{newCommit, newEnd};
        }
        long add = -delta;
        long maxEnd = start + 60000L;
        long newEnd = Math.min(maxEnd, end + add);
        long newCommit = isCommitted ? commit : Math.min(newEnd, commit + add);
        return new long[]{newCommit, newEnd};
    }

    public void cancelReload() {
        if (extracting) { cancelAfterExtraction = true; return; }
        if (reloadTarget != Target.NONE || leftRelActive || rightRelActive || splitReload) {
            clearLeftRel();
            clearRightRel();
            splitReload = false;
            reloadTarget = Target.NONE;
            reloadStartedAt = reloadCommitAt = reloadEndsAt = 0L;
            committed = false;
            revision++;
        }
    }

    /** Clears both side magazines after TaCZ drops all native ammo during magazine/ammo-mod refit or unload. */
    public boolean clearAmmo() {
        boolean hadReload = reloadTarget != Target.NONE || leftRelActive || rightRelActive || splitReload;
        cancelReload();
        boolean changed = hadReload || leftAmmo != 0 || rightAmmo != 0;
        if (leftAmmo != 0 || rightAmmo != 0) {
            leftAmmo = 0;
            rightAmmo = 0;
            revision++;
        }
        return changed;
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
