package com.example.taczmeshloader.engine.material;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Immutable opt-in PBR v2 descriptor parsed from {@code extras.material_v2}.
 * Legacy packs omitting {@code material_v2} receive {@link #DISABLED} and execute zero extra
 * shader instructions or uniform writes.
 */
public final class UnifiedMaterialSchema {
    public static final int EXT_BIT_FLOW_OVERLAY = 1;
    public static final int EXT_BIT_DETAIL_NORMAL = 2;
    public static final int EXT_BIT_SH9_IBL = 4;
    public static final int EXT_BIT_MICRO_GLINT = 8;
    public static final int EXT_BIT_CAMO_4ZONE = 16;
    public static final int EXT_BIT_EXPLICIT_TANGENT = 32;

    public static final UnifiedMaterialSchema DISABLED = new UnifiedMaterialSchema(
            false, ChannelPackingSpec.DIALECT_GENERIC_PBR, ChannelPackingSpec.ORM,
            false, false, 1.0f,
            0f, 32f, 0.2f, 0f,
            0f, 0f, 0f, 0f,
            new float[]{1f, 1f, 1f, 1f}, new float[]{1f, 1f, 1f, 1f},
            new float[]{1f, 1f, 1f, 1f}, new float[]{1f, 1f, 1f, 1f},
            null
    );

    public final boolean enabled;
    public final ChannelPackingSpec.ShaderPackDialectAdapter dialect;
    public final ChannelPackingSpec packing;
    public final boolean onePassLinearHdr;
    public final boolean useSh9Probe;
    public final float envIntensity;
    public final float glintStrength;
    public final float glintScale;
    public final float glintRoughness;
    public final float glintSpeed;
    public final float camoW0, camoW1, camoW2, camoW3;
    public final float[] camoCol0, camoCol1, camoCol2, camoCol3;
    @Nullable public final EnvironmentProbeSystem.Sh9Probe customProbe;

    private UnifiedMaterialSchema(boolean enabled,
                                  ChannelPackingSpec.ShaderPackDialectAdapter dialect,
                                  ChannelPackingSpec packing,
                                  boolean onePassLinearHdr,
                                  boolean useSh9Probe,
                                  float envIntensity,
                                  float glintStrength, float glintScale, float glintRoughness, float glintSpeed,
                                  float camoW0, float camoW1, float camoW2, float camoW3,
                                  float[] camoCol0, float[] camoCol1, float[] camoCol2, float[] camoCol3,
                                  @Nullable EnvironmentProbeSystem.Sh9Probe customProbe) {
        this.enabled = enabled;
        this.dialect = dialect;
        this.packing = packing;
        this.onePassLinearHdr = onePassLinearHdr;
        this.useSh9Probe = useSh9Probe;
        this.envIntensity = envIntensity;
        this.glintStrength = glintStrength;
        this.glintScale = glintScale;
        this.glintRoughness = glintRoughness;
        this.glintSpeed = glintSpeed;
        this.camoW0 = camoW0;
        this.camoW1 = camoW1;
        this.camoW2 = camoW2;
        this.camoW3 = camoW3;
        this.camoCol0 = camoCol0;
        this.camoCol1 = camoCol1;
        this.camoCol2 = camoCol2;
        this.camoCol3 = camoCol3;
        this.customProbe = customProbe;
    }

    public int extFlagMask(int baseFlags) {
        if (!enabled) return baseFlags;
        int f = baseFlags;
        if (useSh9Probe) f |= EXT_BIT_SH9_IBL;
        if (glintStrength > 1e-4f) f |= EXT_BIT_MICRO_GLINT;
        if (camoW0 > 1e-4f || camoW1 > 1e-4f || camoW2 > 1e-4f || camoW3 > 1e-4f) f |= EXT_BIT_CAMO_4ZONE;
        return f;
    }

    /** Writes enabled v2 uniform entries into a mutable shader uniform map (leaves legacy keys untouched). */
    public void writeUniforms(Map<String, float[]> dst, boolean shaderPackActive, int colorInternalFormat) {
        if (!enabled) return;
        TonePipelineContract.Mode tone = TonePipelineContract.resolve(
                onePassLinearHdr, shaderPackActive, colorInternalFormat);
        dst.put("PbrOnePassMode", new float[]{tone.shaderValue});
        if (useSh9Probe) {
            EnvironmentProbeSystem.Sh9Probe p = customProbe != null ? customProbe : EnvironmentProbeSystem.STUDIO_DAYLIGHT;
            dst.put("PbrShAr", p.shAr.clone());
            dst.put("PbrShAg", p.shAg.clone());
            dst.put("PbrShAb", p.shAb.clone());
            dst.put("PbrShBr", p.shBr.clone());
            dst.put("PbrShBg", p.shBg.clone());
            dst.put("PbrShBb", p.shBb.clone());
            dst.put("PbrShC", p.shC.clone());
        }
        if (glintStrength > 1e-4f) {
            dst.put("PbrGlintParams", new float[]{glintStrength, glintScale, glintRoughness, glintSpeed});
        }
        if (camoW0 > 1e-4f || camoW1 > 1e-4f || camoW2 > 1e-4f || camoW3 > 1e-4f) {
            dst.put("PbrCamoWeights", new float[]{camoW0, camoW1, camoW2, camoW3});
            dst.put("PbrCamoCol0", camoCol0.clone());
            dst.put("PbrCamoCol1", camoCol1.clone());
            dst.put("PbrCamoCol2", camoCol2.clone());
            dst.put("PbrCamoCol3", camoCol3.clone());
        }
    }

    public static UnifiedMaterialSchema parse(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("material_v2") || !extras.get("material_v2").isJsonObject()) {
            return DISABLED;
        }
        JsonObject o = extras.getAsJsonObject("material_v2");
        if (o.has("enabled") && o.get("enabled").isJsonPrimitive() && !o.get("enabled").getAsBoolean()) {
            return DISABLED;
        }
        var dialect = ChannelPackingSpec.resolveDialect(optStr(o, "dialect", "generic_pbr"));
        var packing = ChannelPackingSpec.parsePacking(optStr(o, "packing", null), dialect.defaultPacking());
        boolean onePass = optBool(o, "one_pass_linear_hdr", dialect.prefersLinearHdrOutput());
        boolean useSh9 = optBool(o, "sh9_ibl", false);
        float envInt = clamp(optFloat(o, "env_intensity", 1.0f), 0f, 8f);
        EnvironmentProbeSystem.Sh9Probe probe = useSh9
                ? EnvironmentProbeSystem.bakeHemisphere(
                        new org.joml.Vector3f(0.32f, 0.52f, 0.92f),
                        new org.joml.Vector3f(0.76f, 0.84f, 0.96f),
                        new org.joml.Vector3f(0.16f, 0.19f, 0.24f),
                        envInt)
                : null;

        float[] glint = optVec4(o, "glint_params", 0f, 32f, 0.22f, 0f);
        float[] cw = optVec4(o, "camo_weights", 0f, 0f, 0f, 0f);
        return new UnifiedMaterialSchema(
                true, dialect, packing, onePass, useSh9, envInt,
                clamp(glint[0], 0f, 4f), Math.max(1f, glint[1]), clamp(glint[2], 0.04f, 1f), glint[3],
                clamp(cw[0], 0f, 1f), clamp(cw[1], 0f, 1f), clamp(cw[2], 0f, 1f), clamp(cw[3], 0f, 1f),
                optVec4(o, "camo_col0", 1f, 1f, 1f, 1f),
                optVec4(o, "camo_col1", 1f, 1f, 1f, 1f),
                optVec4(o, "camo_col2", 1f, 1f, 1f, 1f),
                optVec4(o, "camo_col3", 1f, 1f, 1f, 1f),
                probe
        );
    }

    private static String optStr(JsonObject o, String k, @Nullable String d) {
        JsonElement e = o.get(k);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) ? e.getAsString() : d;
    }

    private static boolean optBool(JsonObject o, String k, boolean d) {
        JsonElement e = o.get(k);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) ? e.getAsBoolean() : d;
    }

    private static float optFloat(JsonObject o, String k, float d) {
        JsonElement e = o.get(k);
        float v = (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : d;
        return Float.isFinite(v) ? v : d;
    }

    private static float[] optVec4(JsonObject o, String k, float x, float y, float z, float w) {
        float[] r = {x, y, z, w};
        JsonElement e = o.get(k);
        if (e != null && e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            for (int i = 0; i < Math.min(4, a.size()); i++) {
                float v = a.get(i).getAsFloat();
                if (Float.isFinite(v)) r[i] = v;
            }
        }
        return r;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
