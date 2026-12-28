package com.example.taczmeshloader.scorpion;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Detached immutable schema-1 data only. No participation, session or gameplay integration. */
public final class NativeDualControl {
    private static final String ROOT = "tml_dual_control";
    private static final Pattern PROFILE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
    private static final Set<String> CONTROL_KEYS = Set.of("schema", "profile", "modes",
            "damage_model", "short_reserve_allocation", "reload_timings", "state_policy", "single_side_auto_reload",
            "external_ammo_hooks");
    private static final Set<String> EXTERNAL_HOOK_KEYS = Set.of(
            "respect_consume_ammo", "sync_external_ammo_delta",
            "sync_external_rpm", "sync_external_reload_speed", "lua_ammo_api");
    private static final Set<String> MODE_KEYS = Set.of("capacity", "interval_ms", "pellets",
            "ammo_cost", "spread", "damage_multiplier", "automatic", "damage_adjust",
            "airborne_spread_multiplier", "last_volley", "native_client_automatic");

    public enum LastVolley { FULL_COST, REMAINING_LIMITED }
    public enum RefundTarget { PROJECTILE_SIDE, LAST_FIRED, LEFT, RIGHT, LOWEST, BALANCED }

    public record ExternalAmmoHooks(
            boolean respectConsumeAmmo,
            boolean syncExternalAmmoDelta,
            boolean syncExternalRpm,
            boolean syncExternalReloadSpeed,
            boolean luaAmmoApi) {
        public static final ExternalAmmoHooks DISABLED = new ExternalAmmoHooks(false, false, false, false, false);

        public ExternalAmmoHooks(boolean respectConsumeAmmo, boolean syncExternalAmmoDelta, boolean luaAmmoApi) {
            this(respectConsumeAmmo, syncExternalAmmoDelta, false, false, luaAmmoApi);
        }

        public boolean allowsExternalConsumeOverride() {
            return respectConsumeAmmo || luaAmmoApi;
        }

        public boolean allowsExternalShotDelta() {
            return respectConsumeAmmo || syncExternalAmmoDelta || luaAmmoApi;
        }
    }

    public record StatePolicy(boolean adoptUnprofiledV1) {}

    public record ModePolicy(double airborneSpreadMultiplier, LastVolley lastVolley) {
        public ModePolicy {
            if (!Double.isFinite(airborneSpreadMultiplier) || airborneSpreadMultiplier <= 0) {
                throw bad("mode policy", "airborne multiplier must be finite and positive");
            }
            Objects.requireNonNull(lastVolley, "lastVolley");
        }
    }

    public record ReloadTiming(long commitMs, long durationMs) {
        public ReloadTiming {
            if (commitMs < 1 || durationMs < commitMs || durationMs > 60000) {
                throw bad("reload timing", "require 1 <= commit <= duration <= 60000");
            }
        }
    }

    private record ReloadKey(String skin, Mode mode, Target target) {}
    private record ParsedMode(ModeSpec spec, ModePolicy policy, boolean nativeClientAutomatic) {}

    private final String profile;
    private final StatePolicy statePolicy;
    private final boolean singleSideAutoReload;
    private final boolean smgNativeClientAutomatic;
    private final boolean shotgunNativeClientAutomatic;
    private final Rules rules;
    private final ModePolicy smgPolicy;
    private final ModePolicy shotgunPolicy;
    private final Map<ReloadKey, ReloadTiming> reloadTimings;
    private final ExternalAmmoHooks externalAmmoHooks;

    private NativeDualControl(String profile, Rules rules, ModePolicy smgPolicy,
                              ModePolicy shotgunPolicy, StatePolicy statePolicy, boolean singleSideAutoReload,
                              boolean smgNativeClientAutomatic, boolean shotgunNativeClientAutomatic,
                              Map<ReloadKey, ReloadTiming> timings, ExternalAmmoHooks externalAmmoHooks) {
        this.profile = profile;
        this.statePolicy = statePolicy;
        this.singleSideAutoReload = singleSideAutoReload;
        this.smgNativeClientAutomatic = smgNativeClientAutomatic;
        this.shotgunNativeClientAutomatic = shotgunNativeClientAutomatic;
        this.rules = rules;
        this.smgPolicy = smgPolicy;
        this.shotgunPolicy = shotgunPolicy;
        this.reloadTimings = Map.copyOf(timings);
        this.externalAmmoHooks = Objects.requireNonNull(externalAmmoHooks, "externalAmmoHooks");
    }

