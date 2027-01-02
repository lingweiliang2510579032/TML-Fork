package com.example.taczmeshloader.engine.rig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/**
 * Generic 6-DoF first-person camera animation track supporting both sampled array format
 * ({@code times_seconds}, {@code local_positions}, {@code local_rotations_xyzw}) and Bedrock
 * keyframed camera bone objects ({@code bones.<cameraBone>.position/rotation}).
 */
public final class CameraBoneTrack {
    public static final class CameraSample {
        public final Vector3f position = new Vector3f();
        public final Quaternionf rotation = new Quaternionf();
        public float fovDeltaDeg;
        private final Vector3f eulerRadScratch = new Vector3f();

        public void reset() {
            position.zero();
            rotation.identity();
            fovDeltaDeg = 0f;
        }

        /** Extracts delta pitch/yaw/roll in degrees (XYZ order), clamped safely. */
        public void deltaEulerDeg(float maxDeg, Vector3f outDeg) {
            rotation.getEulerAnglesXYZ(eulerRadScratch);
            float pitch = clamp((float) Math.toDegrees(eulerRadScratch.x), -maxDeg, maxDeg);
            float yaw = clamp((float) Math.toDegrees(eulerRadScratch.y), -maxDeg, maxDeg);
            float roll = clamp((float) Math.toDegrees(eulerRadScratch.z), -maxDeg, maxDeg);
            outDeg.set(pitch, yaw, roll);
        }
    }

    private final float[] times;
    private final float[][] positions;
    private final float[][] rotations; // [x, y, z, w] continuous unit quaternions
    private final float[] fovDeltas;
    private final Quaternionf qScratchEnd = new Quaternionf();

    private CameraBoneTrack(float[] times, float[][] positions, float[][] rotations, float[] fovDeltas) {
        this.times = times;
        this.positions = positions;
        this.rotations = rotations;
        this.fovDeltas = fovDeltas;
        ensureQuaternionContinuity(this.rotations);
    }

    public float duration() {
        return times.length == 0 ? 0f : times[times.length - 1];
    }

    public int keyframeCount() {
        return times.length;
    }

    /** Zero-allocation sample into caller-owned {@code out}. */
    public void sample(float seconds, boolean loop, float posScale, float rotScale,
                       float maxPos, float maxRotDeg, CameraSample out) {
        out.reset();
        if (times.length == 0) return;
        float dur = duration();
        float t = (loop && dur > 0f) ? (Math.max(0f, seconds) % dur) : Math.max(0f, Math.min(dur, seconds));
        int hi = Arrays.binarySearch(times, t);
        if (hi < 0) hi = -hi - 1;
        hi = Math.min(hi, times.length - 1);
        int lo = Math.max(0, hi - 1);
        float alpha = (hi == lo || times[hi] <= times[lo]) ? 0f : (t - times[lo]) / (times[hi] - times[lo]);

        float px = (positions[lo][0] + (positions[hi][0] - positions[lo][0]) * alpha) * posScale;
        float py = (positions[lo][1] + (positions[hi][1] - positions[lo][1]) * alpha) * posScale;
        float pz = (positions[lo][2] + (positions[hi][2] - positions[lo][2]) * alpha) * posScale;
        out.position.set(clamp(px, -maxPos, maxPos), clamp(py, -maxPos, maxPos), clamp(pz, -maxPos, maxPos));

        float[] q0 = rotations[lo];
        float[] q1 = rotations[hi];
        out.rotation.set(q0[0], q0[1], q0[2], q0[3])
                .slerp(qScratchEnd.set(q1[0], q1[1], q1[2], q1[3]), alpha)
                .normalize();
        if (rotScale != 1.0f) {
            out.rotation.slerp(qScratchEnd.identity(), Math.max(0f, Math.min(1f, 1f - rotScale))).normalize();
        }
        // Guard against extreme rotations turning the player view upside down.
        float halfAngleDeg = (float) Math.toDegrees(Math.acos(clamp(Math.abs(out.rotation.w), 0f, 1f)));
        float angleDeg = halfAngleDeg * 2f;
        if (angleDeg > maxRotDeg && angleDeg > 1e-4f) {
            float keep = maxRotDeg / angleDeg;
            qScratchEnd.identity().slerp(out.rotation, keep).normalize();
            out.rotation.set(qScratchEnd);
        }
        out.fovDeltaDeg = fovDeltas[lo] + (fovDeltas[hi] - fovDeltas[lo]) * alpha;
    }

