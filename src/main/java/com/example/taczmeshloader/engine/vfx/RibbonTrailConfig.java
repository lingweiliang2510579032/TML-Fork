package com.example.taczmeshloader.engine.vfx;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Immutable opt-in descriptor for ribbon/trail geometry strips built atop {@code render.RibbonHistory}.
 */
public final class RibbonTrailConfig {
    public static final RibbonTrailConfig DISABLED = new RibbonTrailConfig(
            false, 16, 0.08f, 0.0f, 0.35f, "stretch", "additive");

    public final boolean enabled;
    public final int maxSegments;
    public final float widthStart;
    public final float widthEnd;
    public final float lifetimeSec;
    public final String uvTileMode;
    public final String blendMode;

    private RibbonTrailConfig(boolean enabled, int maxSegments, float widthStart, float widthEnd,
                              float lifetimeSec, String uvTileMode, String blendMode) {
        this.enabled = enabled;
        this.maxSegments = maxSegments;
        this.widthStart = widthStart;
        this.widthEnd = widthEnd;
        this.lifetimeSec = lifetimeSec;
        this.uvTileMode = uvTileMode;
        this.blendMode = blendMode;
    }

    /** Linearly interpolates ribbon half-width at normalized age {@code u in [0, 1]}. */
    public float widthAt(float normalizedAge) {
        float u = Math.max(0f, Math.min(1f, normalizedAge));
        return widthStart + (widthEnd - widthStart) * u;
    }

    public static RibbonTrailConfig parse(@Nullable JsonObject o) {
        if (o == null) return DISABLED;
        if (o.has("enabled") && o.get("enabled").isJsonPrimitive() && !o.get("enabled").getAsBoolean()) {
            return DISABLED;
        }
        int segs = Math.max(2, Math.min(128, (int) optFloat(o, "max_segments", 24f)));
        float ws = Math.max(0.001f, Math.min(4f, optFloat(o, "width_start", 0.08f)));
        float we = Math.max(0f, Math.min(4f, optFloat(o, "width_end", 0.0f)));
        float life = Math.max(0.05f, Math.min(10f, optFloat(o, "lifetime_sec", 0.35f)));
        String uvMode = optStr(o, "uv_tile_mode", "stretch");
        String blend = optStr(o, "blend_mode", "additive");
        return new RibbonTrailConfig(true, segs, ws, we, life, uvMode, blend);
    }

    private static float optFloat(JsonObject o, String k, float d) {
        JsonElement e = o.get(k);
        float v = (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : d;
        return Float.isFinite(v) ? v : d;
    }

    private static String optStr(JsonObject o, String k, String d) {
        JsonElement e = o.get(k);
        return (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString())
                ? e.getAsString().trim().toLowerCase(Locale.ROOT) : d;
    }
}
