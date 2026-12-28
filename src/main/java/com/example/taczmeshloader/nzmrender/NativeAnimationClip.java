package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;

/** Samples absolute NZM local poses and reflects them into the ActorX mesh space once. */
public final class NativeAnimationClip {
    private final String[] names;
    private final float[] times;
    private final float[][][] positions;
    private final float[][][] rotations;
    private final float[][][] scales;
    private final String sourceClip;
    private final Map<String, NativeSkeletalMesh.BonePose> sampled = new LinkedHashMap<>();

    public static NativeAnimationClip read(InputStream stream, boolean gzip) throws IOException {
        try (var buffered = new BufferedInputStream(stream, 65536);
             var reader = new InputStreamReader(gzip ? new GZIPInputStream(buffered) : buffered, StandardCharsets.UTF_8)) {
            return new NativeAnimationClip(JsonParser.parseReader(reader).getAsJsonObject(), null);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid native NZM animation", ex);
        }
    }

    /** Parses an animation file once and extracts every requested rig (or whole-file clip when rig is null). */
    static Map<String, NativeAnimationClip> readFile(InputStream stream, boolean gzip,
                                                     Collection<String> requestedRigs) throws IOException {
        try (var buffered = new BufferedInputStream(stream, 65536);
             var reader = new InputStreamReader(gzip ? new GZIPInputStream(buffered) : buffered, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, NativeAnimationClip> out = new LinkedHashMap<>();
            for (String rig : requestedRigs) {
                out.put(rig, rig == null ? new NativeAnimationClip(root, null) : rig(root, rig));
            }
            return out;
        } catch (RuntimeException ex) {
            throw new IOException("Invalid native NZM animation", ex);
        }
    }

    /** Authored whole-body files share their root timestamps across the three rigs. */
    public static NativeAnimationClip rig(JsonObject authored, String rig) {
        JsonObject tracks = authored.getAsJsonObject("rigs").getAsJsonObject(rig);
        return new NativeAnimationClip(tracks, authored.getAsJsonArray("times_seconds"));
    }

    private NativeAnimationClip(JsonObject data, JsonArray sharedTimes) {
        String path = data.has("source_psa") ? data.get("source_psa").getAsString().replace('\\', '/') : "";
        String filename = path.substring(path.lastIndexOf('/') + 1);
        sourceClip = filename.endsWith(".psa") ? filename.substring(0, filename.length() - 4) : "";
        JsonArray boneNames = data.getAsJsonArray("bone_names");
        names = new String[boneNames.size()];
        if (names.length == 0) throw new IllegalArgumentException("Empty native NZM animation skeleton");
        for (int b = 0; b < names.length; b++) {
            names[b] = boneNames.get(b).getAsString();
            if (sampled.put(names[b], new NativeSkeletalMesh.BonePose(
                    new Vector3f(), new Quaternionf(), new Vector3f(1))) != null) {
                throw new IllegalArgumentException("Duplicate native NZM animation bone");
            }
        }
        JsonArray timeData = sharedTimes == null ? data.getAsJsonArray("times_seconds") : sharedTimes;
        times = new float[timeData.size()];
        if (times.length == 0) throw new IllegalArgumentException("Empty native NZM animation");
        for (int f = 0; f < times.length; f++) {
            times[f] = finite(timeData.get(f).getAsFloat());
            if (times[f] < 0 || (f > 0 && times[f] <= times[f - 1])) {
                throw new IllegalArgumentException("Native NZM animation timestamps are not increasing");
            }
        }
        positions = tracks(data.getAsJsonArray("local_positions"), 3);
        rotations = tracks(data.getAsJsonArray("local_rotations_xyzw"), 4);
        scales = data.has("local_scales") ? tracks(data.getAsJsonArray("local_scales"), 3) : null;
        for (int f = 0; f < times.length; f++) for (int b = 0; b < names.length; b++) {
            // S_Y * R * S_Y: PSK vertices remain untouched in this runtime format.
            positions[f][b][1] = -positions[f][b][1];
            float[] q = rotations[f][b];
            q[0] = -q[0]; q[2] = -q[2];
            float length = (float) Math.sqrt(q[0]*q[0] + q[1]*q[1] + q[2]*q[2] + q[3]*q[3]);
            if (length < 1e-8f) throw new IllegalArgumentException("Zero native NZM animation quaternion");
            for (int c = 0; c < 4; c++) q[c] /= length;
            if (f > 0) {
                float[] previous = rotations[f - 1][b];
                float dot = 0;
                for (int c = 0; c < 4; c++) dot += q[c] * previous[c];
                if (dot < 0) for (int c = 0; c < 4; c++) q[c] = -q[c];
            }
        }
    }

    private float[][][] tracks(JsonArray frames, int components) {
        if (frames == null || frames.size() != times.length) throw new IllegalArgumentException("Native NZM frame count mismatch");
        float[][][] result = new float[times.length][names.length][components];
        for (int f = 0; f < times.length; f++) {
            JsonArray bones = frames.get(f).getAsJsonArray();
            if (bones.size() != names.length) throw new IllegalArgumentException("Native NZM bone count mismatch");
            for (int b = 0; b < names.length; b++) {
                JsonArray value = bones.get(b).getAsJsonArray();
                if (value.size() != components) throw new IllegalArgumentException("Native NZM vector size mismatch");
                for (int c = 0; c < components; c++) result[f][b][c] = finite(value.get(c).getAsFloat());
            }
        }
        return result;
    }

    private static float finite(float value) {
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite native NZM animation value");
        return value;
    }

    public float duration() { return times[times.length - 1]; }

    /** Empty for authored motion: source notifies must never be invented for a new clip. */
    public String sourceClip() { return sourceClip; }

    /** Returned poses are reused by this clip and valid until its next sample. */
    public Map<String, NativeSkeletalMesh.BonePose> sample(float seconds, boolean loop) {
        float duration = duration();
        float t = loop && duration > 0 ? Math.max(0, seconds) % duration : Math.max(0, Math.min(duration, seconds));
        int hi = Arrays.binarySearch(times, t);
        if (hi < 0) hi = -hi - 1;
        hi = Math.min(hi, times.length - 1);
        int lo = Math.max(0, hi - 1);
        float alpha = hi == lo ? 0 : (t - times[lo]) / (times[hi] - times[lo]);
        Quaternionf end = new Quaternionf();
        for (int b = 0; b < names.length; b++) {
            NativeSkeletalMesh.BonePose pose = sampled.get(names[b]);
            float[] p0 = positions[lo][b], p1 = positions[hi][b];
            pose.position().set(p0).lerp(new Vector3f(p1), alpha);
            float[] q0 = rotations[lo][b], q1 = rotations[hi][b];
            pose.rotation().set(q0[0], q0[1], q0[2], q0[3])
                    .slerp(end.set(q1[0], q1[1], q1[2], q1[3]), alpha).normalize();
            if (scales == null) pose.scale().set(1);
            else pose.scale().set(scales[lo][b]).lerp(new Vector3f(scales[hi][b]), alpha);
        }
        return sampled;
    }

    public void overlay(Map<String, NativeSkeletalMesh.BonePose> pose, float seconds, Predicate<String> mask) {
        sample(seconds, false).forEach((name, value) -> { if (mask.test(name)) pose.put(name, value); });
    }
}