    /** Null/missing root means absent; a present invalid declaration throws IllegalArgumentException.
     * Input must be a quiescent ordinary Map tree; custom executable Map implementations are not sandboxed.
     * No input object or mutable child is retained. Unknown keys INSIDE this declaration are errors.
     */
    public static NativeDualControl read(Map<String, Object> scriptParameters) {
        if (scriptParameters == null || !scriptParameters.containsKey(ROOT)) return null;
        String path = ROOT;
        Map<?, ?> control = table(scriptParameters.get(ROOT), path, CONTROL_KEYS);
        integer(required(control, "schema", path), path + ".schema", 1, 1);
        String profile = string(required(control, "profile", path), path + ".profile");
        if (profile.length() > 32767 || !PROFILE.matcher(profile).matches()) {
            throw bad(path + ".profile", "require explicit lowercase namespace:path of at most 32767 characters");
        }
        Map<?, ?> state = table(required(control, "state_policy", path), path + ".state_policy",
                Set.of("adopt_unprofiled_v1"));
        Object adopt = required(state, "adopt_unprofiled_v1", path + ".state_policy");
        if (!(adopt instanceof Boolean adoptUnprofiled)) {
            throw bad(path + ".state_policy.adopt_unprofiled_v1", "require Boolean");
        }
        StatePolicy statePolicy = new StatePolicy(adoptUnprofiled);
        boolean singleSideAutoReload = false;
        if (control.containsKey("single_side_auto_reload")) {
            Object value = control.get("single_side_auto_reload");
            if (!(value instanceof Boolean enabled)) {
                throw bad(path + ".single_side_auto_reload", "require Boolean");
            }
            singleSideAutoReload = enabled;
        }
        String damage = string(required(control, "damage_model", path), path + ".damage_model");
        if (!damage.equals("per_projectile")) throw bad(path + ".damage_model", "unsupported value");
        Allocation allocation;
        try {
            allocation = Allocation.valueOf(string(required(control, "short_reserve_allocation", path),
                    path + ".short_reserve_allocation"));
        } catch (IllegalArgumentException e) {
            throw bad(path + ".short_reserve_allocation", "unsupported allocation");
        }
        Map<?, ?> modes = table(required(control, "modes", path), path + ".modes", Set.of("SMG", "SHOTGUN"));
        ParsedMode smg = mode(required(modes, "SMG", path + ".modes"), path + ".modes.SMG");
        ParsedMode shotgun = mode(required(modes, "SHOTGUN", path + ".modes"), path + ".modes.SHOTGUN");
        Map<ReloadKey, ReloadTiming> timings = timings(required(control, "reload_timings", path),
                path + ".reload_timings");
        ExternalAmmoHooks externalAmmoHooks = control.containsKey("external_ammo_hooks")
                ? externalAmmoHooks(control.get("external_ammo_hooks"), path + ".external_ammo_hooks")
                : ExternalAmmoHooks.DISABLED;
        return new NativeDualControl(profile, new Rules(smg.spec(), shotgun.spec(), 0, 0, allocation),
                smg.policy(), shotgun.policy(), statePolicy, singleSideAutoReload,
                smg.nativeClientAutomatic(), shotgun.nativeClientAutomatic(), timings, externalAmmoHooks);
    }

    public int schema() { return 1; }
    public String profile() { return profile; }
    public StatePolicy statePolicy() { return statePolicy; }
    public boolean singleSideAutoReload() { return singleSideAutoReload; }
    public ExternalAmmoHooks externalAmmoHooks() { return externalAmmoHooks; }
    public boolean nativeClientAutomatic(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return mode == Mode.SMG ? smgNativeClientAutomatic : shotgunNativeClientAutomatic;
    }
    public String damageModel() { return "per_projectile"; }
    /** The base rules deliberately contain no generic reload timing. */
    public Rules rules() { return rules; }
    public ModePolicy policy(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return mode == Mode.SMG ? smgPolicy : shotgunPolicy;
    }
    /** Exact, case-sensitive lookup; missing skin/mode/target and NONE yield null, without borrowing. */
    public ReloadTiming reloadTiming(String skin, Mode mode, Target target) {
        Objects.requireNonNull(skin, "skin");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(target, "target");
        return target == Target.NONE ? null : reloadTimings.get(new ReloadKey(skin, mode, target));
    }

