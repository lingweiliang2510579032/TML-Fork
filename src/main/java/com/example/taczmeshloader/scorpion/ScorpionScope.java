package com.example.taczmeshloader.scorpion;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** A frozen shot owns one bounded projection; a delayed callback must reacquire action admission. */
public final class ScorpionScope {
    private static final ThreadLocal<Shot> CURRENT = new ThreadLocal<>();
    private static final class Shot {
        final ScorpionServer.Session session;
        final Side side;
        final Rules rules;
        final Mode mode;
        final NativeDualControl.ModePolicy policy;
        final NativeShotPolicy.Projection projection;
        final NativeProjectileOrigin origin;
        final int preparedAmmo, inputMask;
        final long preparedSerial, modeChangedRevision, due;
        final boolean consume;
        final BooleanSupplier lease;
        boolean fired, executed;
        Shot(ScorpionServer.Session session, Side side, Rules rules, long due, BooleanSupplier lease) {
            this.session = session; this.side = side; this.rules = rules; this.due = due; this.lease = lease;
            Snapshot snapshot = session.state.snapshot(); mode = snapshot.mode();
            inputMask = session.requestedHeld; preparedAmmo = snapshot.ammo(side); preparedSerial = snapshot.shots(side); modeChangedRevision = snapshot.modeChangedRevision();
            consume = IGunOperator.fromLivingEntity(session.player).consumesAmmoOrNot();
            policy = session.binding.policy(mode);
            projection = NativeShotPolicy.project(rules.forMode(mode), policy, preparedAmmo, consume, session.player.onGround());
            origin = new NativeProjectileOrigin(session.identity, side, mode);
        }
    }
    static <T> T shoot(ScorpionServer.Session session, Side side, Rules rules, Supplier<T> action) {
        return shoot(session, side, rules, -1, () -> true, action);
    }
    static <T> T shoot(ScorpionServer.Session session, Side side, Rules rules, long due, BooleanSupplier lease, Supplier<T> action) {
        if (!ScorpionConfig.isDerivedFiringRules(rules, session.binding)) {
            throw new IllegalArgumentException("Shot rules must be the frozen binding rules");
        }
        if (!session.valid() || session.actionDepth != 0) return null;
        Shot shot = new Shot(session, side, rules, due, lease);
        return shot.projection.ammoEligible() ? projected(shot, action) : null;
    }
    private static <T> T projected(Shot shot, Supplier<T> action) {
        Shot previous = CURRENT.get(); ScorpionServer.Session s = shot.session;
        if (previous == shot) return s.actionDepth > 0 && s.owns() && s.holderOwned() ? action.get() : null;
        // A second independent projection inside the same holder would expose a half-projected magazine.
        if (previous != null || s.actionDepth != 0 || !ScorpionServer.enter(s)) return null;
        ShooterDataHolder holder = s.holder();
        long oldTime = holder.shootTimestamp, oldLast = holder.lastShootTimestamp; float oldCharge = holder.chargeProgress;
        CURRENT.set(shot);
        try {
            if (!s.holderOwned()) throw new IllegalStateException("Projection holder ownership lost");
            // Non-consuming native code still requires a nonempty temporary magazine. Never a ledger credit.
            setTotal(shot, shot.consume ? shot.preparedAmmo : Math.max(1, shot.preparedAmmo));
            if (!s.holderOwned()) throw new IllegalStateException("Projection timestamp ownership lost");
            holder.shootTimestamp = s.nativeShot[shot.side.ordinal()];
            holder.lastShootTimestamp = s.nativePreviousShot[shot.side.ordinal()];
            return action.get();
        } catch (RuntimeException | Error failure) { ScorpionServer.poison(s, failure); throw failure; }
        finally {
            try {
                // Changing the main hand/native current item ends holder permission, not original-item save permission.
                if (s.holderOwned()) {
                    s.nativeShot[shot.side.ordinal()] = holder.shootTimestamp;
                    s.nativePreviousShot[shot.side.ordinal()] = holder.lastShootTimestamp;
                    holder.shootTimestamp = Math.max(oldTime, Math.max(s.nativeShot[0], s.nativeShot[1]));
                    holder.lastShootTimestamp = oldLast; holder.chargeProgress = oldCharge;
                }
                if (s.owns() && !ScorpionItems.saveOwned(s.stack, s.state)) throw new IllegalStateException("Projection save lost ownership");
            } catch (RuntimeException | Error failure) { ScorpionServer.poison(s, failure); throw failure; }
            finally {
                if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
                ScorpionServer.leave(s);
            }
        }
    }
    private static int total(ScorpionServer.Session s) {
        if (!s.owns()) throw new IllegalStateException("Native read ownership lost");
        IGun gun = (IGun) s.item;
        int magazine = gun.getCurrentAmmoCount(s.stack);
        long count = (long) magazine + (gun.hasBulletInBarrel(s.stack) ? 1 : 0);
        if (magazine < 0 || count > 40000) throw new IllegalStateException("Invalid projected native total");
        return (int) count;
    }
    private static void setTotal(Shot shot, int amount) {
        ScorpionServer.Session s = shot.session;
        ScorpionItems.project(s.stack, s.state, amount, s.bolt == Bolt.CLOSED_BOLT && amount > 0);
    }
    public static boolean belongsTo(LivingEntity shooter) {
        Shot shot = CURRENT.get();
        return shot != null && shot.session.player == shooter && shot.session.actionDepth > 0
                && shot.session.owns() && shot.session.holderOwned();
    }
    public static boolean independentFireDuringReload(LivingEntity shooter) {
        Shot shot = CURRENT.get();
        if (shot == null || !belongsTo(shooter) || !shot.session.valid()
                || !shot.session.binding.control().singleSideAutoReload()) return false;
        Target target = shot.session.state.snapshot().reloadTarget();
        return target == Target.LEFT && shot.side == Side.RIGHT || target == Target.RIGHT && shot.side == Side.LEFT;
    }
    public static Side currentSide() { Shot shot = CURRENT.get(); return shot == null ? null : shot.side; }
    /** Frozen birth metadata only. Neither persistence permission nor current server qualification. */
    public static NativeProjectileOrigin origin() { Shot shot = CURRENT.get(); return shot == null ? null : shot.origin; }
    public static ModeSpec spec(ItemStack stack) {
        Shot shot = CURRENT.get();
        return shot != null && shot.session.stack == stack && shot.session.owns() ? shot.rules.forMode(shot.mode) : null;
    }
    public static boolean externalConsumeAllowed(ItemStack stack) {
        Shot shot = CURRENT.get();
        return shot != null && shot.session.stack == stack && shot.session.owns()
                && shot.session.binding.control().externalAmmoHooks().allowsExternalConsumeOverride();
    }
    public static void nativeFireEvent(boolean cancelled) {
        Shot shot = CURRENT.get(); if (shot != null && !cancelled) shot.fired = true;
    }
    public static BooleanSupplier capture(BooleanSupplier original) {
        Shot shot = CURRENT.get(); if (shot == null) return original;
        return () -> {
            var s = shot.session; boolean consume = IGunOperator.fromLivingEntity(s.player).consumesAmmoOrNot();
            long now = ScorpionClock.nowMillis(), fireTime = shot.due < 0 ? now : shot.due;
            Snapshot snapshot = s.state.snapshot();
            if (shot.executed || !s.valid() || !shot.lease.getAsBoolean()
                    || (CURRENT.get() != shot && s.actionDepth != 0)
                    || (shot.due >= 0 && (now < shot.due || now - shot.due > ScorpionCadence.MAX_LAG_MS))
                    || snapshot.mode() != shot.mode || consume != shot.consume || snapshot.shots(shot.side) != shot.preparedSerial
                    || snapshot.modeChangedRevision() != shot.modeChangedRevision || snapshot.ammo(shot.side) != shot.preparedAmmo
                    || !s.state.canShoot(shot.side, shot.rules, shot.policy, fireTime, consume, s.player.onGround(), s.binding.control().singleSideAutoReload())) return false;
            shot.executed = true;
            projected(shot, () -> {
                int before = total(s); boolean completed = false; shot.fired = false;
                try { completed = original.getAsBoolean(); return false; }
                finally {
                    // Qualification may already be retired; the exact old state still owns this bounded action.
                    if (!s.owns()) throw new IllegalStateException("Shot accounting ownership lost");
                    int after = total(s);
                    boolean externalAllowed = s.binding.control().externalAmmoHooks().allowsExternalShotDelta();
                    if (shot.fired && (completed || after < before)) {
                        if (externalAllowed) {
                            int cap = ScorpionConfig.effectiveRules(s.stack, s.binding).forMode(shot.mode).capacity();
                            int delta = after - before;
                            int remaining;
                            boolean spentRound;
                            if (delta == -1 && consume) {
                                remaining = Math.max(0, shot.preparedAmmo - shot.projection.ammoCost());
                                spentRound = true;
                            } else if (delta < -1 && consume) {
                                remaining = Math.max(0, shot.preparedAmmo + delta);
                                spentRound = true;
                            } else if (delta > 0) {
                                remaining = Math.min(cap, shot.preparedAmmo + delta);
                                spentRound = false;
                            } else {
                                remaining = shot.preparedAmmo;
                                spentRound = false;
                            }
                            s.state.recordExternalShotOutcome(shot.side, remaining, cap, fireTime);
                            setTotal(shot, remaining);
                            ScorpionServer.confirmedShot(s, shot.side, shot.inputMask, spentRound, shot.preparedAmmo, remaining);
                        } else {
                            if (consume && after != before - 1) throw new IllegalStateException("Native callback did not consume exactly one round");
                            if (!consume && after != before) throw new IllegalStateException("Non-consuming native callback spent ammunition");
                            int remaining = consume ? shot.preparedAmmo - shot.projection.ammoCost() : shot.preparedAmmo;
                            s.state.recordNativeShot(shot.side, remaining, fireTime);
                            setTotal(shot, remaining);
                            ScorpionServer.confirmedShot(s, shot.side, shot.inputMask, consume, shot.preparedAmmo, remaining);
                        }
                    } else if (after != before && !externalAllowed) {
                        throw new IllegalStateException("Native ammunition changed without a confirmed shot");
                    }
                }
            });
            return false; // One actual callback only; no native burst retry.
        };
    }
    public static Object property(ItemStack stack, String id, Class<?> type, Object original) {
        if (spec(stack) == null) return original;
        Shot shot = CURRENT.get();
        if (id.equals("bullet_amount") && type == Integer.class) return shot.projection.pellets();
        if (id.equals("burst_count") && type == Integer.class) return 1;
        if (id.equals("burst_shoot_interval") && type == Long.class) return 1L;
        if (id.equals("inaccuracy") && type == Float.class) return shot.projection.spread();
        return original;
    }
    private ScorpionScope() {}
}
