package com.example.taczmeshloader.engine.rig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import javax.annotation.Nullable;

/**
 * Immutable opt-in configuration parsed from a geo model's {@code extras.native_rig} object.
 * Weapons that omit {@code extras.native_rig} (or set {@code "enabled": false}) stay 100% on
 * legacy rendering paths with zero behavioral change.
 *
 * <p>First-person hands ALWAYS render the player's own Minecraft arm model (Steve / Alex slim /
 * YSM skin); no external arm or glove geometry is ever referenced here.</p>
 */
public final class RigBoneProfile {
    public static final RigBoneProfile DISABLED = new RigBoneProfile(
            false, "", "", "", "", "", "", "",
            false, false, false,
            0f, 0f, 1f,
            0.28f, 0.28f,
            new Vector3f(-0.36f, -0.44f, 0.20f),
            new Vector3f(0.36f, -0.44f, 0.20f),
            new Vector3f(0f, -0.75f, 0f),
            new Vector3f(0f, -0.75f, 0f),
            new Quaternionf(),
            new Quaternionf(),
            1f, 1f,
            false,
            0.5f,
            25f, 0.35f,
            "ik",
            ""
    );

    public final boolean enabled;
    public final String leftHandBone;
    public final String leftForeArmBone;
    public final String leftUpperArmBone;
    public final String rightHandBone;
    public final String rightForeArmBone;
    public final String rightUpperArmBone;
    public final String cameraBone;

    public final boolean disableDefaultBob;
    public final boolean disableDefaultCrouchOffset;
    public final boolean disableDefaultSprintLean;

    public final float viewModelFov;
    public final float viewModelNearPlane;
    public final float armScale;

    public final float upperArmLength;
    public final float foreArmLength;
    public final Vector3f leftShoulderAnchor;
    public final Vector3f rightShoulderAnchor;
    public final Vector3f leftArmOffset;
    public final Vector3f rightArmOffset;
    public final Quaternionf leftForeArmOffsetQuat;
    public final Quaternionf rightForeArmOffsetQuat;

    public final float cameraPosScale;
    public final float cameraRotScale;
    public final boolean hideOutOfViewCap;
    public final float forearmAlignWeight;
    public final float maxCameraRotDeg;
    public final float maxCameraPosMeters;
    /** Arm placement mode: {@code "ik"} for wrist-socket two-bone IK, or {@code "fk"} for Bedrock arm-pivot bones. */
    public final String armMode;

    /** Reserved adapter format identifier (e.g. {@code "generic"} / future profiles); never hardcoded to any title. */
    public final String adapterHint;

    private RigBoneProfile(boolean enabled,
                           String leftHandBone, String leftForeArmBone, String leftUpperArmBone,
                           String rightHandBone, String rightForeArmBone, String rightUpperArmBone,
                           String cameraBone,
                           boolean disableDefaultBob, boolean disableDefaultCrouchOffset, boolean disableDefaultSprintLean,
                           float viewModelFov, float viewModelNearPlane, float armScale,
                           float upperArmLength, float foreArmLength,
                           Vector3f leftShoulderAnchor, Vector3f rightShoulderAnchor,
                           Vector3f leftArmOffset, Vector3f rightArmOffset,
                           Quaternionf leftForeArmOffsetQuat, Quaternionf rightForeArmOffsetQuat,
                           float cameraPosScale, float cameraRotScale,
                           boolean hideOutOfViewCap,
                           float forearmAlignWeight,
                           float maxCameraRotDeg, float maxCameraPosMeters,
                           String armMode,
                           String adapterHint) {
        this.enabled = enabled;
        this.leftHandBone = leftHandBone;
        this.leftForeArmBone = leftForeArmBone;
        this.leftUpperArmBone = leftUpperArmBone;
        this.rightHandBone = rightHandBone;
        this.rightForeArmBone = rightForeArmBone;
        this.rightUpperArmBone = rightUpperArmBone;
        this.cameraBone = cameraBone;
        this.disableDefaultBob = disableDefaultBob;
        this.disableDefaultCrouchOffset = disableDefaultCrouchOffset;
        this.disableDefaultSprintLean = disableDefaultSprintLean;
        this.viewModelFov = viewModelFov;
        this.viewModelNearPlane = viewModelNearPlane;
        this.armScale = armScale;
        this.upperArmLength = upperArmLength;
        this.foreArmLength = foreArmLength;
        this.leftShoulderAnchor = leftShoulderAnchor;
        this.rightShoulderAnchor = rightShoulderAnchor;
        this.leftArmOffset = leftArmOffset;
        this.rightArmOffset = rightArmOffset;
        this.leftForeArmOffsetQuat = leftForeArmOffsetQuat;
        this.rightForeArmOffsetQuat = rightForeArmOffsetQuat;
        this.cameraPosScale = cameraPosScale;
        this.cameraRotScale = cameraRotScale;
        this.hideOutOfViewCap = hideOutOfViewCap;
        this.forearmAlignWeight = forearmAlignWeight;
        this.maxCameraRotDeg = maxCameraRotDeg;
        this.maxCameraPosMeters = maxCameraPosMeters;
        this.armMode = "fk".equalsIgnoreCase(armMode) ? "fk" : "ik";
        this.adapterHint = adapterHint;
    }

