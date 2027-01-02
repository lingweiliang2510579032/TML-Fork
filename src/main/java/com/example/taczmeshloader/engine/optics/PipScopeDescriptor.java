package com.example.taczmeshloader.engine.optics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;

/**
 * Immutable opt-in descriptor for optional Picture-in-Picture (PiP) secondary optic render targets.
 * Actual RT copies MUST route through {@code FramebufferCompatLayer} to stay Oculus format-safe.
 */
public final class PipScopeDescriptor {
    public static final PipScopeDescriptor DISABLED = new PipScopeDescriptor(false, 256, 2.0f, true, 0.05f);

    public final boolean enabled;
    public final int resolution;
    public final float magnification;
    public final boolean stencilMasked;
    public final float lensRadius;

    private PipScopeDescriptor(boolean enabled, int resolution, float magnification,
                               boolean stencilMasked, float lensRadius) {
        this.enabled = enabled;
        this.resolution = resolution;
        this.magnification = magnification;
        this.stencilMasked = stencilMasked;
        this.lensRadius = lensRadius;
    }

    public static PipScopeDescriptor parse(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("pip_scope") || !extras.get("pip_scope").isJsonObject()) {
            return DISABLED;
        }
        JsonObject o = extras.getAsJsonObject("pip_scope");
        if (o.has("enabled") && o.get("enabled").isJsonPrimitive() && !o.get("enabled").getAsBoolean()) {
            return DISABLED;
        }
        int res = Math.max(128, Math.min(1024, (int) optFloat(o, "resolution", 256f)));
        float mag = Math.max(1.0f, Math.min(16.0f, optFloat(o, "magnification", 2.0f)));
        boolean stencil = !o.has("stencil_masked") || o.get("stencil_masked").getAsBoolean();
        float radius = Math.max(0.01f, Math.min(0.5f, optFloat(o, "lens_radius", 0.45f)));
        return new PipScopeDescriptor(true, res, mag, stencil, radius);
    }

    private static float optFloat(JsonObject o, String k, float d) {
        JsonElement e = o.get(k);
        float v = (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : d;
        return Float.isFinite(v) ? v : d;
    }
}