    private static ParsedMode mode(Object raw, String path) {
        Map<?, ?> values = table(raw, path, MODE_KEYS);
        int capacity = (int) integer(required(values, "capacity", path), path + ".capacity", 1, 10000);
        int cost = (int) integer(required(values, "ammo_cost", path), path + ".ammo_cost", 1, capacity);
        long interval = integer(required(values, "interval_ms", path), path + ".interval_ms", 1, 60000);
        int pellets = (int) integer(required(values, "pellets", path), path + ".pellets", 1, 128);
        float spread = (float) bounded(required(values, "spread", path), path + ".spread", "0", "180");
        float damage = (float) bounded(required(values, "damage_multiplier", path),
                path + ".damage_multiplier", "0.001", "100");
        Object automatic = required(values, "automatic", path);
        if (!(automatic instanceof Boolean auto)) throw bad(path + ".automatic", "require Boolean");
        Object nativeAutomatic = required(values, "native_client_automatic", path);
        if (!(nativeAutomatic instanceof Boolean clientAuto)) {
            throw bad(path + ".native_client_automatic", "require Boolean");
        }
        BigDecimal airborne = decimal(required(values, "airborne_spread_multiplier", path),
                path + ".airborne_spread_multiplier");
        double multiplier = airborne.doubleValue();
        if (airborne.signum() <= 0 || !Double.isFinite(multiplier) || multiplier <= 0) {
            throw bad(path + ".airborne_spread_multiplier", "require finite positive representable double");
        }
        String last = string(required(values, "last_volley", path), path + ".last_volley");
        LastVolley volley = switch (last) {
            case "full_cost" -> LastVolley.FULL_COST;
            case "remaining_limited" -> LastVolley.REMAINING_LIMITED;
            default -> throw bad(path + ".last_volley", "unsupported value");
        };
        List<DistanceDamageEntry> damageAdjust = values.containsKey("damage_adjust")
                ? damageAdjust(values.get("damage_adjust"), path + ".damage_adjust")
                : List.of();
        return new ParsedMode(new ModeSpec(capacity, interval, pellets, cost, spread, damage, auto, damageAdjust),
                new ModePolicy(multiplier, volley), clientAuto);
    }