    /** Parses a sampled or Bedrock-keyframed camera track from JSON stream; returns null if bone missing. */
    @Nullable
    public static CameraBoneTrack parse(InputStream stream, String cameraBoneName) {
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return parse(JsonParser.parseReader(reader).getAsJsonObject(), cameraBoneName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    public static CameraBoneTrack parse(@Nullable JsonObject root, String cameraBoneName) {
        if (root == null) return null;
        if (root.has("times_seconds") && root.has("local_rotations_xyzw")) {
            return parseSampledArray(root);
        }
        if (root.has("bones") && root.get("bones").isJsonObject() && cameraBoneName != null && !cameraBoneName.isEmpty()) {
            JsonObject bones = root.getAsJsonObject("bones");
            if (bones.has(cameraBoneName) && bones.get(cameraBoneName).isJsonObject()) {
                return parseBedrockBone(bones.getAsJsonObject(cameraBoneName));
            }
        }
        return null;
    }

    @Nullable
    private static CameraBoneTrack parseSampledArray(JsonObject root) {
        JsonArray ts = root.getAsJsonArray("times_seconds");
        JsonArray rs = root.getAsJsonArray("local_rotations_xyzw");
        JsonArray ps = root.has("local_positions") ? root.getAsJsonArray("local_positions") : null;
        JsonArray fs = root.has("fov_deltas_deg") ? root.getAsJsonArray("fov_deltas_deg") : null;
        int n = ts.size();
        if (n == 0 || rs.size() != n) return null;

        float[] times = new float[n];
        float[][] positions = new float[n][3];
        float[][] rotations = new float[n][4];
        float[] fovs = new float[n];
        for (int i = 0; i < n; i++) {
            float t = ts.get(i).getAsFloat();
            if (!Float.isFinite(t) || t < 0f || (i > 0 && t < times[i - 1])) return null;
            times[i] = t;
            if (ps != null && i < ps.size()) {
                JsonArray p = ps.get(i).getAsJsonArray();
                positions[i][0] = safeFloat(p, 0);
                positions[i][1] = safeFloat(p, 1);
                positions[i][2] = safeFloat(p, 2);
            }
            JsonArray r = rs.get(i).getAsJsonArray();
            rotations[i][0] = safeFloat(r, 0);
            rotations[i][1] = safeFloat(r, 1);
            rotations[i][2] = safeFloat(r, 2);
            rotations[i][3] = r.size() > 3 ? r.get(3).getAsFloat() : 1f;
            if (fs != null && i < fs.size() && fs.get(i).isJsonPrimitive()) {
                float fv = fs.get(i).getAsFloat();
                fovs[i] = Float.isFinite(fv) ? fv : 0f;
            }
        }
        return new CameraBoneTrack(times, positions, rotations, fovs);
    }

    @Nullable
    private static CameraBoneTrack parseBedrockBone(JsonObject boneObj) {
        TreeMap<Float, float[]> posMap = new TreeMap<>();
        TreeMap<Float, float[]> rotMap = new TreeMap<>();
        readKeyframes(boneObj.get("position"), posMap);
        readKeyframes(boneObj.get("rotation"), rotMap);
        if (posMap.isEmpty() && rotMap.isEmpty()) return null;

        TreeMap<Float, Boolean> allTimes = new TreeMap<>();
        for (Float k : posMap.keySet()) allTimes.put(k, Boolean.TRUE);
        for (Float k : rotMap.keySet()) allTimes.put(k, Boolean.TRUE);
        int n = allTimes.size();
        float[] times = new float[n];
        float[][] positions = new float[n][3];
        float[][] rotations = new float[n][4];
        float[] fovs = new float[n];
        Quaternionf q = new Quaternionf();
        int idx = 0;
        for (Float t : allTimes.keySet()) {
            times[idx] = t;
            float[] p = sampleMapVec3(posMap, t);
            positions[idx][0] = p[0] / 16f;
            positions[idx][1] = p[1] / 16f;
            positions[idx][2] = p[2] / 16f;
            float[] euler = sampleMapVec3(rotMap, t);
            q.identity().rotationXYZ(
                    (float) Math.toRadians(euler[0]),
                    (float) Math.toRadians(euler[1]),
                    (float) Math.toRadians(euler[2])).normalize();
            rotations[idx][0] = q.x;
            rotations[idx][1] = q.y;
            rotations[idx][2] = q.z;
            rotations[idx][3] = q.w;
            idx++;
        }
        return new CameraBoneTrack(times, positions, rotations, fovs);
    }

    private static void readKeyframes(@Nullable JsonElement el, TreeMap<Float, float[]> out) {
        if (el == null) return;
        if (el.isJsonArray()) {
            JsonArray a = el.getAsJsonArray();
            out.put(0f, new float[]{safeFloat(a, 0), safeFloat(a, 1), safeFloat(a, 2)});
        } else if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
                try {
                    float t = Float.parseFloat(e.getKey());
                    if (!Float.isFinite(t) || t < 0f) continue;
                    JsonElement v = e.getValue();
                    if (v.isJsonArray()) {
                        JsonArray a = v.getAsJsonArray();
                        out.put(t, new float[]{safeFloat(a, 0), safeFloat(a, 1), safeFloat(a, 2)});
                    } else if (v.isJsonObject() && v.getAsJsonObject().has("post")) {
                        JsonArray a = v.getAsJsonObject().getAsJsonArray("post");
                        out.put(t, new float[]{safeFloat(a, 0), safeFloat(a, 1), safeFloat(a, 2)});
                    }
                } catch (RuntimeException ignored) {}
            }
        }
    }

