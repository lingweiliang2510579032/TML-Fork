package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.util.TmlItemData;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.modifier.custom.RpmModifier;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Detached candidate. GunData must be replaced on reload, never edited in place.
 * Declaration validity is not permission to acquire a session or write ammunition.
 */
public final class ScorpionConfig {
    public static final double MIN_TIME_SCALE = 0.20;
    public static final double MAX_TIME_SCALE = 5.0;
    public static final long MIN_SCALED_INTERVAL_MS = 10L;
    public static final long MAX_SCALED_INTERVAL_MS = 60000L;

    public enum Status { ABSENT, INVALID, VALID }
    public enum Failure { INVALID_DECLARATION, UNREPRESENTABLE_SPREAD, INVALID_GUN_ID }

    public record Resolution(Status status, Binding binding, Failure failure) {
        public Resolution {
            Objects.requireNonNull(status, "status");
            if ((status == Status.VALID) != (binding != null)
                    || (status == Status.INVALID) != (failure != null)) {
                throw new IllegalArgumentException("Inconsistent native control resolution");
            }
        }
        public boolean managed() { return status != Status.ABSENT; }
    }

    private record Cached(WeakReference<GunData> source, NativeDualControl control, Failure failure) {}
    private static final Map<GunData, Cached> CACHE = new WeakHashMap<>();
    private static final Resolution ABSENT = new Resolution(Status.ABSENT, null, null);

    public record Binding(ResourceLocation gunId, GunData source, NativeDualControl control) {
        public Binding {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(control, "control");
            if (!transportable(gunId) || control.profile().length() > NativeControlIdentity.MAX_ID_LENGTH) {
                throw new IllegalArgumentException("Nontransportable native control binding");
            }
        }
        public String profile() { return control.profile(); }
        public Rules rules() { return control.rules(); }
        public NativeDualControl.ModePolicy policy(Mode mode) { return control.policy(mode); }
        public Rules reloadRules(String skin, Mode mode, Target target) {
            var timing = control.reloadTiming(skin, mode, target);
            if (timing == null) return null;
            Rules firing = rules();
            return new Rules(firing.smg(), firing.shotgun(), timing.commitMs(), timing.durationMs(), firing.allocation());
        }
        public boolean sameSource(Binding other) {
            return other != null && source == other.source && gunId.equals(other.gunId)
                    && profile().equals(other.profile());
        }
    }

