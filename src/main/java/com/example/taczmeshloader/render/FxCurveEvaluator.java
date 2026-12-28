package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Unified, allocation-free-on-eval curve evaluator supporting constant, step, linear,
 * cubic Hermite splines (in_tangent / out_tangent), and uniform float/vec3 ranges.
 */
public final class FxCurveEvaluator {

    public enum Mode {
        CONSTANT,
        STEP,
        LINEAR,
        CUBIC
    }

    /** 4-point Gauss-Legendre nodes/weights on [0, 1] for exact cubic polynomial quadrature. */
    private static final float[] GL4_NODES = {
            0.069431844f, 0.33000948f, 0.66999052f, 0.93056816f
    };
    private static final float[] GL4_WEIGHTS = {
            0.17392742f, 0.32607258f, 0.32607258f, 0.17392742f
    };

    private static final class Key {
        final float t;
        final float[] v;
        final float[] inTangent;
        final float[] outTangent;
        final Mode mode;
        final boolean hasInTangent;
        final boolean hasOutTangent;

        Key(float t, float[] v, float[] inTangent, float[] outTangent,
            boolean hasInTangent, boolean hasOutTangent, Mode mode) {
            this.t = t;
            this.v = v;
            this.inTangent = inTangent;
            this.outTangent = outTangent;
            this.hasInTangent = hasInTangent;
            this.hasOutTangent = hasOutTangent;
            this.mode = mode;
        }
    }

    private final int channels;
    private final Mode defaultMode;
    private final Key[] keys;
    private final FxCurveEvaluator uniformMin;
    private final FxCurveEvaluator uniformMax;

    private FxCurveEvaluator(int channels, Mode defaultMode, Key[] keys,
                             FxCurveEvaluator uniformMin, FxCurveEvaluator uniformMax) {
        this.channels = channels;
        this.defaultMode = defaultMode;
        this.keys = keys;
        this.uniformMin = uniformMin;
        this.uniformMax = uniformMax;
    }

    public int channels() {
        return channels;
    }

    public boolean isUniform() {
        return uniformMin != null && uniformMax != null;
    }

    public boolean isConstant() {
        return !isUniform() && keys.length == 1;
    }