    private static List<DistanceDamageEntry> damageAdjust(Object raw, String path) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw bad(path, "require non-empty array");
        }
        List<DistanceDamageEntry> out = new ArrayList<>(list.size());
        float prev = 0f;
        for (int i = 0; i < list.size(); i++) {
            String itemPath = path + "[" + i + "]";
            Map<?, ?> entry = table(list.get(i), itemPath, Set.of("distance", "damage"));
            Object dObj = required(entry, "distance", itemPath);
            float dist;
            if ("infinite".equals(dObj)) {
                if (i != list.size() - 1) throw bad(itemPath + ".distance", "infinite must be last entry");
                dist = Float.POSITIVE_INFINITY;
            } else {
                dist = (float) bounded(dObj, itemPath + ".distance", "0.001", "100000");
                if (!(dist > prev)) throw bad(itemPath + ".distance", "distances must be strictly increasing");
            }
            float dmg = (float) bounded(required(entry, "damage", itemPath), itemPath + ".damage", "0", "10000");
            out.add(new DistanceDamageEntry(dist, dmg));
            prev = dist;
        }
        return List.copyOf(out);
    }

    private static ExternalAmmoHooks externalAmmoHooks(Object raw, String path) {
        Map<?, ?> values = table(raw, path, EXTERNAL_HOOK_KEYS);
        boolean respectConsume = optionalBoolean(values, "respect_consume_ammo", path, false);
        boolean syncDelta = optionalBoolean(values, "sync_external_ammo_delta", path, false);
        boolean syncRpm = optionalBoolean(values, "sync_external_rpm", path, false);
        boolean syncReloadSpeed = optionalBoolean(values, "sync_external_reload_speed", path, false);
        boolean luaApi = optionalBoolean(values, "lua_ammo_api", path, false);
        return new ExternalAmmoHooks(respectConsume, syncDelta, syncRpm, syncReloadSpeed, luaApi);
    }

    private static boolean optionalBoolean(Map<?, ?> map, String key, String path, boolean defaultValue) {
        if (!map.containsKey(key)) return defaultValue;
        Object value = map.get(key);
        if (!(value instanceof Boolean flag)) {
            throw bad(path + "." + key, "require Boolean");
        }
        return flag;
    }

    public static RefundTarget parseRefundTarget(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "projectile_side", "projectile" -> RefundTarget.PROJECTILE_SIDE;
            case "last_fired", "last" -> RefundTarget.LAST_FIRED;
            case "left" -> RefundTarget.LEFT;
            case "right" -> RefundTarget.RIGHT;
            case "lowest" -> RefundTarget.LOWEST;
            case "balanced" -> RefundTarget.BALANCED;
            default -> null;
        };
    }

    private static Map<ReloadKey, ReloadTiming> timings(Object raw, String path) {
        Map<?, ?> skins = table(raw, path, null);
        Map<ReloadKey, ReloadTiming> result = new HashMap<>();
        for (Map.Entry<?, ?> skinEntry : skins.entrySet()) {
            String skin = string(skinEntry.getKey(), path + ".<skin>");
            if (skin.isEmpty()) throw bad(path, "empty skin key");
            String skinPath = path + "." + skin;
            Map<?, ?> modes = table(skinEntry.getValue(), skinPath, Set.of("SMG", "SHOTGUN"));
            for (Map.Entry<?, ?> modeEntry : modes.entrySet()) {
                Mode mode = Mode.valueOf((String) modeEntry.getKey());
                String modePath = skinPath + "." + mode.name();
                Map<?, ?> targets = table(modeEntry.getValue(), modePath, Set.of("LEFT", "RIGHT", "BOTH"));
                for (Map.Entry<?, ?> targetEntry : targets.entrySet()) {
                    Target target = Target.valueOf((String) targetEntry.getKey());
                    String timePath = modePath + "." + target.name();
                    Map<?, ?> time = table(targetEntry.getValue(), timePath, Set.of("commit_ms", "duration_ms"));
                    long commit = integer(required(time, "commit_ms", timePath), timePath + ".commit_ms", 1, 60000);
                    long duration = integer(required(time, "duration_ms", timePath), timePath + ".duration_ms", commit, 60000);
                    result.put(new ReloadKey(skin, mode, target), new ReloadTiming(commit, duration));
                }
            }
        }
        return result;
    }

    private static Map<?, ?> table(Object raw, String path, Set<String> allowed) {
        if (!(raw instanceof Map<?, ?> map)) throw bad(path, "require table");
        for (Object key : map.keySet()) {
            if (!(key instanceof String text) || (allowed != null && !allowed.contains(text))) {
                throw bad(path, "unknown or non-string key");
            }
        }
        return map;
    }
    private static Object required(Map<?, ?> map, String key, String path) {
        Object value = map.get(key);
        if (value == null) throw bad(path + "." + key, "required non-null field");
        return value;
    }
    private static String string(Object value, String path) {
        if (!(value instanceof String text)) throw bad(path, "require String");
        return text;
    }
    private static long integer(Object raw, String path, long min, long max) {
        BigDecimal value = decimal(raw, path);
        if (value.compareTo(BigDecimal.valueOf(min)) < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw bad(path, "integer outside range");
        }
        try { return value.longValueExact(); }
        catch (ArithmeticException e) { throw bad(path, "require exact integer"); }
    }
    private static double bounded(Object raw, String path, String min, String max) {
        BigDecimal value = decimal(raw, path);
        if (value.compareTo(new BigDecimal(min)) < 0 || value.compareTo(new BigDecimal(max)) > 0) {
            throw bad(path, "number outside range");
        }
        if (raw.getClass() == Float.class || raw.getClass() == Double.class) {
            return ((Number) raw).doubleValue(); // Preserve accepted signed zero before the ModeSpec float cast.
        }
        return value.doubleValue();
    }
    /** Whitelist standard immutable Number classes; no arbitrary Number callbacks or string coercion. */
    private static BigDecimal decimal(Object raw, String path) {
        if (raw == null) throw bad(path, "require finite number");
        Class<?> type = raw.getClass();
        if (type == BigDecimal.class) return (BigDecimal) raw;
        if (type == BigInteger.class) return new BigDecimal((BigInteger) raw);
        if (type == Byte.class || type == Short.class || type == Integer.class || type == Long.class) {
            return BigDecimal.valueOf(((Number) raw).longValue());
        }
        if (type == Float.class || type == Double.class) {
            double value = ((Number) raw).doubleValue();
            if (Double.isFinite(value)) return BigDecimal.valueOf(value);
        }
        throw bad(path, "require standard immutable finite numeric type");
    }
    private static IllegalArgumentException bad(String path, String reason) {
        return new IllegalArgumentException(path + ": " + reason);
    }
}
