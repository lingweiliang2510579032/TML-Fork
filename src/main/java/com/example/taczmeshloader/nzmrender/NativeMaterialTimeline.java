package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.nzmrender.material.DrawState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Gunpack-authored material parameter curves played alongside a host action (generic; no weapon-specific data).
 * Channels per rig: "pattern" (stepped), "switch" (0..1 transition away from pattern), "change" (0..1 array ratio).
 * Keys are [seconds, value]; "smooth" keys use flat-tangent cubic easing, constant extrapolation outside the keys.
 * Completion keeps state per equip. An action that ends before its switch midpoint counts as not performed and
 * eases back to the previous settled state; past the midpoint it eases forward to its end state.
 */
final class NativeMaterialTimeline {
    static final String SCHEMA = "nzm.native.material_timeline.v1";
    private static final long SETTLE_MS = 300;

    private record Curve(float[] times, float[] values, boolean smooth) {
        float sample(float t) {
            if (t <= times[0]) return values[0];
            int last = times.length - 1;
            if (t >= times[last]) return values[last];
            int i = 0;
            while (t > times[i + 1]) i++;
            float span = times[i + 1] - times[i];
            if (!smooth || span <= 0) return values[i];
            float u = (t - times[i]) / span;
            u = u * u * (3 - 2 * u);
            return values[i] + (values[i + 1] - values[i]) * u;
        }
        float end() { return times[times.length - 1]; }
        float mid() { return 0.5f * (times[0] + times[times.length - 1]); }
    }
    private record Channels(Curve pattern, Curve switchRatio, Curve changeRatio) {}
    /** Resolved per-rig material values: start pattern (-1 = undriven), switch ratio away from it, array ratio. */
    record Values(int pattern, float ratio, float change) {
        static final Values NONE = new Values(-1, Float.NaN, Float.NaN);
        /** Same look expressed from the other start pattern (exact at the endpoints). */
        Values asPattern(int target) {
            if (pattern < 0 || target < 0 || pattern == target) return this;
            return new Values(target, Float.isNaN(ratio) ? Float.NaN : 1 - ratio, change);
        }
        Values lerp(Values to, float u) {
            Values from = asPattern(to.pattern);
            int p = to.pattern >= 0 ? to.pattern : from.pattern;
            return new Values(p, mix(from.ratio, to.ratio, u), mix(from.change, to.change, u));
        }
        private static float mix(float a, float b, float u) {
            if (Float.isNaN(a)) return Float.isNaN(b) ? Float.NaN : b;
            if (Float.isNaN(b)) return a;
            return a + (b - a) * u;
        }
        DrawState applyTo(DrawState base) {
            DrawState out = base;
            if (pattern >= 0) {
                float r = Float.isNaN(ratio) ? 0 : clamp01(ratio);
                // Settled endpoints render as plain patterns; only in-between ratios use the transition path.
                if (r <= 0) out = out.withSelection(out.changeRatio(), pattern).withPatternBlend(Float.NaN);
                else if (r >= 1) out = out.withSelection(out.changeRatio(), 1 - pattern).withPatternBlend(Float.NaN);
                else out = out.withSelection(out.changeRatio(), pattern).withPatternBlend(r);
            }
            if (!Float.isNaN(change)) out = out.withSelection(clamp01(change), out.pattern());
            return out;
        }
    }

    private final String stateVariable;
    private final int initialValue;
    private final Map<String, Integer> commitValues;
    private final Map<String, Map<String, Channels>> actions = new HashMap<>();

