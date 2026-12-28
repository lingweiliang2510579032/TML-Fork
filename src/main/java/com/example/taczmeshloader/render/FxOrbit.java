package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Vector3f;

/** Single Link Orbit: UE3 Spawn, ResetParticleParameters, Update and CalculateOrbitOffset. */
public final class FxOrbit {
    private static final float[] SIN = new float[16384];
    static {
        for (int i = 0; i < SIN.length; i++) SIN[i] = (float)Math.sin(i * (Math.PI * 2 / SIN.length));
    }
    public final Amount offset, rotation, rate;
    private FxOrbit(JsonObject json) {
        keys(json, "chain_mode", "offset", "rotation", "rate");
        if (!json.has("chain_mode") || !"EOChainMode_Link".equals(json.get("chain_mode").getAsString()))
            throw new IllegalArgumentException("Only explicit single EOChainMode_Link Orbit is supported");
        offset = new Amount(json.getAsJsonObject("offset"));
        rotation = new Amount(json.getAsJsonObject("rotation"));
        rate = new Amount(json.getAsJsonObject("rate"));
    }
    public static FxOrbit parse(JsonObject json) { return new FxOrbit(json); }
    public boolean needsUpdateEmitterTime() {
        return (offset.update && offset.emitterTime && offset.curve != null)
                || (rotation.update && rotation.emitterTime && rotation.curve != null)
                || (rate.update && rate.emitterTime && rate.curve != null);
    }
    private static void keys(JsonObject json, String... allowed) {
        if (json == null) throw new IllegalArgumentException("Orbit contract object is required");
        for (String key : json.keySet()) {
            boolean valid = false;
            for (String candidate : allowed) if (candidate.equals(key)) valid = true;
            if (!valid) throw new IllegalArgumentException("Unsupported Orbit field: " + key);
        }
    }
    private static boolean flag(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("Orbit Options must be explicit booleans: " + key);
        return e.getAsBoolean();
    }
    public static final class Amount {
        public final boolean spawn, update, emitterTime;
        private final float[] min, max;
        private final float[][] curve;
        private Amount(JsonObject json) {
            keys(json, "min", "max", "curve", "options");
            JsonObject options = json.getAsJsonObject("options");
            keys(options, "spawn", "update", "emitter_time");
            spawn = flag(options, "spawn"); update = flag(options, "update"); emitterTime = flag(options, "emitter_time");
            if (json.has("curve")) {
                if (json.has("min") || json.has("max")) throw new IllegalArgumentException("Orbit curve and range are exclusive");
                JsonArray rows = json.getAsJsonArray("curve");
                if (rows == null || rows.isEmpty() || rows.size() > 4096) throw new IllegalArgumentException("Orbit curve bounds");
                curve = new float[rows.size()][4];
                float last = -Float.MAX_VALUE;
                for (int i = 0; i < rows.size(); i++) {
                    JsonArray row = rows.get(i).getAsJsonArray();
                    if (row.size() != 4) throw new IllegalArgumentException("Orbit curve requires txyz");
                    for (int j = 0; j < 4; j++) curve[i][j] = number(row.get(j));
                    if (curve[i][0] <= last) throw new IllegalArgumentException("Orbit curve times must increase");
                    last = curve[i][0];
                }
                min = max = null;
            } else {
                if (!json.has("min") || !json.has("max")) throw new IllegalArgumentException("Orbit explicit range is required");
                min = vector(json.getAsJsonArray("min")); max = vector(json.getAsJsonArray("max")); curve = null;
                for (int i = 0; i < 3; i++) if (min[i] > max[i]) throw new IllegalArgumentException("Orbit range reversed");
            }
        }
        private static float number(JsonElement value) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Orbit value must be numeric");
            float result = value.getAsFloat();
            if (!Float.isFinite(result)) throw new IllegalArgumentException("Orbit value must be finite");
            return result;
        }
        private static float[] vector(JsonArray a) {
            if (a == null || a.size() != 3) throw new IllegalArgumentException("Orbit vector requires xyz");
            return new float[]{number(a.get(0)), number(a.get(1)), number(a.get(2))};
        }
        private float sample(State state, float emitter, float relative, int axis) {
            if (curve != null) {
                float time = emitterTime ? emitter : relative;
                int channel = axis+1;
                if (time <= curve[0][0]) return curve[0][channel];
                if (time >= curve[curve.length-1][0]) return curve[curve.length-1][channel];
                int low=1, high=curve.length-1;
                while (low < high) {
                    int mid=(low+high) >>> 1;
                    if (curve[mid][0] < time) low=mid+1; else high=mid;
                }
                float[] a=curve[low-1], b=curve[low];
                return a[channel]+(b[channel]-a[channel])*(time-a[0])/(b[0]-a[0]);
            }
            return min[axis] + (max[axis]-min[axis])*state.random();
        }
    }
    public static final class State {
        private final FxOrbit config;
        private final float[] baseOffset = new float[3], baseRate = new float[3], rotation = new float[3];
        public final Vector3f offset = new Vector3f();
        public float elapsed;
        private long seed;
        public State(FxOrbit config, float emitterTime, long seed) {
            this.config = config; this.seed = seed == 0 ? 1 : seed;
            for (int axis = 0; axis < 3; axis++) {
                baseOffset[axis] = config.offset.spawn ? config.offset.sample(this, emitterTime, 0, axis) : 0;
                rotation[axis] = config.rotation.spawn ? config.rotation.sample(this, emitterTime, 0, axis) : 0;
                baseRate[axis] = config.rate.spawn ? config.rate.sample(this, emitterTime, 0, axis) : 0;
            }
            offset.set(baseOffset[0],baseOffset[1],baseOffset[2]); rotate();
        }
        private float random() {
            seed ^= seed << 13; seed ^= seed >>> 7; seed ^= seed << 17;
            return (seed >>> 40) * 0x1.0p-24f;
        }
        /** Exactly one native-style update per positive simulation timestamp, not per render pass. */
        public void advance(float age, float emitterTime, float relativeTime) {
            if (age <= elapsed) return;
            float dt = age-elapsed; elapsed = age;
            for (int axis = 0; axis < 3; axis++) {
                float off = baseOffset[axis];
                if (config.offset.update) off += config.offset.sample(this, emitterTime, relativeTime, axis);
                offset.setComponent(axis, off);
                if (config.rotation.update) rotation[axis] += config.rotation.sample(this, emitterTime, relativeTime, axis);
                float rate = baseRate[axis];
                if (config.rate.update) rate += config.rate.sample(this, emitterTime, relativeTime, axis);
                rotation[axis] += rate * dt;
            }
            rotate();
        }
        public float rotationTurns(int axis) { return rotation[axis]; }
        // UE MakeFromEuler maps xyz to Roll/Pitch/Yaw; SinTab drops the low two rotator bits.
        private static float sin(float turns, boolean cosine) {
            int rotator = (int)(turns * 360f * (32768f / 180f));
            int index = ((rotator + (cosine ? 16384 : 0)) >> 2) & 16383;
            return SIN[index];
        }
        private void rotate() {
            float sr=sin(rotation[0],false), cr=sin(rotation[0],true);
            float sp=sin(rotation[1],false), cp=sin(rotation[1],true);
            float sy=sin(rotation[2],false), cy=sin(rotation[2],true);
            float x=offset.x,y=offset.y,z=offset.z;
            offset.set(x*cp*cy + y*(sr*sp*cy-cr*sy) - z*(cr*sp*cy+sr*sy),
                    x*cp*sy + y*(sr*sp*sy+cr*cy) + z*(cy*sr-cr*sp*sy),
                    x*sp-y*sr*cp+z*cr*cp);
        }
    }
}