    /** Tagged standard TaCZ accessors only; arbitrary custom getters are not sandboxed. */
    public static Resolution inspect(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun gun) || !TmlItemData.hasTag(stack)) return ABSENT;
        ResourceLocation gunId = gun.getGunId(stack);
        if (gunId == null) return ABSENT;
        GunData source = TimelessAPI.getCommonGunIndex(gunId).map(index -> index.getGunData()).orElse(null);
        return fromSource(gunId, source);
    }

    /** Registry-independent descriptor entry point. This does not grant item/session ownership. */
    public static Resolution fromSource(ResourceLocation gunId, GunData source) {
        if (source == null) return ABSENT;
        Map<String, Object> parameters = source.getScriptParam();
        if (parameters == null || !parameters.containsKey("tml_dual_control")) return ABSENT;
        if (!transportable(gunId)) return new Resolution(Status.INVALID, null, Failure.INVALID_GUN_ID);
        Cached cached = parsed(source, parameters);
        if (cached.failure() != null) return new Resolution(Status.INVALID, null, cached.failure());
        return new Resolution(Status.VALID, new Binding(gunId, source, cached.control()), null);
    }

    /** Invalid declarations remain managed, so callers cannot turn a parse error into ordinary fire. */
    public static boolean declared(ItemStack stack) { return inspect(stack).managed(); }

    /** Compatibility convenience for callers that distinguish absence from rejected definitions. */
    public static Binding resolve(ItemStack stack) {
        Resolution result = inspect(stack);
        if (result.status() == Status.INVALID) {
            throw new IllegalArgumentException("Invalid native control declaration: " + result.failure().name());
        }
        return result.binding();
    }

    private static boolean transportable(ResourceLocation gunId) {
        return gunId != null && !gunId.getPath().isEmpty()
                && gunId.toString().length() <= NativeControlIdentity.MAX_ID_LENGTH;
    }

    private static synchronized Cached parsed(GunData source, Map<String, Object> parameters) {
        Cached cached = CACHE.get(source);
        if (cached != null && cached.source().get() == source) return cached;
        NativeDualControl control = null;
        Failure failure = null;
        try {
            control = NativeDualControl.read(parameters);
            if (control == null || control.profile().length() > NativeControlIdentity.MAX_ID_LENGTH) {
                failure = Failure.INVALID_DECLARATION;
            }
        } catch (IllegalArgumentException malformed) {
            failure = Failure.INVALID_DECLARATION;
        }
        if (failure == null) {
            try {
                for (Mode mode : Mode.values()) {
                    NativeShotPolicy.project(control.rules().forMode(mode), control.policy(mode), 0, true, false);
                }
            } catch (NativeShotPolicy.SpreadRepresentationException unrepresentable) {
                failure = Failure.UNREPRESENTABLE_SPREAD;
            }
        }
        cached = new Cached(new WeakReference<>(source), failure == null ? control : null, failure);
        CACHE.put(source, cached);
        return cached;
    }

    /** Scales a single side's capacity proportionally with TaCZ extended magazine attachments. */
    public static int scaleCapacity(int baseSideCapacity, int baseTotalAmmo, int effectiveTotalAmmo) {
        if (baseTotalAmmo <= 0 || effectiveTotalAmmo <= 0 || effectiveTotalAmmo == baseTotalAmmo) {
            return baseSideCapacity;
        }
        int scaled = Math.round((float) baseSideCapacity * ((float) effectiveTotalAmmo / (float) baseTotalAmmo));
        return Math.max(1, Math.min(10000, scaled));
    }

    /** Returns Rules with SMG/SHOTGUN side capacities scaled for the currently installed extended mag. */
    public static Rules effectiveRules(ItemStack stack, Binding binding) {
        Rules base = binding.rules();
        int baseTotal = binding.source().getAmmoAmount();
        int extTotal = com.tacz.guns.util.AttachmentDataUtils.getAmmoCountWithAttachment(stack, binding.source());
        if (baseTotal <= 0 || extTotal <= 0 || extTotal == baseTotal) {
            return base;
        }
        ModeSpec smg = base.smg();
        ModeSpec sg = base.shotgun();
        int smgCap = Math.max(smg.ammoCost(), scaleCapacity(smg.capacity(), baseTotal, extTotal));
        int sgCap = Math.max(sg.ammoCost(), scaleCapacity(sg.capacity(), baseTotal, extTotal));
        if (smgCap == smg.capacity() && sgCap == sg.capacity()) {
            return base;
        }
        ModeSpec smgScaled = new ModeSpec(smgCap, smg.intervalMs(), smg.pellets(), smg.ammoCost(),
                smg.spread(), smg.damageMultiplier(), smg.automatic(), smg.damageAdjust());
        ModeSpec sgScaled = new ModeSpec(sgCap, sg.intervalMs(), sg.pellets(), sg.ammoCost(),
                sg.spread(), sg.damageMultiplier(), sg.automatic(), sg.damageAdjust());
        return new Rules(smgScaled, sgScaled, base.reloadCommitMs(), base.reloadDurationMs(), base.allocation());
    }

    /** Reload timing combined with attachment-scaled side capacities for the requested skin/mode/target. */
    public static Rules effectiveReloadRules(ItemStack stack, Binding binding, String skin, Mode mode, Target target) {
        var timing = binding.control().reloadTiming(skin, mode, target);
        if (timing == null) return null;
        Rules firing = effectiveRules(stack, binding);
        return new Rules(firing.smg(), firing.shotgun(), timing.commitMs(), timing.durationMs(), firing.allocation());
    }

    /** Scales a shot interval while honoring safety bounds without TaCZ's 1200 RPM clamp. */
    public static long scaleIntervalMs(long baseIntervalMs, double intervalRatio) {
        if (!Double.isFinite(intervalRatio) || intervalRatio <= 0.0) {
            return baseIntervalMs;
        }
        double clamped = Math.max(MIN_TIME_SCALE, Math.min(MAX_TIME_SCALE, intervalRatio));
        if (Math.abs(clamped - 1.0) < 1e-6) {
            return baseIntervalMs;
        }
        long floor = Math.min(baseIntervalMs, MIN_SCALED_INTERVAL_MS);
        long scaled = Math.round((double) baseIntervalMs * clamped);
        return Math.max(Math.max(1L, floor), Math.min(MAX_SCALED_INTERVAL_MS, scaled));
    }

    /**
     * Computes the shot-interval ratio (1.0 / RPM multiplier) from native TaCZ RPM hooks and
     * registered {@link DualWieldCompatApi.RpmScaleProvider}s when {@code sync_external_rpm} is enabled.
     */
    public static double externalRpmIntervalRatio(LivingEntity shooter, ItemStack stack, Binding binding, Mode mode) {
        if (binding == null || !binding.control().externalAmmoHooks().syncExternalRpm()) {
            return 1.0;
        }
        FireMode fireMode = FireMode.AUTO;
        if (stack != null && !stack.isEmpty() && stack.getItem() instanceof IGun gun) {
            try {
                FireMode resolved = gun.getFireMode(stack);
                if (resolved != null) fireMode = resolved;
            } catch (Throwable ignored) {}
        }
        int baseRpm = binding.source().getRoundsPerMinute(fireMode);
        if (baseRpm <= 0) {
            baseRpm = binding.source().getRoundsPerMinute();
        }
        double rpmMultiplier = 1.0;
        if (baseRpm > 0 && stack != null && !stack.isEmpty() && stack.getItem() instanceof AbstractGunItem agi) {
            try {
                int itemRpm = agi.getRPM(stack);
                if (itemRpm > 0 && itemRpm != baseRpm) {
                    rpmMultiplier *= (double) itemRpm / (double) baseRpm;
                }
            } catch (Throwable ignored) {}
        }
        if (baseRpm > 0 && shooter != null) {
            try {
                IGunOperator op = IGunOperator.fromLivingEntity(shooter);
                if (op != null && op.getCacheProperty() != null) {
                    Integer cachedRpm = op.getCacheProperty().getCache(RpmModifier.ID);
                    if (cachedRpm != null && cachedRpm > 0 && cachedRpm != baseRpm) {
                        rpmMultiplier *= (double) cachedRpm / (double) baseRpm;
                    }
                }
            } catch (Throwable ignored) {}
        }
        double apiMult = DualWieldCompatApi.evaluateRpmMultiplier(shooter, stack, mode);
        if (Double.isFinite(apiMult) && apiMult > 0.0) {
            rpmMultiplier *= apiMult;
        }
        if (!Double.isFinite(rpmMultiplier) || rpmMultiplier <= 0.0) {
            return 1.0;
        }
        return Math.max(MIN_TIME_SCALE, Math.min(MAX_TIME_SCALE, 1.0 / rpmMultiplier));
    }

    /**
     * Returns firing rules with interval scaled for external RPM modifiers when {@code sync_external_rpm}
     * is enabled; returns the exact {@code binding.rules()} reference when disabled or unchanged.
     */
    public static Rules effectiveFiringRules(LivingEntity shooter, ItemStack stack, Binding binding) {
        Rules base = binding.rules();
        if (!binding.control().externalAmmoHooks().syncExternalRpm()) {
            return base;
        }
        return withScaledIntervals(shooter, stack, binding, base);
    }

    /** Returns Rules with both extended-mag capacity scaling and optional external RPM interval scaling. */
    public static Rules effectiveRules(LivingEntity shooter, ItemStack stack, Binding binding) {
        Rules capRules = effectiveRules(stack, binding);
        if (!binding.control().externalAmmoHooks().syncExternalRpm()) {
            return capRules;
        }
        return withScaledIntervals(shooter, stack, binding, capRules);
    }

    private static Rules withScaledIntervals(LivingEntity shooter, ItemStack stack, Binding binding, Rules base) {
        ModeSpec smg = base.smg();
        ModeSpec sg = base.shotgun();
        long smgInterval = scaleIntervalMs(smg.intervalMs(), externalRpmIntervalRatio(shooter, stack, binding, Mode.SMG));
        long sgInterval = scaleIntervalMs(sg.intervalMs(), externalRpmIntervalRatio(shooter, stack, binding, Mode.SHOTGUN));
        if (smgInterval == smg.intervalMs() && sgInterval == sg.intervalMs()) {
            return base;
        }
        ModeSpec smgScaled = new ModeSpec(smg.capacity(), smgInterval, smg.pellets(), smg.ammoCost(),
                smg.spread(), smg.damageMultiplier(), smg.automatic(), smg.damageAdjust());
        ModeSpec sgScaled = new ModeSpec(sg.capacity(), sgInterval, sg.pellets(), sg.ammoCost(),
                sg.spread(), sg.damageMultiplier(), sg.automatic(), sg.damageAdjust());
        return new Rules(smgScaled, sgScaled, base.reloadCommitMs(), base.reloadDurationMs(), base.allocation());
    }

    /** Validates that shot rules match frozen binding rules (or interval-only derivation when opted in). */
    public static boolean isDerivedFiringRules(Rules candidate, Binding binding) {
        if (candidate == null || binding == null) return false;
        Rules base = binding.rules();
        if (candidate == base) return true;
        if (!binding.control().externalAmmoHooks().syncExternalRpm()) return false;
        return candidate.reloadCommitMs() == base.reloadCommitMs()
                && candidate.reloadDurationMs() == base.reloadDurationMs()
                && candidate.allocation() == base.allocation()
                && sameNonIntervalSpec(candidate.smg(), base.smg())
                && sameNonIntervalSpec(candidate.shotgun(), base.shotgun());
    }

    private static boolean sameNonIntervalSpec(ModeSpec a, ModeSpec b) {
        return a.capacity() == b.capacity()
                && a.pellets() == b.pellets()
                && a.ammoCost() == b.ammoCost()
                && Float.compare(a.spread(), b.spread()) == 0
                && Float.compare(a.damageMultiplier(), b.damageMultiplier()) == 0
                && a.automatic() == b.automatic()
                && a.damageAdjust().equals(b.damageAdjust());
    }

    /** Scales reload commit/duration while maintaining {@code 1 <= commit <= duration <= 60000}. */
    public static NativeDualControl.ReloadTiming scaleReloadTiming(NativeDualControl.ReloadTiming base, double timeScale) {
        if (!Double.isFinite(timeScale) || timeScale <= 0.0) {
            return base;
        }
        double clamped = Math.max(MIN_TIME_SCALE, Math.min(MAX_TIME_SCALE, timeScale));
        if (Math.abs(clamped - 1.0) < 1e-6) {
            return base;
        }
        long commit = Math.max(1L, Math.min(60000L, Math.round((double) base.commitMs() * clamped)));
        long duration = Math.max(commit, Math.min(60000L, Math.round((double) base.durationMs() * clamped)));
        return new NativeDualControl.ReloadTiming(commit, duration);
    }

    /** Probes whether a third-party Mixin rescales {@link ReloadState#setCountDown(long)}. */
    public static double probeReloadCountdownScale() {
        try {
            ReloadState probe = new ReloadState();
            probe.setStateType(ReloadState.StateType.TACTICAL_RELOAD_FEEDING);
            probe.setCountDown(10000L);
            long out = probe.getCountDown();
            if (out > 0L && out != 10000L) {
                return Math.max(MIN_TIME_SCALE, Math.min(MAX_TIME_SCALE, (double) out / 10000.0));
            }
        } catch (Throwable ignored) {}
        return 1.0;
    }

    /** Computes combined reload duration scale from external hooks when opted in. */
    public static double externalReloadTimeScale(LivingEntity shooter, ItemStack stack, Binding binding,
                                                 Mode mode, Target target, double sessionLuaScale) {
        if (binding == null) return 1.0;
        NativeDualControl.ExternalAmmoHooks hooks = binding.control().externalAmmoHooks();
        boolean syncReload = hooks.syncExternalReloadSpeed();
        boolean luaApi = hooks.luaAmmoApi();
        if (!syncReload && !luaApi) return 1.0;
        double scale = 1.0;
        if (syncReload) {
            scale *= probeReloadCountdownScale();
            scale *= DualWieldCompatApi.evaluateReloadTimeScale(shooter, stack, mode, target);
        }
        if ((syncReload || luaApi) && Double.isFinite(sessionLuaScale) && sessionLuaScale > 0.0) {
            scale *= sessionLuaScale;
        }
        if (!Double.isFinite(scale) || scale <= 0.0) return 1.0;
        return Math.max(MIN_TIME_SCALE, Math.min(MAX_TIME_SCALE, scale));
    }

    /** Reload timing scaled by optional external reload-speed hooks and extended-mag capacities. */
    public static Rules effectiveReloadRules(LivingEntity shooter, ItemStack stack, Binding binding,
                                             String skin, Mode mode, Target target, double sessionLuaScale) {
        var timing = binding.control().reloadTiming(skin, mode, target);
        if (timing == null) return null;
        double scale = externalReloadTimeScale(shooter, stack, binding, mode, target, sessionLuaScale);
        NativeDualControl.ReloadTiming scaled = scaleReloadTiming(timing, scale);
        Rules firing = effectiveRules(shooter, stack, binding);
        return new Rules(firing.smg(), firing.shotgun(), scaled.commitMs(), scaled.durationMs(), firing.allocation());
    }

    private ScorpionConfig() {}
}
