package com.example.taczmeshloader.scorpion;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import com.example.taczmeshloader.util.TmlItemData;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

@EventBusSubscriber(modid = "taczmeshloader")
public final class ScorpionServer {
    static final class Session {
        final ServerPlayer player;
        final ItemStack stack;
        final Item item;
        final int slot;
        final UUID instance, token = UUID.randomUUID();
        final ScorpionConfig.Binding binding;
        final Bolt bolt;
        final NativeControlIdentity identity;
        final ScorpionState state;
        final ShooterDataHolder data;
        final ScorpionRequestGate gate = new ScorpionRequestGate();
        final long[] nativeShot = {-1, -1}, nativePreviousShot = {-1, -1};
        final ScorpionCadence cadence = new ScorpionCadence();
        final long[] triggerEpoch = new long[2];
        int releaseRequired, held, semiConsumed, actionDepth;
        int requestedHeld, pendingAutoReload;
        Target automaticTarget = Target.NONE;
        long automaticModeRevision;
        boolean retryAutoReload, automaticCancelled;
        long lastInput, sentRevision = -1;
        boolean initializing = true, retiring, failed, cancelRequested;
        Throwable failure;
        String reloadSkin = "base";
        Rules reloadRules;
        Session(ServerPlayer player, ItemStack stack, ScorpionConfig.Binding binding, ScorpionState state) {
            this.player = player; this.stack = stack; this.item = stack.getItem(); this.binding = binding; this.state = state;
            // Reject an unrepresentable airborne configuration before any item grant or native write.
            for (Mode mode : Mode.values()) NativeShotPolicy.project(binding.rules().forMode(mode), binding.policy(mode), 0, false, false);
            slot = player.getInventory().selected; UUID saved = ScorpionItems.instance(stack);
            instance = saved == null ? UUID.randomUUID() : saved;
            data = IGunOperator.fromLivingEntity(player).getDataHolder();
            if (((IGun) item).useInventoryAmmo(stack)) throw new IllegalArgumentException("Dual control requires magazine-backed native ammunition");
            bolt = Objects.requireNonNull(binding.source().getBolt(), "Declared source bolt");
            if (bolt != Bolt.OPEN_BOLT && bolt != Bolt.CLOSED_BOLT)
                throw new IllegalArgumentException("Dual control does not implement manual-action bolt ownership");
            identity = new NativeControlIdentity(binding.gunId(), binding.profile(), instance, token);
            Snapshot snapshot = state.snapshot();
            long wallNow = ScorpionClock.nowMillis(), taczNow = ScorpionClock.toTaczMillis(wallNow);
            nativeShot[0] = toNativeShotTimestamp(snapshot.leftShotAt(), wallNow, taczNow, data.baseTimestamp);
            nativeShot[1] = toNativeShotTimestamp(snapshot.rightShotAt(), wallNow, taczNow, data.baseTimestamp);
        }
        ShooterDataHolder holder() { return data; }
        boolean owns() {
            return HOLDERS.get(player.getUUID()) == this && stack.getItem() == item
                    && ScorpionItems.owns(stack, state);
        }
        boolean holderOwned() {
            return owns() && IGunOperator.fromLivingEntity(player).getDataHolder() == data
                    && player.getMainHandItem() == stack && data.currentGunItem != null && data.currentGunItem.get() == stack;
        }
        boolean valid() {
            return !failed && !initializing && !retiring && SESSIONS.get(player.getUUID()) == this && holderOwned()
                    && player.isAlive() && !player.isSpectator() && slot >= 0 && slot <= 8
                    && player.getInventory().selected == slot && ScorpionItems.matchesInstance(stack, instance)
                    && binding.sameSource(ScorpionConfig.inspect(stack).binding());
        }
    }
    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    // Includes initializing, retiring and failed owners, not just action-eligible sessions.
    private static final Map<UUID, Session> HOLDERS = new HashMap<>();
    private record RetirementBarrier(ServerPlayer player, int tick) {}
    private static final Map<UUID, RetirementBarrier> RETIRED_TICK = new HashMap<>();
    private static final Map<UUID, Boolean> TRANSITIONS = new HashMap<>();
    private static final ThreadLocal<Session> ACTION = new ThreadLocal<>();