    private static float[] sampleMapVec3(TreeMap<Float, float[]> map, float t) {
        if (map.isEmpty()) return new float[]{0f, 0f, 0f};
        Map.Entry<Float, float[]> floor = map.floorEntry(t);
        Map.Entry<Float, float[]> ceil = map.ceilingEntry(t);
        if (floor == null) return ceil.getValue();
        if (ceil == null || floor.getKey().equals(ceil.getKey())) return floor.getValue();
        float alpha = (t - floor.getKey()) / (ceil.getKey() - floor.getKey());
        float[] a = floor.getValue();
        float[] b = ceil.getValue();
        return new float[]{
                a[0] + (b[0] - a[0]) * alpha,
                a[1] + (b[1] - a[1]) * alpha,
                a[2] + (b[2] - a[2]) * alpha
        };
    }

    private static void ensureQuaternionContinuity(float[][] qs) {
        for (int i = 0; i < qs.length; i++) {
            float[] q = qs[i];
            float len = (float) Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
            if (!Float.isFinite(len) || len < 1e-8f) {
                q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f;
            } else {
                q[0] /= len; q[1] /= len; q[2] /= len; q[3] /= len;
            }
            if (i > 0) {
                float[] prev = qs[i - 1];
                float dot = q[0] * prev[0] + q[1] * prev[1] + q[2] * prev[2] + q[3] * prev[3];
                if (dot < 0f) {
                    q[0] = -q[0]; q[1] = -q[1]; q[2] = -q[2]; q[3] = -q[3];
                }
            }
        }
    }

    private static float safeFloat(JsonArray a, int i) {
        if (i >= a.size() || !a.get(i).isJsonPrimitive()) return 0f;
        float v = a.get(i).getAsFloat();
        return Float.isFinite(v) ? v : 0f;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
