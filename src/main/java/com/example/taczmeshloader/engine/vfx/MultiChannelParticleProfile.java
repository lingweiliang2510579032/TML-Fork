package com.example.taczmeshloader.engine.vfx;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Immutable opt-in multi-channel particle material descriptor supporting the unified 5+1 texture
 * contract (main, mask, dissolve, twist, wave, motion vector + flipbook) alongside soft-particle
 * depth fade, premultiplied alpha, time-of-day light modulation, and OnePass HDR tone gating.
 */
public final class MultiChannelParticleProfile {
    public static final MultiChannelParticleProfile DISABLED = new MultiChannelParticleProfile(
            false, "", "", "", "", "", "",
            1, 1, 0f,
            false, 0f,
            false, 1.0f, 1.0f,
            false
    );

    public final boolean enabled;
    public final String mainTex;
    public final String maskTex;
    public final String dissolveTex;
    public final String twistTex;
    public final String waveTex;
    public final String motionVectorTex;

    public final int flipbookCols;
    public final int flipbookRows;
    public final float flipbookFps;

    public final boolean softParticle;
    public final float invFade;

    public final boolean premultiplyAlpha;
    public final float todLightWeight;
    public final float hdrScale;
    public final boolean onePassLinearHdr;

    private MultiChannelParticleProfile(boolean enabled,
                                        String mainTex, String maskTex, String dissolveTex,
                                        String twistTex, String waveTex, String motionVectorTex,
                                        int flipbookCols, int flipbookRows, float flipbookFps,
                                        boolean softParticle, float invFade,
                                        boolean premultiplyAlpha, float todLightWeight, float hdrScale,
                                        boolean onePassLinearHdr) {
        this.enabled = enabled;
        this.mainTex = mainTex;
        this.maskTex = maskTex;
        this.dissolveTex = dissolveTex;
        this.twistTex = twistTex;
        this.waveTex = waveTex;
        this.motionVectorTex = motionVectorTex;
        this.flipbookCols = flipbookCols;
        this.flipbookRows = flipbookRows;
        this.flipbookFps = flipbookFps;
        this.softParticle = softParticle;
        this.invFade = invFade;
        this.premultiplyAlpha = premultiplyAlpha;
        this.todLightWeight = todLightWeight;
        this.hdrScale = hdrScale;
        this.onePassLinearHdr = onePassLinearHdr;
    }

    public int channelCount() {
        int c = 0;
        if (!mainTex.isEmpty()) c++;
        if (!maskTex.isEmpty()) c++;
        if (!dissolveTex.isEmpty()) c++;
        if (!twistTex.isEmpty()) c++;
        if (!waveTex.isEmpty()) c++;
        if (!motionVectorTex.isEmpty()) c++;
        return c;
    }

    public static MultiChannelParticleProfile parse(@Nullable JsonObject obj) {
        if (obj == null) return DISABLED;
        if (obj.has("enabled") && obj.get("enabled").isJsonPrimitive() && !obj.get("enabled").getAsBoolean()) {
            return DISABLED;
        }
        String main = optStr(obj, "main", "");
        String mask = optStr(obj, "mask", "");
        String dissolve = optStr(obj, "dissolve", "");
        String twist = optStr(obj, "twist", "");
        String wave = optStr(obj, "wave", "");
        String mv = optStr(obj, "motion_vector", "");
        if (main.isEmpty() && mask.isEmpty() && dissolve.isEmpty() && twist.isEmpty()) {
            return DISABLED;
        }
        int cols = Math.max(1, Math.min(32, (int) optFloat(obj, "flipbook_cols", 1f)));
        int rows = Math.max(1, Math.min(32, (int) optFloat(obj, "flipbook_rows", 1f)));
        float fps = Math.max(0f, Math.min(120f, optFloat(obj, "flipbook_fps", 0f)));
        float invFade = Math.max(0f, Math.min(64f, optFloat(obj, "soft_inv_fade", 0f)));
        boolean soft = optBool(obj, "soft_particle", invFade > 0f) && invFade > 0f;
        boolean pma = optBool(obj, "premultiply_alpha", false);
        float tod = Math.max(0f, Math.min(2f, optFloat(obj, "tod_light_weight", 1.0f)));
        float hdr = Math.max(0f, Math.min(16f, optFloat(obj, "hdr_scale", 1.0f)));
        boolean onePass = optBool(obj, "one_pass_linear_hdr", false);
        return new MultiChannelParticleProfile(
                true, main, mask, dissolve, twist, wave, mv,
                cols, rows, fps, soft, invFade, pma, tod, hdr, onePass);
    }

    private static String optStr(JsonObject o, String k, String d) {
        JsonElement e = o.get(k);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString())
                ? e.getAsString().trim().toLowerCase(Locale.ROOT) : d;
    }

    private static boolean optBool(JsonObject o, String k, boolean d) {
        JsonElement e = o.get(k);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean())
                ? e.getAsBoolean() : d;
    }

    private static float optFloat(JsonObject o, String k, float d) {
        JsonElement e = o.get(k);
        float v = (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber())
                ? e.getAsFloat() : d;
        return Float.isFinite(v) ? v : d;
    }
}
