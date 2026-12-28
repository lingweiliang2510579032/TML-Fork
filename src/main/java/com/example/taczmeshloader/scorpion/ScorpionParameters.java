package com.example.taczmeshloader.scorpion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** SMG 50/45 and damage 7/22 are user-selected; SG fire rules and slope spread are source-confirmed. SMG spread remains a candidate. */
public final class ScorpionParameters {
    public static final Rules CANDIDATES = new Rules(
            new ModeSpec(50, 45, 1, 1, 1f, 1f, true),
            new ModeSpec(50, 450, 5, 5, .08f, 22f / 7f, true),
            0, 0, Allocation.BALANCED);
    public record ReloadTiming(long commitMs, long durationMs) {
        public ReloadTiming {
            if (commitMs < 1 || durationMs < commitMs || durationMs > 60000) throw new IllegalArgumentException("Invalid reload timing");
        }
    }
    public static Rules read(Map<String, Object> scriptParameters) {
        if (scriptParameters == null) return CANDIDATES;
        Map<?, ?> values = map(scriptParameters.get("scorpion"));
        ModeSpec smg = mode(map(values.get("smg")), CANDIDATES.smg());
        ModeSpec shotgun = mode(map(values.get("shotgun")), CANDIDATES.shotgun());
        Allocation allocation = CANDIDATES.allocation();
        if (values.get("short_reserve_allocation") instanceof String name) {
            try { allocation = Allocation.valueOf(name); } catch (IllegalArgumentException ignored) { }
        }
        return new Rules(smg, shotgun, 0, 0, allocation);
    }
    /** Exact skin/mode/target lookup. Missing or malformed entries never borrow another action's timings. */
    public static ReloadTiming reloadTiming(Map<String, Object> scriptParameters, String skin, Mode mode, Target target) {
        if (scriptParameters == null || target == Target.NONE) return null;
        Map<?, ?> values = map(scriptParameters.get("scorpion"));
        Map<?, ?> skins = map(values.get("reload_timings"));
        Map<?, ?> modes = map(skins.get(skin));
        Map<?, ?> targets = map(modes.get(mode.name()));
        Map<?, ?> time = map(targets.get(target.name()));
        long commit = integer(time, "commit_ms", 0, 1, 60000);
        long duration = integer(time, "duration_ms", 0, 1, 60000);
        return commit > 0 && duration >= commit ? new ReloadTiming(commit, duration) : null;
    }
    private static ModeSpec mode(Map<?, ?> values, ModeSpec fallback) {
        int capacity = (int) integer(values, "capacity", fallback.capacity(), 1, 10000);
        int cost = (int) integer(values, "ammo_cost", Math.min(fallback.ammoCost(), capacity), 1, capacity);
        List<DistanceDamageEntry> adjust = values.containsKey("damage_adjust")
                ? parseDamageAdjust(values.get("damage_adjust"), fallback.damageAdjust())
                : fallback.damageAdjust();
        return new ModeSpec(capacity, integer(values, "interval_ms", fallback.intervalMs(), 1, 60000),
                (int) integer(values, "pellets", fallback.pellets(), 1, 128), cost,
                (float) number(values, "spread", fallback.spread(), 0, 180),
                (float) number(values, "damage_multiplier", fallback.damageMultiplier(), 0.001, 100),
                values.get("automatic") instanceof Boolean auto ? auto : fallback.automatic(),
                adjust);
    }

    private static List<DistanceDamageEntry> parseDamageAdjust(Object raw, List<DistanceDamageEntry> fallback) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) return fallback;
        List<DistanceDamageEntry> out = new ArrayList<>(list.size());
        float prev = 0f;
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map<?, ?> entry)) return fallback;
            Object dObj = entry.get("distance");
            float dist;
            if ("infinite".equals(dObj)) {
                dist = Float.POSITIVE_INFINITY;
            } else if (dObj instanceof Number n) {
                double d = n.doubleValue();
                if (!Double.isFinite(d) || d <= prev || d > 100000.0) return fallback;
                dist = (float) d;
            } else {
                return fallback;
            }
            if (!(entry.get("damage") instanceof Number dmgN)) return fallback;
            double dmg = dmgN.doubleValue();
            if (!Double.isFinite(dmg) || dmg < 0.0 || dmg > 10000.0) return fallback;
            out.add(new DistanceDamageEntry(dist, (float) dmg));
            prev = dist;
        }
        return List.copyOf(out);
    }
    private static Map<?, ?> map(Object value) { return value instanceof Map<?, ?> map ? map : Map.of(); }
    private static long integer(Map<?, ?> map, String key, long fallback, long min, long max) {
        double value = number(map, key, fallback, min, max);
        return Math.rint(value) == value ? (long) value : fallback;
    }
    private static double number(Map<?, ?> map, String key, double fallback, double min, double max) {
        if (!(map.get(key) instanceof Number number)) return fallback;
        double value = number.doubleValue();
        return Double.isFinite(value) && value >= min && value <= max ? value : fallback;
    }
    private ScorpionParameters() {}
}

