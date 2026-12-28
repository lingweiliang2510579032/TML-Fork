package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable, per-presentation calibration. No built-in skin or asset selection. */
public final class NativeCalibration {
    private final Map<String, Skin> skins;
    private final Map<String, Map<String, Map<String, Matrix4f>>> inspectionGrips;

    private NativeCalibration(Map<String, Skin> skins,
                              Map<String, Map<String, Map<String, Matrix4f>>> inspectionGrips) {
        this.skins = Map.copyOf(skins);
        this.inspectionGrips = Map.copyOf(inspectionGrips);
    }

    private static final class Endpoint {
        private final float[] grip;
        private final Matrix4f layout;
        private final float clearance;
        private final float[] armOffset;
        private final Quaternionf forearmOffset;

        private Endpoint(float[] grip, float[] rowMajor, float clearance, float[] armOffset, Quaternionf forearmOffset) {
            this.grip = grip;
            this.clearance = clearance;
            this.armOffset = armOffset;
            this.forearmOffset = new Quaternionf(forearmOffset).normalize();
            this.layout = new Matrix4f();
            for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++)
                this.layout.set(c, r, rowMajor[4 * r + c]);
            // Retain the source matrix property flags; do not infer affine/identity.
            this.layout.assume(0);
        }
    }

    private static final class Skin {
        private final boolean identity;
        private final Endpoint[][] modes;
        private final Map<String, float[]> actionPoseRelease;

        private Skin(boolean identity, Endpoint[][] modes, Map<String, float[]> actionPoseRelease) {
            this.identity = identity;
            this.modes = modes;
            this.actionPoseRelease = actionPoseRelease;
        }
    }

    public static NativeCalibration read(JsonObject object) {
        if (object == null) throw bad("calibration", "object required");
        keys(object, "calibration", object.has("inspection_grips")
                ? new String[]{"schema", "skins", "inspection_grips"}
                : new String[]{"schema", "skins"});
        JsonElement version = object.get("schema");
        requireNumber(version, "schema");
        try {
            if (version.getAsBigDecimal().compareTo(BigDecimal.ONE) != 0)
                throw bad("schema", "expected 1");
        } catch (NumberFormatException ex) {
            throw bad("schema", "expected finite numeric 1");
        }
        JsonObject definitions = object(object.get("skins"), "skins");
        if (definitions.entrySet().isEmpty()) throw bad("skins", "must not be empty");
        Map<String, Skin> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : definitions.entrySet()) {
            String name = entry.getKey();
            if (name.isEmpty()) throw bad("skins", "empty skin name");
            String path = "skins." + name;
            JsonObject skin = object(entry.getValue(), path);
            keys(skin, path, skin.has("action_pose_release")
                    ? new String[]{"layout_space", "modes", "action_pose_release"}
                    : new String[]{"layout_space", "modes"});
            String space = string(skin.get("layout_space"), path + ".layout_space");
            if (!space.equals("identity") && !space.equals("camera_conjugate"))
                throw bad(path + ".layout_space", "expected identity or camera_conjugate");
            boolean identity = space.equals("identity");
            JsonObject modes = object(skin.get("modes"), path + ".modes");
            keys(modes, path + ".modes", "SMG", "SHOTGUN");
            Endpoint[][] endpoints = new Endpoint[2][2];
            String[] modeNames = {"SMG", "SHOTGUN"};
            String[] sideNames = {"left", "right"};
            for (int m = 0; m < 2; m++) {
                String mp = path + ".modes." + modeNames[m];
                JsonObject mode = object(modes.get(modeNames[m]), mp);
                keys(mode, mp, "left", "right");
                for (int s = 0; s < 2; s++) {
                    String sp = mp + "." + sideNames[s];
                    JsonObject side = object(mode.get(sideNames[s]), sp);
                    keys(side, sp, side.has("forearm_offset")
                            ? new String[]{"grip", "layout", "clearance_x_degrees", "arm_offset", "forearm_offset"}
                            : new String[]{"grip", "layout", "clearance_x_degrees", "arm_offset"});
                    float[] grip = vector(side.get("grip"), 12, sp + ".grip");
                    float[] layout = vector(side.get("layout"), 16, sp + ".layout");
                    float clearance = finite(side.get("clearance_x_degrees"), sp + ".clearance_x_degrees");
                    float[] offset = vector(side.get("arm_offset"), 3, sp + ".arm_offset");
                    Quaternionf forearmOffset = new Quaternionf();
                    if (side.has("forearm_offset")) {
                        float[] fq = vector(side.get("forearm_offset"), 4, sp + ".forearm_offset");
                        float lenSq = fq[0] * fq[0] + fq[1] * fq[1] + fq[2] * fq[2] + fq[3] * fq[3];
                        if (lenSq < 1e-8f) {
                            throw bad(sp + ".forearm_offset", "zero quaternion");
                        }
                        forearmOffset.set(fq[0], fq[1], fq[2], fq[3]).normalize();
                    }
                    if (identity) for (int i = 0; i < 16; i++)
                        if (layout[i] != (i % 5 == 0 ? 1f : 0f))
                            throw bad(sp + ".layout", "identity space requires an identity matrix");
                    endpoints[m][s] = new Endpoint(grip, layout, clearance, offset, forearmOffset);
                }
            }
            Map<String, float[]> releaseWindows = Map.of();
            if (skin.has("action_pose_release")) {
                String rp = path + ".action_pose_release";
                JsonObject releaseObj = object(skin.get("action_pose_release"), rp);
                Map<String, float[]> built = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> releaseEntry : releaseObj.entrySet()) {
                    String actionName = releaseEntry.getKey();
                    if (actionName.isEmpty()) throw bad(rp, "empty action name");
                    String ap = rp + "." + actionName;
                    float[] window = vector(releaseEntry.getValue(), 2, ap);
                    if (window[0] < 0f || window[1] < 0f) {
                        throw bad(ap, "expected non-negative [fadeOut, fadeIn] seconds");
                    }
                    built.put(actionName, window);
                }
                releaseWindows = Map.copyOf(built);
            }
            parsed.put(name, new Skin(identity, endpoints, releaseWindows));
        }
        Map<String, Map<String, Map<String, Matrix4f>>> grips = new LinkedHashMap<>();
        if (object.has("inspection_grips")) {
            JsonObject definitionsGrip = object(object.get("inspection_grips"), "inspection_grips");
            for (Map.Entry<String, JsonElement> entry : definitionsGrip.entrySet()) {
                String path = "inspection_grips." + entry.getKey();
                if (!parsed.containsKey(entry.getKey())) throw bad(path, "unknown skin");
                JsonObject modes = object(entry.getValue(), path);
                keys(modes, path, "SMG", "SHOTGUN");
                Map<String, Map<String, Matrix4f>> modeGrips = new LinkedHashMap<>();
                for (String modeName : new String[]{"SMG", "SHOTGUN"}) {
                    String mp = path + "." + modeName;
                    JsonObject mode = object(modes.get(modeName), mp);
                    keys(mode, mp, "left", "right");
                    Map<String, Matrix4f> sides = new LinkedHashMap<>();
                    for (String side : new String[]{"left", "right"}) {
                        String sp = mp + "." + side;
                        float[] rowMajor = vector(mode.get(side), 16, sp);
                        if (rowMajor[12] != 0f || rowMajor[13] != 0f || rowMajor[14] != 0f || rowMajor[15] != 1f)
                            throw bad(sp, "affine matrix required (last row 0,0,0,1)");
                        float[] columnMajor = new float[16];
                        for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++)
                            columnMajor[4 * c + r] = rowMajor[4 * r + c];
                        // Match the measured relative matrix loader, including JOML property flags.
                        sides.put(side, new Matrix4f().set(columnMajor));
                    }
                    modeGrips.put(modeName, Map.copyOf(sides));
                }
                grips.put(entry.getKey(), Map.copyOf(modeGrips));
            }
        }
        return new NativeCalibration(parsed, grips);
    }

    /** Validate the complete presentation skin set before publishing the presentation. */
    public void requireSkins(Set<String> expected) {
        if (expected == null || !skins.keySet().equals(expected))
            throw bad("skins", "declared skin keys must exactly equal the presentation skin keys");
    }

    /** Only exact endpoints select inspection grips; transitions retain the wrist path. */
    public boolean hasInspectionGrip(String skin, float weight) {
        checkWeight(weight);
        skin(skin);
        return (weight == 0f || weight == 1f) && inspectionGrips.containsKey(skin);
    }

    public Matrix4f inspectionTransform(Matrix4f frame, String skin, boolean left, float weight) {
        if (!hasInspectionGrip(skin, weight)) return handTransform(frame, skin, left, weight);
        Objects.requireNonNull(frame, "frame");
        Matrix4f stored = inspectionGrips.get(skin).get(weight == 0f ? "SMG" : "SHOTGUN")
                .get(left ? "left" : "right");
        return new Matrix4f(frame).mul(stored);
    }

    public float[] armOffset(String skin, boolean left, float weight) {
        checkWeight(weight);
        Skin selected = skin(skin);
        Endpoint a = selected.modes[0][left ? 0 : 1];
        Endpoint b = selected.modes[1][left ? 0 : 1];
        return new float[]{
                scalar(a.armOffset[0], b.armOffset[0], weight),
                scalar(a.armOffset[1], b.armOffset[1], weight),
                scalar(a.armOffset[2], b.armOffset[2], weight)
        };
    }

    /** Optional quaternion offset applied on top of SHOTGUN levelBasis in alignShotgunForearm. */
    public Quaternionf forearmOffset(String skin, boolean left, float weight) {
        checkWeight(weight);
        Skin selected = skin(skin);
        Endpoint a = selected.modes[0][left ? 0 : 1];
        Endpoint b = selected.modes[1][left ? 0 : 1];
        if (weight == 0f) return new Quaternionf(a.forearmOffset);
        if (weight == 1f) return new Quaternionf(b.forearmOffset);
        return new Quaternionf(a.forearmOffset).slerp(b.forearmOffset, weight).normalize();
    }

    /** Releases mode-specific layout/forearm pose offsets during shared choreography actions such as dual reload or inspect. */
    public float releaseWeight(String skin, String action, float seconds, float duration, float baseWeight) {
        checkWeight(baseWeight);
        Skin selected = skin(skin);
        if (baseWeight == 0f || action == null || selected.actionPoseRelease.isEmpty()
                || !Float.isFinite(seconds) || !Float.isFinite(duration) || duration <= 0f) {
            return baseWeight;
        }
        float[] window = selected.actionPoseRelease.get(action);
        if (window == null) return baseWeight;
        float enter = window[0] > 0f ? smoothstep(0f, window[0], seconds) : 1f;
        float exit = window[1] > 0f ? smoothstep(0f, window[1], duration - seconds) : 1f;
        float release = enter * exit;
        return Math.max(0f, Math.min(1f, baseWeight * (1f - release)));
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) return x >= edge1 ? 1f : 0f;
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    public Matrix4f handTransform(Matrix4f frame, String skin, boolean left, float weight) {
        checkWeight(weight);
        Skin selected = skin(skin);
        Objects.requireNonNull(frame, "frame");
        Endpoint a = selected.modes[0][left ? 0 : 1];
        Endpoint b = selected.modes[1][left ? 0 : 1];
        if (weight == 0) return endpoint(frame, a);
        if (weight == 1) return endpoint(frame, b);
        float[] ag = a.grip, bg = b.grip;
        Vector3f contact = new Vector3f(ag[0], ag[1], ag[2])
                .lerp(new Vector3f(bg[0], bg[1], bg[2]), weight).mulPosition(frame);
        Quaternionf mount = new Quaternionf().setFromNormalized(new Matrix3f(
                ag[3], ag[6], ag[9], ag[4], ag[7], ag[10], ag[5], ag[8], ag[11]));
        Quaternionf target = new Quaternionf().setFromNormalized(new Matrix3f(
                bg[3], bg[6], bg[9], bg[4], bg[7], bg[10], bg[5], bg[8], bg[11]));
        mount.slerp(target, weight).normalize();
        float degrees = scalar(a.clearance, b.clearance, weight);
        if (degrees != 0) {
            // Preserve sqrt -> radians cast -> multiply -> rotateX order.
            float clearance = (float) Math.sqrt(4f * weight * (1f - weight));
            mount.rotateX((float) Math.toRadians(degrees) * clearance);
        }
        Quaternionf orientation = frame.getUnnormalizedRotation(new Quaternionf()).normalize().mul(mount);
        return new Matrix4f().translationRotate(contact, orientation)
                .translate(scalar(a.armOffset[0], b.armOffset[0], weight),
                        scalar(a.armOffset[1], b.armOffset[1], weight),
                        scalar(a.armOffset[2], b.armOffset[2], weight));
    }

    private static Matrix4f endpoint(Matrix4f frame, Endpoint endpoint) {
        float[] c = endpoint.grip;
        Vector3f contact = new Vector3f(c[0], c[1], c[2]).mulPosition(frame);
        Quaternionf mount = new Quaternionf().setFromNormalized(new Matrix3f(
                c[3], c[6], c[9], c[4], c[7], c[10], c[5], c[8], c[11]));
        Quaternionf orientation = frame.getUnnormalizedRotation(new Quaternionf()).normalize().mul(mount);
        return new Matrix4f().translationRotate(contact, orientation)
                .translate(endpoint.armOffset[0], endpoint.armOffset[1], endpoint.armOffset[2]);
    }

    public Matrix4f correction(Matrix4f view, String skin, boolean left, float weight) {
        checkWeight(weight);
        Skin selected = skin(skin);
        // Intentionally do not inspect/invert view in identity space (including null/singular).
        if (selected.identity) return new Matrix4f();
        Objects.requireNonNull(view, "view");
        Matrix4f a = selected.modes[0][left ? 0 : 1].layout;
        Matrix4f b = selected.modes[1][left ? 0 : 1].layout;
        Matrix4f layout;
        if (weight == 0) layout = new Matrix4f(a);
        else if (weight == 1) layout = new Matrix4f(b);
        else {
            Vector3f position = a.getTranslation(new Vector3f())
                    .lerp(b.getTranslation(new Vector3f()), weight);
            Quaternionf rotation = a.getNormalizedRotation(new Quaternionf())
                    .slerp(b.getNormalizedRotation(new Quaternionf()), weight).normalize();
            layout = new Matrix4f().translationRotate(position, rotation);
        }
        return new Matrix4f(view).invert().mul(layout).mul(view);
    }

    private Skin skin(String name) {
        Skin value = name == null ? null : skins.get(name);
        if (value == null) throw bad("skin", "unknown skin: " + name);
        return value;
    }

    private static float scalar(float a, float b, float weight) {
        // Equal raw values must not gain a new arithmetic path (notably signed zero).
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b) ? a : a + (b - a) * weight;
    }

    private static void checkWeight(float weight) {
        if (!Float.isFinite(weight) || weight < 0 || weight > 1)
            throw bad("weight", "expected finite value in [0,1]");
    }

    private static JsonObject object(JsonElement value, String path) {
        if (value == null || !value.isJsonObject()) throw bad(path, "object required");
        return value.getAsJsonObject();
    }

    private static String string(JsonElement value, String path) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw bad(path, "string required");
        return value.getAsString();
    }

    private static void keys(JsonObject object, String path, String... names) {
        Set<String> allowed = Set.of(names);
        for (String key : object.keySet())
            if (!allowed.contains(key)) throw bad(path, "unknown key: " + key);
        for (String key : names)
            if (!object.has(key) || object.get(key).isJsonNull())
                throw bad(path, "missing/non-null key required: " + key);
    }

    private static void requireNumber(JsonElement value, String path) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw bad(path, "number required");
    }

    private static float finite(JsonElement value, String path) {
        requireNumber(value, path);
        final float result;
        try {
            result = value.getAsFloat();
        } catch (NumberFormatException ex) {
            throw bad(path, "finite float required");
        }
        if (!Float.isFinite(result)) throw bad(path, "finite float required");
        return result;
    }

    private static float[] vector(JsonElement value, int length, String path) {
        if (value == null || !value.isJsonArray()) throw bad(path, "array required");
        JsonArray array = value.getAsJsonArray();
        if (array.size() != length) throw bad(path, "expected " + length + " components");
        float[] values = new float[length];
        for (int i = 0; i < length; i++) values[i] = finite(array.get(i), path + "[" + i + "]");
        return values;
    }

    private static IllegalArgumentException bad(String path, String message) {
        return new IllegalArgumentException("Native calibration " + path + ": " + message);
    }
}