    private NativeMaterialTimeline(JsonObject root) {
        require(SCHEMA.equals(root.get("schema").getAsString()), "schema");
        this.stateVariable = root.has("state_variable") && !root.get("state_variable").isJsonNull()
                ? root.get("state_variable").getAsString() : "";
        this.initialValue = root.has("initial_value") && !root.get("initial_value").isJsonNull()
                ? root.get("initial_value").getAsInt() : 0;
        Map<String, Integer> commits = new HashMap<>();
        if (root.has("commit_values") && root.get("commit_values").isJsonObject()) {
            for (var entry : root.getAsJsonObject("commit_values").entrySet()) {
                if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                    commits.put(entry.getKey(), entry.getValue().getAsInt());
                }
            }
        }
        this.commitValues = Map.copyOf(commits);
        for (var action : root.getAsJsonObject("actions").entrySet()) {
            Map<String, Channels> rigs = new HashMap<>();
            for (var rig : action.getValue().getAsJsonObject().entrySet()) {
                JsonObject data = rig.getValue().getAsJsonObject();
                rigs.put(rig.getKey(), new Channels(curve(data, "pattern", false),
                        curve(data, "switch", true), curve(data, "change", true)));
            }
            actions.put(action.getKey(), Map.copyOf(rigs));
        }
    }

    static NativeMaterialTimeline load(ResourceProvider resources, ResourceLocation location) throws IOException {
        try (InputStream stream = resources.open(location);
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new NativeMaterialTimeline(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (RuntimeException ex) {
            throw new IOException("Invalid native material timeline: " + location, ex);
        }
    }

    boolean has(String action) { return action != null && actions.containsKey(action); }
    String stateVariable() { return stateVariable; }
    boolean hasStateVariable() { return !stateVariable.isEmpty(); }
    int initialValue() { return initialValue; }
    Integer commitValue(String action) { return action == null ? null : commitValues.get(action); }

    Values sample(String action, String rig, float seconds) {
        Map<String, Channels> rigs = actions.get(action);
        Channels c = rigs == null ? null : rigs.get(rig);
        if (c == null) return Values.NONE;
        int pattern = -1; float ratio = Float.NaN;
        if (c.pattern() != null) {
            pattern = c.pattern().sample(seconds) >= 0.5f ? 1 : 0;
            ratio = c.switchRatio() == null ? 0 : clamp01(c.switchRatio().sample(seconds));
        }
        float change = c.changeRatio() == null ? Float.NaN : clamp01(c.changeRatio().sample(seconds));
        return new Values(pattern, ratio, change);
    }

    /** State before the action's first transition: its starting pattern with no switch applied. */
    Values initial(String action, String rig) {
        Map<String, Channels> rigs = actions.get(action);
        Channels c = rigs == null ? null : rigs.get(rig);
        if (c == null) return Values.NONE;
        int pattern = c.pattern() == null ? -1 : (c.pattern().sample(Float.NEGATIVE_INFINITY) >= 0.5f ? 1 : 0);
        float change = c.changeRatio() == null ? Float.NaN : clamp01(c.changeRatio().sample(Float.NEGATIVE_INFINITY));
        return new Values(pattern, pattern < 0 ? Float.NaN : 0f, change);
    }

    /** True once the action has passed the midpoint of its earliest switch/change transition. */
    boolean performed(String action, float seconds) {
        Map<String, Channels> rigs = actions.get(action);
        if (rigs == null) return false;
        float mid = Float.POSITIVE_INFINITY;
        for (Channels c : rigs.values()) {
            if (c.switchRatio() != null) mid = Math.min(mid, c.switchRatio().mid());
            if (c.changeRatio() != null) mid = Math.min(mid, c.changeRatio().mid());
        }
        return Float.isInfinite(mid) || seconds >= mid;
    }

    /** Per-holder keep-state player; reset on a new equip token or timeline instance. */
    static final class State {
        private UUID token;
        private NativeMaterialTimeline timeline;
        private String action;
        private float seconds;
        private String completed;
        private final Map<String, Values> settled = new HashMap<>();
        private final Map<String, Values> fadeFrom = new HashMap<>();
        private long fadeStartMs = Long.MIN_VALUE;

        void observe(NativeMaterialTimeline next, UUID equipToken, String playing, float at, long nowMs) {
            if (next != timeline || !Objects.equals(token, equipToken)) {
                timeline = next; token = equipToken; action = null; seconds = 0; completed = null;
                settled.clear(); fadeFrom.clear(); fadeStartMs = Long.MIN_VALUE;
            }
            if (timeline == null) return;
            boolean running = timeline.has(playing) && Float.isFinite(at) && at >= 0;
            boolean restarted = running && action != null && (!playing.equals(action) || at + 0.05f < seconds);
            if (action != null && (!running || restarted)) finish(nowMs);
            if (running) {
                if (action == null) fadeStartMs = Long.MIN_VALUE;
                action = playing; seconds = at;
            }
        }

        /** Ends the current run: performed runs settle on their end state, early ones revert, both eased. */
        private void finish(long nowMs) {
            boolean done = timeline.performed(action, seconds);
            Map<String, Values> current = new HashMap<>();
            for (String rig : List.of("left_weapon", "right_weapon")) {
                current.put(rig, timeline.sample(action, rig, seconds));
                if (done) settled.put(rig, timeline.sample(action, rig, Float.MAX_VALUE));
                else settled.putIfAbsent(rig, timeline.initial(action, rig));
            }
            if (done) completed = action;
            fadeFrom.clear(); fadeFrom.putAll(current); fadeStartMs = nowMs;
            action = null;
        }

        /** Next inspect variant: the one after the last performed action (or the first). */
        String preferredNext(List<String> cycle) {
            if (timeline == null || cycle.isEmpty()) return null;
            String done = action != null && timeline.performed(action, seconds) ? action : completed;
            int index = done == null ? -1 : cycle.indexOf(done);
            return cycle.get((index + 1) % cycle.size());
        }

        /** Committed discrete state variable value (immediately tracks timeline commit midpoint). */
        Integer committedStateValue() {
            if (timeline == null || !timeline.hasStateVariable()) return null;
            String done = action != null && timeline.performed(action, seconds) ? action : completed;
            Integer committed = done != null ? timeline.commitValue(done) : null;
            return committed != null ? committed : timeline.initialValue();
        }

        DrawState apply(DrawState base, String rig, long nowMs) {
            if (timeline == null) return base;
            if (action != null) return timeline.sample(action, rig, seconds).applyTo(base);
            Values target = settled.getOrDefault(rig, Values.NONE);
            Values from = fadeFrom.get(rig);
            if (from != null && fadeStartMs != Long.MIN_VALUE && nowMs - fadeStartMs < SETTLE_MS) {
                float u = (nowMs - fadeStartMs) / (float) SETTLE_MS;
                u = u * u * (3 - 2 * u);
                return from.lerp(target, u).applyTo(base);
            }
            return target.applyTo(base);
        }
    }

    private static Curve curve(JsonObject data, String name, boolean defaultSmooth) {
        if (!data.has(name) || data.get(name).isJsonNull()) return null;
        JsonElement element = data.get(name);
        JsonArray keys;
        boolean smooth = defaultSmooth;
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            keys = object.getAsJsonArray("keys");
            if (object.has("interp")) smooth = !"constant".equals(object.get("interp").getAsString());
        } else keys = element.getAsJsonArray();
        require(keys.size() > 0, "empty curve " + name);
        float[] times = new float[keys.size()], values = new float[keys.size()];
        for (int i = 0; i < times.length; i++) {
            JsonArray key = keys.get(i).getAsJsonArray();
            times[i] = key.get(0).getAsFloat(); values[i] = key.get(1).getAsFloat();
            require(Float.isFinite(times[i]) && Float.isFinite(values[i]) && (i == 0 || times[i] >= times[i - 1]),
                    "curve keys " + name);
        }
        return new Curve(times, values, smooth);
    }
    static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException("Native material timeline: " + message);
    }
}