    public boolean isFkArmMode() {
        return "fk".equals(this.armMode);
    }

    public boolean hasLeftArmBones() {
        return enabled && !leftHandBone.isEmpty();
    }

    public boolean hasRightArmBones() {
        return enabled && !rightHandBone.isEmpty();
    }

    public boolean hasCameraBone() {
        return enabled && !cameraBone.isEmpty();
    }

    /** Parses {@code extras.native_rig} from a gun geo JSON object; returns {@link #DISABLED} when absent. */
    public static RigBoneProfile parse(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("native_rig") || !extras.get("native_rig").isJsonObject()) {
            return DISABLED;
        }
        JsonObject o = extras.getAsJsonObject("native_rig");
        if (o.has("enabled") && o.get("enabled").isJsonPrimitive() && !o.get("enabled").getAsBoolean()) {
            return DISABLED;
        }
        boolean enabled = !o.has("enabled") || o.get("enabled").getAsBoolean();
        if (!enabled) return DISABLED;

        float fov = clampFinite(optFloat(o, "viewmodel_fov", optFloat(extras, "first_person_fov", 0f)), 0f, 90f, 0f);
        if (fov > 0f && fov < 20f) fov = 20f;
        float near = clampFinite(optFloat(o, "viewmodel_near", 0f), 0f, 0.25f, 0f);
        if (near > 0f && near < 0.005f) near = 0.005f;

        return new RigBoneProfile(
                true,
                optStr(o, "left_hand_bone", ""),
                optStr(o, "left_forearm_bone", ""),
                optStr(o, "left_upper_arm_bone", ""),
                optStr(o, "right_hand_bone", ""),
                optStr(o, "right_forearm_bone", ""),
                optStr(o, "right_upper_arm_bone", ""),
                optStr(o, "camera_bone", ""),
                optBool(o, "disable_default_bob", false),
                optBool(o, "disable_default_crouch_offset", false),
                optBool(o, "disable_default_sprint_lean", false),
                fov,
                near,
                clampFinite(optFloat(o, "arm_scale", 1.0f), 0.5f, 1.5f, 1.0f),
                clampFinite(optFloat(o, "upper_arm_length", 0.28f), 0.08f, 1.2f, 0.28f),
                clampFinite(optFloat(o, "forearm_length", 0.28f), 0.08f, 1.2f, 0.28f),
                optVec3(o, "left_shoulder_anchor", -0.36f, -0.44f, 0.20f),
                optVec3(o, "right_shoulder_anchor", 0.36f, -0.44f, 0.20f),
                optVec3(o, "left_arm_offset", 0f, -0.75f, 0f),
                optVec3(o, "right_arm_offset", 0f, -0.75f, 0f),
                optQuat(o, "left_forearm_offset_quat"),
                optQuat(o, "right_forearm_offset_quat"),
                clampFinite(optFloat(o, "camera_pos_scale", 1.0f), 0f, 3.0f, 1.0f),
                clampFinite(optFloat(o, "camera_rot_scale", 1.0f), 0f, 3.0f, 1.0f),
                optBool(o, "hide_out_of_view_cap", true),
                clampFinite(optFloat(o, "forearm_align_weight", 0.85f), 0f, 1.0f, 0.85f),
                clampFinite(optFloat(o, "max_camera_rot_deg", 25f), 1f, 60f, 25f),
                clampFinite(optFloat(o, "max_camera_pos_meters", 0.35f), 0.01f, 1.5f, 0.35f),
                optStr(o, "arm_mode", "ik"),
                optStr(o, "adapter_hint", "generic")
        );
    }

    private static String optStr(JsonObject o, String key, String dflt) {
        JsonElement e = o.get(key);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) ? e.getAsString().trim() : dflt;
    }

    private static boolean optBool(JsonObject o, String key, boolean dflt) {
        JsonElement e = o.get(key);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) ? e.getAsBoolean() : dflt;
    }

    private static float optFloat(JsonObject o, String key, float dflt) {
        JsonElement e = o.get(key);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : dflt;
    }

    private static float clampFinite(float v, float min, float max, float fallback) {
        if (!Float.isFinite(v)) return fallback;
        return Math.max(min, Math.min(max, v));
    }

    private static Vector3f optVec3(JsonObject o, String key, float dx, float dy, float dz) {
        JsonElement e = o.get(key);
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            if (a.size() >= 3) {
                float x = a.get(0).getAsFloat();
                float y = a.get(1).getAsFloat();
                float z = a.get(2).getAsFloat();
                if (Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z)) {
                    return new Vector3f(x, y, z);
                }
            }
        }
        return new Vector3f(dx, dy, dz);
    }

    private static Quaternionf optQuat(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            if (a.size() >= 4) {
                float x = a.get(0).getAsFloat();
                float y = a.get(1).getAsFloat();
                float z = a.get(2).getAsFloat();
                float w = a.get(3).getAsFloat();
                float lenSq = x * x + y * y + z * z + w * w;
                if (Float.isFinite(lenSq) && lenSq > 1e-8f) {
                    return new Quaternionf(x, y, z, w).normalize();
                }
            }
        }
        return new Quaternionf();
    }
}