    public static FxCurveEvaluator constant(float... values) {
        if (values == null || values.length == 0) {
            throw new IllegalArgumentException("Constant curve requires at least one channel");
        }
        float[] copy = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            copy[i] = requireFinite(values[i], "curve constant");
        }
        Key k = new Key(0f, copy, new float[values.length], new float[values.length], false, false, Mode.CONSTANT);
        return new FxCurveEvaluator(values.length, Mode.CONSTANT, new Key[]{k}, null, null);
    }

    public static FxCurveEvaluator fromArray(float[][] rows) {
        return fromArray(rows, Mode.LINEAR);
    }

    public static FxCurveEvaluator fromArray(float[][] rows, Mode mode) {
        if (rows == null || rows.length == 0 || rows[0].length < 2) return null;
        int ch = rows[0].length - 1;
        Key[] parsed = new Key[rows.length];
        for (int i = 0; i < rows.length; i++) {
            float[] row = rows[i];
            if (row == null || row.length != ch + 1) {
                throw new IllegalArgumentException("Inconsistent curve row width");
            }
            float t = requireFinite(row[0], "curve time");
            float[] vals = new float[ch];
            for (int c = 0; c < ch; c++) vals[c] = requireFinite(row[c + 1], "curve value");
            parsed[i] = new Key(t, vals, new float[ch], new float[ch], false, false, mode);
        }
        Arrays.sort(parsed, Comparator.comparingDouble(k -> k.t));
        if (mode == Mode.CUBIC) fillMissingCubicTangents(parsed, ch);
        return new FxCurveEvaluator(ch, mode, parsed, null, null);
    }

    public static FxCurveEvaluator parseOptional(JsonObject obj, String key, int expectedChannels, FxCurveEvaluator fallback) {
        if (obj == null || !obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) return fallback;
        return parse(el, expectedChannels);
    }

    /**
     * Parses a curve from:
     * <ul>
     *   <li>A scalar number (constant, broadcast to {@code expectedChannels})</li>
     *   <li>A flat numeric array (constant vecN when size == expectedChannels and not a 2D keyframe list)</li>
     *   <li>A legacy 2D array {@code [[t, v...], ...]} (linear)</li>
     *   <li>An array of keyframe objects {@code [{"t": ..., "v": ..., "in_tangent": ..., "out_tangent": ...}, ...]}</li>
     *   <li>A structured object {@code {"mode": "constant|step|linear|cubic|uniform", ...}}</li>
     * </ul>
     */
    public static FxCurveEvaluator parse(JsonElement element, int expectedChannels) {
        if (element == null || element.isJsonNull()) return null;
        if (expectedChannels < 1) throw new IllegalArgumentException("Curve channels must be >= 1");

        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            float val = requireFinite(element.getAsFloat(), "curve scalar");
            float[] v = new float[expectedChannels];
            Arrays.fill(v, val);
            return constant(v);
        }

        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            if (arr.isEmpty()) throw new IllegalArgumentException("Curve array is empty");
            JsonElement first = arr.get(0);
            if (first.isJsonPrimitive() && first.getAsJsonPrimitive().isNumber()) {
                float[] v = readChannels(arr, expectedChannels, "constant vector");
                return constant(v);
            }
            if (first.isJsonArray()) {
                return parseArrayTable(arr, expectedChannels, Mode.LINEAR);
            }
            if (first.isJsonObject()) {
                return parseKeyObjectList(arr, expectedChannels, Mode.LINEAR);
            }
            throw new IllegalArgumentException("Unsupported curve array element");
        }

        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            String modeRaw = optString(obj, "mode",
                    optString(obj, "interp",
                            optString(obj, "type", "")));
            String modeStr = modeRaw.toLowerCase(java.util.Locale.ROOT);

            if ("uniform".equals(modeStr) || "random".equals(modeStr)
                    || (modeStr.isEmpty() && ((obj.has("min") && obj.has("max"))
                    || (obj.has("min_curve") && obj.has("max_curve"))))) {
                JsonElement minEl = obj.has("min_curve") ? obj.get("min_curve") : obj.get("min");
                JsonElement maxEl = obj.has("max_curve") ? obj.get("max_curve") : obj.get("max");
                if (minEl == null || maxEl == null) {
                    throw new IllegalArgumentException("Uniform curve requires min and max");
                }
                FxCurveEvaluator minEval = parse(minEl, expectedChannels);
                FxCurveEvaluator maxEval = parse(maxEl, expectedChannels);
                return new FxCurveEvaluator(expectedChannels, Mode.LINEAR, new Key[0], minEval, maxEval);
            }

            if ("constant".equals(modeStr) || (modeStr.isEmpty() && obj.has("value") && !obj.has("keys") && !obj.has("points"))) {
                JsonElement valEl = obj.has("value") ? obj.get("value") : obj.get("v");
                if (valEl == null) throw new IllegalArgumentException("Constant curve requires value");
                return parse(valEl, expectedChannels);
            }

            Mode mode = parseMode(modeStr.isEmpty() ? "linear" : modeStr);
            JsonElement keysEl = obj.has("keys") ? obj.get("keys") : obj.get("points");
            if (keysEl == null || !keysEl.isJsonArray()) {
                throw new IllegalArgumentException("Keyframe curve requires keys/points array");
            }
            JsonArray keysArr = keysEl.getAsJsonArray();
            if (keysArr.isEmpty()) throw new IllegalArgumentException("Curve keys array is empty");
            if (keysArr.get(0).isJsonArray()) {
                return parseArrayTable(keysArr, expectedChannels, mode);
            }
            if (keysArr.get(0).isJsonObject()) {
                return parseKeyObjectList(keysArr, expectedChannels, mode);
            }
            throw new IllegalArgumentException("Unsupported curve key element");
        }

        throw new IllegalArgumentException("Unsupported curve JSON element");
    }

    private static FxCurveEvaluator parseArrayTable(JsonArray rows, int expectedChannels, Mode mode) {
        if (rows.size() > 4096) throw new IllegalArgumentException("Curve key count exceeds 4096");
        Key[] parsed = new Key[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            JsonArray row = rows.get(i).getAsJsonArray();
            if (row.size() < 2) throw new IllegalArgumentException("Curve row requires [t, v...]");
            float t = requireFinite(row.get(0).getAsFloat(), "curve time");
            float[] vals = new float[expectedChannels];
            if (row.size() == 2 && expectedChannels > 1) {
                float scalar = requireFinite(row.get(1).getAsFloat(), "curve value");
                Arrays.fill(vals, scalar);
            } else {
                if (row.size() - 1 < expectedChannels) {
                    throw new IllegalArgumentException("Curve row has fewer channels than expected: " + row.size());
                }
                for (int c = 0; c < expectedChannels; c++) {
                    vals[c] = requireFinite(row.get(c + 1).getAsFloat(), "curve value");
                }
            }
            parsed[i] = new Key(t, vals, new float[expectedChannels], new float[expectedChannels], false, false, mode);
        }
        Arrays.sort(parsed, Comparator.comparingDouble(k -> k.t));
        if (mode == Mode.CUBIC) fillMissingCubicTangents(parsed, expectedChannels);
        return new FxCurveEvaluator(expectedChannels, mode, parsed, null, null);
    }

    private static FxCurveEvaluator parseKeyObjectList(JsonArray keysArr, int expectedChannels, Mode defaultMode) {
        if (keysArr.size() > 4096) throw new IllegalArgumentException("Curve key count exceeds 4096");
        Key[] parsed = new Key[keysArr.size()];
        boolean anyCubic = defaultMode == Mode.CUBIC;
        for (int i = 0; i < keysArr.size(); i++) {
            JsonObject kObj = keysArr.get(i).getAsJsonObject();
            JsonElement tEl = kObj.has("t") ? kObj.get("t") : kObj.get("time");
            if (tEl == null || !tEl.isJsonPrimitive() || !tEl.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException("Curve key requires numeric t/time");
            }
            float t = requireFinite(tEl.getAsFloat(), "curve time");
            JsonElement vEl = kObj.has("v") ? kObj.get("v") : kObj.get("value");
            if (vEl == null) throw new IllegalArgumentException("Curve key requires v/value");
            float[] vals = readChannels(vEl, expectedChannels, "curve key value");

            boolean hasIn = kObj.has("in_tangent");
            boolean hasOut = kObj.has("out_tangent");
            float[] inT = hasIn ? readChannels(kObj.get("in_tangent"), expectedChannels, "in_tangent") : new float[expectedChannels];
            float[] outT = hasOut ? readChannels(kObj.get("out_tangent"), expectedChannels, "out_tangent") : new float[expectedChannels];

            String keyModeStr = optString(kObj, "mode", optString(kObj, "interp", ""));
            Mode kMode = !keyModeStr.isEmpty() ? parseMode(keyModeStr.toLowerCase(java.util.Locale.ROOT))
                    : ((hasIn || hasOut) ? Mode.CUBIC : defaultMode);
            if (kMode == Mode.CUBIC) anyCubic = true;

            parsed[i] = new Key(t, vals, inT, outT, hasIn, hasOut, kMode);
        }
        Arrays.sort(parsed, Comparator.comparingDouble(k -> k.t));
        if (anyCubic) fillMissingCubicTangents(parsed, expectedChannels);
        return new FxCurveEvaluator(expectedChannels, anyCubic ? Mode.CUBIC : defaultMode, parsed, null, null);
    }

    private static void fillMissingCubicTangents(Key[] keys, int ch) {
        int n = keys.length;
        if (n < 2) return;
        for (int i = 0; i < n; i++) {
            Key cur = keys[i];
            if (cur.hasInTangent && cur.hasOutTangent) continue;
            for (int c = 0; c < ch; c++) {
                float auto;
                if (i == 0) {
                    float dt = Math.max(1e-5f, keys[1].t - cur.t);
                    auto = (keys[1].v[c] - cur.v[c]) / dt;
                } else if (i == n - 1) {
                    float dt = Math.max(1e-5f, cur.t - keys[n - 2].t);
                    auto = (cur.v[c] - keys[n - 2].v[c]) / dt;
                } else {
                    float dt = Math.max(1e-5f, keys[i + 1].t - keys[i - 1].t);
                    auto = (keys[i + 1].v[c] - keys[i - 1].v[c]) / dt;
                }
                if (!cur.hasInTangent) cur.inTangent[c] = auto;
                if (!cur.hasOutTangent) cur.outTangent[c] = auto;
            }
        }
    }

    public float eval(float t, int channel) {
        return eval(t, channel, 0.5f);
    }

    public float eval(float t, int channel, float seed01) {
        int ch = Math.max(0, Math.min(channels - 1, channel));
        if (isUniform()) {
            float lo = uniformMin.eval(t, ch, seed01);
            float hi = uniformMax.eval(t, ch, seed01);
            float s = seed01 < 0f ? 0f : (seed01 > 1f ? 1f : seed01);
            return lo + (hi - lo) * s;
        }
        int n = keys.length;
        if (n == 0) return 0f;
        if (n == 1 || t <= keys[0].t) return keys[0].v[ch];
        if (t >= keys[n - 1].t) return keys[n - 1].v[ch];

        int lo = 1, hi = n - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys[mid].t < t) lo = mid + 1;
            else hi = mid;
        }
        Key a = keys[lo - 1];
        Key b = keys[lo];
        return evalSegment(a, b, t, ch);
    }

    public void evalVec3(float t, float seed01, Vector3f out) {
        out.set(eval(t, 0, seed01),
                eval(t, Math.min(1, channels - 1), seed01),
                eval(t, Math.min(2, channels - 1), seed01));
    }

    private static float evalSegment(Key a, Key b, float t, int ch) {
        float dt = b.t - a.t;
        if (dt <= 1e-6f) return b.v[ch];
        float u = (t - a.t) / dt;
        return switch (a.mode) {
            case CONSTANT, STEP -> a.v[ch];
            case LINEAR -> a.v[ch] + (b.v[ch] - a.v[ch]) * u;
            case CUBIC -> {
                float u2 = u * u;
                float u3 = u2 * u;
                float h00 = 2f * u3 - 3f * u2 + 1f;
                float h10 = u3 - 2f * u2 + u;
                float h01 = -2f * u3 + 3f * u2;
                float h11 = u3 - u2;
                yield h00 * a.v[ch] + h10 * (a.outTangent[ch] * dt)
                        + h01 * b.v[ch] + h11 * (b.inTangent[ch] * dt);
            }
        };
    }

    /** Definite integral from 0 to t in normalized time coordinates. */
    public float integrate(float t, int channel) {
        return integrate(t, channel, 0.5f);
    }

    public float integrate(float t, int channel, float seed01) {
        if (t <= 0f) return 0f;
        int ch = Math.max(0, Math.min(channels - 1, channel));
        if (isUniform()) {
            float lo = uniformMin.integrate(t, ch, seed01);
            float hi = uniformMax.integrate(t, ch, seed01);
            float s = seed01 < 0f ? 0f : (seed01 > 1f ? 1f : seed01);
            return lo + (hi - lo) * s;
        }
        int n = keys.length;
        if (n == 0) return 0f;
        if (n == 1) return t * keys[0].v[ch];

        float sum = 0f;
        if (t <= keys[0].t) {
            return t * keys[0].v[ch];
        }
        if (keys[0].t > 0f) {
            sum += keys[0].t * keys[0].v[ch];
        }
        for (int i = 1; i < n; i++) {
            Key a = keys[i - 1];
            Key b = keys[i];
            if (t <= a.t) break;
            float segStart = Math.max(0f, a.t);
            float segEnd = Math.min(t, b.t);
            if (segEnd > segStart) {
                sum += integrateSegment(a, b, segStart, segEnd, ch);
            }
            if (t <= b.t) return sum;
        }
        if (t > keys[n - 1].t) {
            sum += (t - Math.max(0f, keys[n - 1].t)) * keys[n - 1].v[ch];
        }
        return sum;
    }

    private static float integrateSegment(Key a, Key b, float from, float to, int ch) {
        float span = to - from;
        if (span <= 0f) return 0f;
        return switch (a.mode) {
            case CONSTANT, STEP -> span * a.v[ch];
            case LINEAR -> 0.5f * span * (evalSegment(a, b, from, ch) + evalSegment(a, b, to, ch));
            case CUBIC -> {
                float acc = 0f;
                for (int q = 0; q < 4; q++) {
                    acc += GL4_WEIGHTS[q] * evalSegment(a, b, from + span * GL4_NODES[q], ch);
                }
                yield span * acc;
            }
        };
    }

    /** Samples this curve onto a sorted [t, c0, c1, ...] table for legacy array consumers. */
    public float[][] toLinearSamples(int sampleCount) {
        if (!isUniform() && defaultMode == Mode.LINEAR && keys.length > 0) {
            float[][] direct = new float[keys.length][1 + channels];
            for (int i = 0; i < keys.length; i++) {
                direct[i][0] = keys[i].t;
                System.arraycopy(keys[i].v, 0, direct[i], 1, channels);
            }
            return direct;
        }
        if (!isUniform() && keys.length == 1) {
            float[][] single = new float[1][1 + channels];
            single[0][0] = keys[0].t;
            System.arraycopy(keys[0].v, 0, single[0], 1, channels);
            return single;
        }
        int steps = Math.max(2, Math.min(256, sampleCount));
        float tMin = keys.length > 0 ? keys[0].t : 0f;
        float tMax = keys.length > 1 ? keys[keys.length - 1].t : 1f;
        if (tMax <= tMin) tMax = tMin + 1f;
        float[][] out = new float[steps][1 + channels];
        for (int i = 0; i < steps; i++) {
            float u = (float) i / (steps - 1);
            float t = tMin + (tMax - tMin) * u;
            out[i][0] = t;
            for (int c = 0; c < channels; c++) {
                out[i][c + 1] = eval(t, c, 0.5f);
            }
        }
        return out;
    }

    private static Mode parseMode(String s) {
        return switch (s) {
            case "constant", "const" -> Mode.CONSTANT;
            case "step", "hold" -> Mode.STEP;
            case "linear" -> Mode.LINEAR;
            case "cubic", "hermite", "spline", "bezier" -> Mode.CUBIC;
            default -> throw new IllegalArgumentException("Unsupported curve mode: " + s);
        };
    }

    private static float[] readChannels(JsonElement el, int expectedChannels, String label) {
        float[] out = new float[expectedChannels];
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            float scalar = requireFinite(el.getAsFloat(), label);
            Arrays.fill(out, scalar);
            return out;
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            if (arr.size() == 1 && expectedChannels > 1) {
                float scalar = requireFinite(arr.get(0).getAsFloat(), label);
                Arrays.fill(out, scalar);
                return out;
            }
            if (arr.size() < expectedChannels) {
                throw new IllegalArgumentException(label + " requires " + expectedChannels + " components");
            }
            for (int i = 0; i < expectedChannels; i++) {
                out[i] = requireFinite(arr.get(i).getAsFloat(), label);
            }
            return out;
        }
        throw new IllegalArgumentException(label + " must be numeric or array");
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : fallback;
    }

    private static float requireFinite(float v, String label) {
        if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite " + label);
        return v;
    }
}