    private static Session find(LivingEntity shooter, ItemStack stack) {
        Session s = SESSIONS.get(shooter.getUUID());
        return s != null && s.stack == stack && s.valid() ? s : null;
    }
    static boolean enter(Session s) {
        if (!s.valid()) { retire(s); return false; }
        s.actionDepth++; return true;
    }
    static void leave(Session s) {
        if (s.actionDepth <= 0) throw new IllegalStateException("Unbalanced native action");
        s.actionDepth--;
        if (s.actionDepth == 0) {
            if (!s.retiring && !s.valid()) retire(s);
            if (s.retiring) finishRetirement(s);
            else if (s.cancelRequested) finishCancel(s);
        }
    }
    static void poison(Session s, Throwable failure) {
        s.failed = true; s.failure = failure; s.retiring = true;
        SESSIONS.remove(s.player.getUUID(), s); stopTriggers(s);
        // Keep HOLDER and item reservation. Do not retry uncertain physical effects automatically.
    }
    public static boolean actionAllowed(LivingEntity shooter) {
        Session s = ACTION.get(); return s != null && s.player == shooter && s.valid();
    }
    public static boolean fireAllowed(LivingEntity shooter) { return ScorpionScope.belongsTo(shooter); }
    /** For primary's reload/shoot publication mixins; this query grants no ownership. */
    public static boolean holderWriteAllowed(LivingEntity shooter, ItemStack stack) {
        Session s = HOLDERS.get(shooter.getUUID());
        return s != null && s.stack == stack && s.valid();
    }
    /** Captures the exact holder owner before a foreign callback; never grants an item write. */
    public static java.util.function.BooleanSupplier holderPublicationLease(LivingEntity shooter, ItemStack stack) {
        Session owner = HOLDERS.get(shooter.getUUID());
        RetirementBarrier barrier = RETIRED_TICK.get(shooter.getUUID());
        boolean managed = ScorpionItems.isScorpion(stack);
        return () -> HOLDERS.get(shooter.getUUID()) == owner
                && RETIRED_TICK.get(shooter.getUUID()) == barrier
                && (managed ? owner != null && owner.player == shooter && owner.stack == stack && owner.valid()
                    : owner == null && !ScorpionItems.isScorpion(stack));
    }
    /** Freeze even the absence of a Session before native supplier or event callbacks. */
    public static java.util.function.BooleanSupplier holderInvocationLease(LivingEntity shooter, ShooterDataHolder holder) {
        Session owner = HOLDERS.get(shooter.getUUID());
        RetirementBarrier barrier = RETIRED_TICK.get(shooter.getUUID());
        return () -> HOLDERS.get(shooter.getUUID()) == owner
                && RETIRED_TICK.get(shooter.getUUID()) == barrier
                && IGunOperator.fromLivingEntity(shooter).getDataHolder() == holder
                && (owner == null || owner.valid());
    }
    static long toNativeShotTimestamp(long wallShotAt, long wallNow, long taczNow, long baseTimestamp) {
        if (wallShotAt < 0 || wallShotAt > wallNow) return -1;
        long delta = Math.max(-86_400_000L, wallShotAt - wallNow);
        return (taczNow + delta) - baseTimestamp;
    }
    public static void input(ServerPlayer player, ScorpionNetwork.Input m) {
        Session s = SESSIONS.get(player.getUUID());
        if (s == null || s.actionDepth != 0 || !s.valid() || !s.binding.gunId().equals(m.gunId()) || !s.binding.profile().equals(m.profile())
                || m.slot() != s.slot || !s.instance.equals(m.instance()) || !s.token.equals(m.token()) || (m.heldMask() & ~3) != 0) return;
        long now = ScorpionClock.nowMillis();
        if (!s.gate.accept(m.sequence(), m.timestamp(), s.data.baseTimestamp, ScorpionClock.toTaczMillis(now))) return;
        s.requestedHeld = m.heldMask();
        int released = s.held & ~m.heldMask(); s.releaseRequired &= m.heldMask();
        int down = m.heldMask() & ~s.releaseRequired;
        for (Side side : Side.values()) if (((s.held ^ down) & (1 << side.ordinal())) != 0) s.triggerEpoch[side.ordinal()]++;
        s.semiConsumed &= ~released; s.held = down; s.lastInput = now; s.cadence.held(down, now);
        if (!enter(s)) return;
        Session previous = ACTION.get(); ACTION.set(s);
        try {
            switch (m.action()) {
                case HELD, FIRE_LEFT, FIRE_RIGHT -> { } // Packets cannot spend server due slots.
                case RELOAD -> IGunOperator.fromLivingEntity(player).reload();
                case MODE -> { if (!s.state.snapshot().reloading()) IGunOperator.fromLivingEntity(player).fireSelect(); }
                case CANCEL -> { stopTriggers(s); IGunOperator.fromLivingEntity(player).cancelReload(); }
            }
        } catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
        finally {
            if (previous == null) ACTION.remove(); else ACTION.set(previous);
            try { if (s.owns() && !ScorpionItems.saveOwned(s.stack, s.state)) throw new IllegalStateException("Input save lost ownership"); }
            catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
            finally { leave(s); }
        }
        sync(s);
    }
    public static boolean startReload(LivingEntity shooter, ItemStack stack) {
        Session s = find(shooter, stack);
        if (s == null || !actionAllowed(shooter)) return false;
        String skin = skin(stack); Rules rules = s.binding.rules();
        Target target = requestedReloadTarget(s);
        Rules timing = s.binding.reloadRules(skin, s.state.snapshot().mode(), target);
        if (target == Target.NONE || timing == null || !s.state.startReload(timing, ScorpionClock.nowMillis(), target)) return false;
        if (s.binding.control().singleSideAutoReload() && target != Target.BOTH) stopReloadSide(s, target);
        else stopTriggers(s); s.reloadSkin = skin; s.reloadRules = timing; return true;
    }
    public static boolean canReload(LivingEntity shooter, ItemStack stack) {
        Session s = find(shooter, stack);
        if (s == null || s.state.snapshot().reloading()) return false;
        Target target = requestedReloadTarget(s);
        if (target == Target.NONE || s.binding.reloadRules(skin(stack), s.state.snapshot().mode(), target) == null) return false;
        if (!enter(s)) return false;
        boolean allowed;
        try {
            ModernKineticGunScriptAPI api = api(s);
            allowed = !api.useInventoryAmmo() && (!api.isReloadingNeedConsumeAmmo() || api.hasAmmoToConsume());
        } finally { leave(s); }
        return allowed && s.valid();
    }
    public static ReloadState tickReload(LivingEntity shooter, ItemStack stack) {
        Session s = find(shooter, stack);
        if (s == null || s.actionDepth != 0 || !enter(s)) return new ReloadState();
        ReloadState result = new ReloadState();
        try {
            ModernKineticGunScriptAPI api = api(s); long now = ScorpionClock.nowMillis();
            // Depth covers the *whole* extraction call and State's subsequent accounting.
            s.state.tickReload(now, needed -> api.isReloadingNeedConsumeAmmo() ? api.consumeAmmoFromPlayer(needed) : needed);
            if (!s.owns() || !ScorpionItems.saveOwned(stack, s.state)) throw new IllegalStateException("Reload save lost ownership");
            Snapshot snapshot = s.state.snapshot();
            if (s.valid() && s.holderOwned() && snapshot.reloading()) {
                result.setStateType(snapshot.reloadCommitted() ? ReloadState.StateType.TACTICAL_RELOAD_FINISHING : ReloadState.StateType.TACTICAL_RELOAD_FEEDING);
                result.setCountDown(Math.max(0, (snapshot.reloadCommitted() ? snapshot.reloadEndsAt() : snapshot.reloadCommitAt()) - now));
            } else if (s.valid() && !snapshot.reloading() && s.binding.control().singleSideAutoReload()) {
                // Re-arm any held trigger side so continuous alternating fire resumes cleanly without re-pressing.
                int resumed = s.requestedHeld & ~s.releaseRequired;
                if (resumed != s.held) {
                    s.held = resumed;
                    s.cadence.held(resumed, now);
                }
            }
        } catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
        finally { leave(s); }
        sync(s);
        return s.valid() ? result : new ReloadState();
    }
    public static void cancelReload(LivingEntity shooter, ItemStack stack) {
        Session s = HOLDERS.get(shooter.getUUID());
        if (s == null || s.stack != stack || !s.owns()) return;
        stopTriggers(s); s.cancelRequested = true;
        if (s.actionDepth == 0 && !s.retiring) finishCancel(s);
    }
    private static void finishCancel(Session s) {
        if (!s.owns() || s.actionDepth != 0) return;
        try {
            s.state.cancelReload(); s.cancelRequested = false;
            clearReloadHolder(s);
            if (!ScorpionItems.saveOwned(s.stack, s.state)) throw new IllegalStateException("Cancel save lost ownership");
        } catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
    }
    private static void clearReloadHolder(Session s) {
        if (s.holderOwned() || (s.stack.isEmpty()
                && IGunOperator.fromLivingEntity(s.player).getDataHolder() == s.data
                && (s.data.currentGunItem == null || s.data.currentGunItem.get() == s.stack || s.data.currentGunItem.get().isEmpty()))) {
            s.data.reloadTimestamp = -1; s.data.reloadStateType = ReloadState.StateType.NOT_RELOADING;
        }
    }
    public static boolean switchMode(ItemStack stack) {
        Session s = ACTION.get();
        if (s == null || s.stack != stack || !s.valid() || !s.state.toggleMode(ScorpionClock.nowMillis())) return false;
        stopTriggers(s); setNativeMode(s); return true;
    }
    private static void setNativeMode(Session s) {
        if (!s.owns()) throw new IllegalStateException("Native mode ownership lost");
        ((IGun) s.item).setFireMode(s.stack, s.binding.control().nativeClientAutomatic(s.state.snapshot().mode()) ? FireMode.AUTO : FireMode.SEMI);
    }
    private static ModernKineticGunScriptAPI api(Session s) {
        ModernKineticGunScriptAPI api = new ModernKineticGunScriptAPI();
        api.setItemStack(s.stack); api.setShooter(s.player); api.setDataHolder(s.data); return api;
    }
    static void sync(Session s) {
        if (s.actionDepth != 0 || !s.valid()) return;
        Snapshot snapshot = s.state.snapshot(); String skin = skin(s.stack);
        ScorpionNetwork.sendToTrackingAndSelf(s.player,
                new ScorpionNetwork.State(s.player.getId(), s.player.getUUID(), s.slot, s.instance, s.token, s.gate.lastSequence(),
                        ScorpionClock.nowMillis(), snapshot, snapshot.reloading() && s.reloadRules != null ? s.reloadRules : s.binding.rules(),
                        skin, snapshot.reloading() ? s.reloadSkin : skin, s.binding.gunId(), s.binding.profile(),
                        s.binding.control().nativeClientAutomatic(Mode.SMG), s.binding.control().nativeClientAutomatic(Mode.SHOTGUN)));
        s.sentRevision = snapshot.revision();
    }
    private static String skin(ItemStack stack) {
        net.minecraft.nbt.CompoundTag meshTag = TmlItemData.getTag(stack);
        String skin = meshTag != null ? meshTag.getString("MeshSkin") : "";
        return skin.isBlank() || skin.length() > 64 ? "base" : skin;
    }
    private static void stopTriggers(Session s) {
        s.pendingAutoReload = 0; s.requestedHeld = 0;
        if (s.automaticTarget != Target.NONE) s.automaticCancelled = true;
        s.releaseRequired |= s.held; s.held = s.semiConsumed = 0; s.cadence.clear(); s.triggerEpoch[0]++; s.triggerEpoch[1]++;
    }
    private static Target requestedReloadTarget(Session s) {
        if (s.automaticTarget == Target.NONE) return s.state.reloadTarget(s.binding.rules());
        if (s.automaticCancelled || s.cancelRequested || !s.binding.control().singleSideAutoReload()
                || s.state.snapshot().modeChangedRevision() != s.automaticModeRevision) return Target.NONE;
        if (s.automaticTarget == Target.BOTH) {
            return s.state.ammo(Side.LEFT) == 0 && s.state.ammo(Side.RIGHT) == 0 ? Target.BOTH : Target.NONE;
        }
        Side side = s.automaticTarget == Target.LEFT ? Side.LEFT : Side.RIGHT;
        return s.state.ammo(side) == 0 ? s.automaticTarget : Target.NONE;
    }
    private static void stopReloadSide(Session s, Target target) {
        int index = target == Target.LEFT ? 0 : 1, bit = 1 << index;
        if (!s.binding.control().singleSideAutoReload()) {
            s.releaseRequired |= s.held & bit;
        }
        s.held &= ~bit; s.semiConsumed &= ~bit;
        s.triggerEpoch[index]++; s.cadence.held(s.held, ScorpionClock.nowMillis());
    }
    static void confirmedShot(Session s, Side side, int inputMask, boolean consumes, int before, int after) {
        if (!s.valid() || s.cancelRequested) return;
        Target target = NativeSingleSideReload.afterConfirmedShot(s.binding.control().singleSideAutoReload(),
                inputMask, side, consumes, before, after);
        if (target != Target.NONE) s.pendingAutoReload |= 1 << side.ordinal();
    }
    /** Adjust only the automatic target's native cooldown, without modifying holder timestamps. */
    public static long automaticReloadCooldown(LivingEntity shooter, ShooterDataHolder holder, long original) {
        Session s = ACTION.get();
        if (s == null || s.player != shooter || s.data != holder || s.automaticTarget == Target.NONE) return original;
        if (!s.valid() || requestedReloadTarget(s) == Target.NONE) return -1;
        if (original < 0) return original;
        long refShot = s.automaticTarget == Target.BOTH
                ? Math.max(s.nativeShot[0], s.nativeShot[1])
                : s.nativeShot[(s.automaticTarget == Target.LEFT ? Side.LEFT : Side.RIGHT).ordinal()];
        long value = refShot < 0 ? 0L : NativeSingleSideReload.cooldown(original, holder.shootTimestamp, refShot);
        s.retryAutoReload = value > 0;
        return value;
    }
    static boolean shouldWaitForOtherSideEmpty(int requestedHeld, Side emptySide,
                                               int otherAmmo, int ammoCost, long intervalMs,
                                               long emptiedAt, long otherShotAt, long now) {
        if (otherAmmo <= 0 || otherAmmo > ammoCost || emptiedAt < 0 || now < emptiedAt) return false;
        int otherBit = 1 << (emptySide == Side.LEFT ? Side.RIGHT.ordinal() : Side.LEFT.ordinal());
        long grace = Math.max(120L, Math.min(intervalMs / 2L, 250L));
        long window = intervalMs + grace;
        boolean otherHeld = (requestedHeld & otherBit) != 0;
        boolean recentTandem = otherShotAt >= 0 && Math.abs(emptiedAt - otherShotAt) <= window;
        if (!otherHeld && !recentTandem) return false;
        long anchor = otherShotAt >= 0 ? Math.max(emptiedAt, otherShotAt) : emptiedAt;
        return now - anchor < window;
    }
    private static void tryAutomaticReload(Session s) {
        if (!s.valid() || s.actionDepth != 0 || s.state.snapshot().reloading() || s.data.reloadStateType.isReloading()
                || !s.binding.control().singleSideAutoReload()) return;
        if (s.pendingAutoReload == 0) {
            ModernKineticGunScriptAPI checkApi = api(s);
            boolean hasReserve = !checkApi.useInventoryAmmo()
                    && (!checkApi.isReloadingNeedConsumeAmmo() || checkApi.hasAmmoToConsume());
            if (hasReserve) {
                for (Side side : Side.values()) {
                    int bit = 1 << side.ordinal();
                    if ((s.requestedHeld & bit) != 0 && s.state.ammo(side) == 0) {
                        s.pendingAutoReload |= bit;
                    }
                }
            }
            if (s.pendingAutoReload == 0) return;
        }
        boolean leftEmpty = s.state.ammo(Side.LEFT) == 0;
        boolean rightEmpty = s.state.ammo(Side.RIGHT) == 0;
        Target autoTarget;
        int retryBits;
        if (leftEmpty && rightEmpty) {
            s.pendingAutoReload = 0;
            autoTarget = Target.BOTH;
            retryBits = 3;
        } else {
            Side side = (s.pendingAutoReload & 1) != 0 ? Side.LEFT : Side.RIGHT;
            int bit = 1 << side.ordinal();
            s.pendingAutoReload &= ~bit;
            if (s.state.ammo(side) != 0) return;
            Side other = side == Side.LEFT ? Side.RIGHT : Side.LEFT;
            Snapshot snap = s.state.snapshot();
            ModeSpec spec = s.binding.rules().forMode(snap.mode());
            long now = ScorpionClock.nowMillis();
            if (shouldWaitForOtherSideEmpty(s.requestedHeld, side, snap.ammo(other), spec.ammoCost(),
                    spec.intervalMs(), snap.shotAt(side), snap.shotAt(other), now)) {
                s.pendingAutoReload |= bit;
                return;
            }
            autoTarget = side == Side.LEFT ? Target.LEFT : Target.RIGHT;
            retryBits = bit;
        }
        if (!enter(s)) return;
        Session previous = ACTION.get(); ACTION.set(s);
        s.automaticTarget = autoTarget;
        s.automaticModeRevision = s.state.snapshot().modeChangedRevision();
        s.retryAutoReload = s.automaticCancelled = false;
        try { IGunOperator.fromLivingEntity(s.player).reload(); }
        catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
        finally {
            if (s.retryAutoReload && s.valid() && requestedReloadTarget(s) != Target.NONE)
                s.pendingAutoReload |= retryBits;
            s.automaticTarget = Target.NONE; s.retryAutoReload = s.automaticCancelled = false;
            if (previous == null) ACTION.remove(); else ACTION.set(previous);
            try {
                if (s.owns() && !ScorpionItems.saveOwned(s.stack, s.state)) throw new IllegalStateException("Automatic reload save lost ownership");
            } catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
            finally { leave(s); }
        }
        sync(s);
    }
    private static boolean fireDue(Session s, Side side, Rules rules, long due) {
        int bit = 1 << side.ordinal(); long now = ScorpionClock.nowMillis(), epoch = s.triggerEpoch[side.ordinal()];
        if (!s.valid() || s.actionDepth != 0 || (s.held & bit) == 0 || now < due || now - due > ScorpionCadence.MAX_LAG_MS) return false;
        var operator = IGunOperator.fromLivingEntity(s.player);
        if (!s.state.canShoot(side, rules, s.binding.policy(s.state.snapshot().mode()), due, operator.consumesAmmoOrNot(), s.player.onGround(), s.binding.control().singleSideAutoReload())) return false;
        long serial = s.state.snapshot().shots(side);
        ScorpionScope.shoot(s, side, rules, due,
                () -> {
                    long cur = ScorpionClock.nowMillis();
                    return s.triggerEpoch[side.ordinal()] == epoch && (s.held & bit) != 0 && s.lastInput <= cur
                            && cur - s.lastInput <= 1000;
                },
                () -> {
                    long taczDue = ScorpionClock.toTaczMillis(due);
                    return operator.shoot(s.player::getXRot, s.player::getYRot, taczDue - s.data.baseTimestamp, 0f);
                });
        if (s.state.snapshot().shots(side) == serial) return false;
        sync(s); return true;
    }
    private static void retire(Session s) {
        if (s == null || HOLDERS.get(s.player.getUUID()) != s) return;
        s.retiring = true; SESSIONS.remove(s.player.getUUID(), s); stopTriggers(s);
        if (s.actionDepth == 0 && !s.initializing && !s.failed) finishRetirement(s);
    }
    private static void finishRetirement(Session s) {
        if (!s.retiring || s.failed || s.initializing || s.actionDepth != 0 || HOLDERS.get(s.player.getUUID()) != s) return;
        try {
            s.state.cancelReload(); clearReloadHolder(s);
            if (s.owns()) {
                boolean absent = ScorpionConfig.inspect(s.stack).status() == ScorpionConfig.Status.ABSENT;
                ScorpionItems.release(s.stack, s.state, absent);
            } else {
                // Physical item may already be emptied/replaced (e.g. Q-drop splits NBT copy before shrinking count to 0).
                ScorpionItems.evictDisowned(s.stack, s.state);
            }
            // Even synchronous reentrant ticks in the caller's remaining native code cannot rebind this tick.
            RETIRED_TICK.put(s.player.getUUID(), new RetirementBarrier(s.player, s.player.tickCount)); HOLDERS.remove(s.player.getUUID(), s);
        } catch (RuntimeException | Error failure) { poison(s, failure); throw failure; }
    }
    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID(); if (TRANSITIONS.containsKey(id)) return;
        Session owner = HOLDERS.get(id);
        if (owner != null) {
            if (owner.failed || owner.initializing) return;
            if (!owner.valid()) { retire(owner); return; }
            if (owner.actionDepth != 0) return;
        } else {
            RetirementBarrier barrier = RETIRED_TICK.get(id);
            if (barrier != null && barrier.player() == player && player.tickCount <= barrier.tick()) return;
            RETIRED_TICK.remove(id);
            ItemStack stack = player.getMainHandItem();
            ShooterDataHolder holder = IGunOperator.fromLivingEntity(player).getDataHolder();
            if (!player.isAlive() || player.isSpectator() || player.getInventory().selected < 0 || player.getInventory().selected > 8
                    || holder.currentGunItem == null || holder.currentGunItem.get() != stack) return;
            TRANSITIONS.put(id, true);
            try {
                ScorpionConfig.Resolution resolution = ScorpionConfig.inspect(stack);
                if (resolution.status() == ScorpionConfig.Status.ABSENT) { ScorpionItems.handoffUnowned(stack); return; }
                if (resolution.status() != ScorpionConfig.Status.VALID) return;
                ScorpionConfig.Binding binding = resolution.binding();
                ScorpionState state = ScorpionItems.prepare(stack, binding);
                owner = new Session(player, stack, binding, state); HOLDERS.put(id, owner); owner.actionDepth = 1;
                try {
                    ScorpionItems.acquire(stack, binding, owner.instance, owner.token, state);
                    setNativeMode(owner); owner.initializing = false; SESSIONS.put(id, owner);
                } catch (RuntimeException | Error failure) { owner.initializing = false; poison(owner, failure); throw failure; }
                finally { leave(owner); }
            } finally { TRANSITIONS.remove(id); }
            if (owner == null || !owner.valid()) return;
            sync(owner);
        }
        long now = ScorpionClock.nowMillis();
        if (now < owner.lastInput || now - owner.lastInput > 1000) stopTriggers(owner);
        Session current = owner; Rules rules = owner.binding.rules();
        owner.cadence.tick(player.tickCount, now, rules, owner.state.snapshot(), (side, due) -> fireDue(current, side, rules, due));
        if (!owner.valid()) return;
        tryAutomaticReload(owner);
        if (!owner.valid()) return;
        if (player.tickCount % 10 == 0 || owner.sentRevision != owner.state.snapshot().revision()) sync(owner);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        Session s = HOLDERS.get(event.getEntity().getUUID()); if (s != null) retire(s);
        if (s == null || !HOLDERS.containsKey(s.player.getUUID())) RETIRED_TICK.remove(event.getEntity().getUUID());
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) { drainRetirements(); }
    private static void drainRetirements() {
        Throwable first = null;
        for (Session s : new java.util.ArrayList<>(HOLDERS.values())) {
            try { retire(s); }
            catch (RuntimeException | Error failure) {
                if (first == null) first = failure; else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof RuntimeException runtime) throw runtime;
        if (first instanceof Error error) throw error;
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        drainRetirements();
        RETIRED_TICK.clear();
        // Pending/failed owners are intentionally retained; never clear a live action's ThreadLocal.
    }
    private ScorpionServer() {}
}
