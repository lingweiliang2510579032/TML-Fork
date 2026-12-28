package com.example.taczmeshloader.killicon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure server-safe definition for a data-driven HUD kill icon ({@code tml/killicons/*.json}).
 */
public final class KillIconDefinition {

    public static final int DEFAULT_WIDTH = 84;
    public static final int DEFAULT_HEIGHT = 64;
    public static final float DEFAULT_Y_PERCENT = 0.82f;
    public static final float DEFAULT_DURATION_SEC = 2.2f;

    public final ResourceLocation id;
    public final String displayNameKey;
    @Nullable public final ResourceLocation icon;
    public final ResourceLocation texture;
    @Nullable public final ResourceLocation headshotTexture;
    public final Map<Integer, ResourceLocation> streakTextures;
    public final int width;
    public final int height;
    public final float yPercent;
    public final float durationSec;
    public final float[] colorScale;
    @Nullable public final ResourceLocation sound;
    public final float soundVolume;
    public final float soundPitch;
    public final List<String> compatibleTags;
    public final Map<String, VariantOverride> variants;

    public KillIconDefinition(
            ResourceLocation id,
            String displayNameKey,
            @Nullable ResourceLocation icon,
            ResourceLocation texture,
            @Nullable ResourceLocation headshotTexture,
            Map<Integer, ResourceLocation> streakTextures,
            int width,
            int height,
            float yPercent,
            float durationSec,
            @Nullable float[] colorScale,
            @Nullable ResourceLocation sound,
            float soundVolume,
            float soundPitch,
            List<String> compatibleTags,
            Map<String, VariantOverride> variants) {
        this.id = id;
        this.displayNameKey = displayNameKey != null ? displayNameKey : "";
        this.icon = icon;
        this.texture = texture;
        this.headshotTexture = headshotTexture;
        this.streakTextures = (streakTextures == null || streakTextures.isEmpty())
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(streakTextures));
        this.width = Math.max(16, Math.min(512, width));
        this.height = Math.max(16, Math.min(512, height));
        this.yPercent = normalizePercentFraction(yPercent);
        this.durationSec = clamp(durationSec, 0.2f, 10.0f, DEFAULT_DURATION_SEC);
        this.colorScale = (colorScale != null && colorScale.length >= 3)
                ? new float[]{colorScale[0], colorScale[1], colorScale[2]}
                : new float[]{1.0f, 1.0f, 1.0f};
        this.sound = sound;
        this.soundVolume = sanitizePositive(soundVolume, 0.8f, 4.0f);
        this.soundPitch = clamp(soundPitch, 0.25f, 4.0f, 1.0f);
        this.compatibleTags = (compatibleTags == null || compatibleTags.isEmpty())
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(compatibleTags));
        this.variants = (variants == null || variants.isEmpty())
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(variants));
    }

    public VariantOverride resolveVariant(@Nullable String skinId) {
        if (variants.isEmpty()) return VariantOverride.EMPTY;
        if (skinId != null && !skinId.isBlank()) {
            VariantOverride exact = variants.get(skinId.trim().toLowerCase(Locale.ROOT));
            if (exact != null) return exact;
        }
        VariantOverride base = variants.get("base");
        return base != null ? base : VariantOverride.EMPTY;
    }

    public ResourceLocation resolveTexture(@Nullable String skinId, int streakCount, boolean headshot) {
        VariantOverride v = resolveVariant(skinId);
        if (headshot && v.headshotTexture != null) return v.headshotTexture;
        if (headshot && headshotTexture != null) return headshotTexture;
        if (v.texture != null) return v.texture;
        if (streakCount >= 2 && !streakTextures.isEmpty()) {
            int bestStage = -1;
            ResourceLocation bestTex = null;
            for (Map.Entry<Integer, ResourceLocation> e : streakTextures.entrySet()) {
                int stage = e.getKey();
                if (stage <= streakCount && stage > bestStage && e.getValue() != null) {
                    bestStage = stage;
                    bestTex = e.getValue();
                }
            }
            if (bestTex != null) return bestTex;
        }
        return texture;
    }

    public float[] resolveColorScale(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        if (v.colorScale != null) {
            return new float[]{v.colorScale[0], v.colorScale[1], v.colorScale[2]};
        }
        return new float[]{colorScale[0], colorScale[1], colorScale[2]};
    }

    @Nullable
    public ResourceLocation resolveSound(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        return v.sound != null ? v.sound : sound;
    }

    @Nullable
    public static KillIconDefinition parse(@Nullable ResourceLocation id, @Nullable String rawJson) {
        if (id == null || rawJson == null || rawJson.isBlank()) return null;
        String clean = stripJsonComments(rawJson);
        JsonReader reader = new JsonReader(new StringReader(clean));
        reader.setLenient(true);
        JsonElement el = JsonParser.parseReader(reader);
        if (el == null || !el.isJsonObject()) return null;
        return parse(id, el.getAsJsonObject());
    }

    @Nullable
    public static KillIconDefinition parse(@Nullable ResourceLocation id, @Nullable JsonObject root) {
        if (id == null || root == null) return null;

        ResourceLocation texture = normalizeTexture(optString(root, "texture", ""));
        if (texture == null) {
            texture = normalizeTexture(optString(root, "banner_texture", ""));
        }
        if (texture == null) return null;

        String displayNameKey = optString(root, "display_name_key", "");
        ResourceLocation icon = normalizeTexture(optString(root, "icon", ""));
        ResourceLocation headshotTexture = normalizeTexture(optString(root, "headshot_texture", ""));
        Map<Integer, ResourceLocation> streakTextures = parseStreakTextures(root.get("streak_textures"));

        int width = optInt(root, "width", DEFAULT_WIDTH);
        int height = optInt(root, "height", DEFAULT_HEIGHT);
        float yPercent = optFloat(root, "y_percent", DEFAULT_Y_PERCENT);
        float durationSec = optFloat(root, "duration_sec", DEFAULT_DURATION_SEC);
        float[] colorScale = optColorScale(root, "color_scale");

        ResourceLocation sound = normalizeSound(optString(root, "sound", ""));
        float soundVol = optFloat(root, "sound_volume", 0.8f);
        float soundPitch = optFloat(root, "sound_pitch", 1.0f);

        List<String> compatibleTags = parseTagList(root.get("compatible_tags"));
        Map<String, VariantOverride> variants = new LinkedHashMap<>();
        JsonElement varEl = root.get("variants");
        if (varEl != null && varEl.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : varEl.getAsJsonObject().entrySet()) {
                if (e.getValue() != null && e.getValue().isJsonObject()) {
                    String key = e.getKey().trim().toLowerCase(Locale.ROOT);
                    if (!key.isEmpty()) {
                        variants.put(key, parseVariant(e.getValue().getAsJsonObject()));
                    }
                }
            }
        }

        return new KillIconDefinition(
                id, displayNameKey, icon, texture, headshotTexture, streakTextures,
                width, height, yPercent, durationSec, colorScale,
                sound, soundVol, soundPitch, compatibleTags, variants);
    }

    public static float normalizePercentFraction(float raw) {
        if (!Float.isFinite(raw)) return DEFAULT_Y_PERCENT;
        float frac = raw > 1.0f ? raw * 0.01f : raw;
        return Math.max(0.0f, Math.min(1.0f, frac));
    }

    @Nullable
    public static ResourceLocation normalizeTexture(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String path = rl.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        String low = path.toLowerCase(Locale.ROOT);
        if (!low.endsWith(".png") && !low.endsWith(".jpg") && !low.endsWith(".jpeg")) {
            path = path + ".png";
        }
        return ResourceLocation.tryBuild(rl.getNamespace(), path);
    }

    @Nullable
    public static ResourceLocation normalizeSound(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        return ResourceLocation.tryParse(raw.trim());
    }

    public static String stripJsonComments(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder out = new StringBuilder(input.length());
        boolean inStr = false;
        boolean inLine = false;
        boolean inBlock = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            char next = i + 1 < input.length() ? input.charAt(i + 1) : 0;
            if (inLine) {
                if (c == '\n') {
                    inLine = false;
                    out.append(c);
                }
                continue;
            }
            if (inBlock) {
                if (c == '*' && next == '/') {
                    inBlock = false;
                    i++;
                }
                continue;
            }
            if (inStr) {
                out.append(c);
                if (c == '\\' && i + 1 < input.length()) {
                    out.append(input.charAt(++i));
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
                out.append(c);
            } else if (c == '/' && next == '/') {
                inLine = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlock = true;
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static Map<Integer, ResourceLocation> parseStreakTextures(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) return Collections.emptyMap();
        Map<Integer, ResourceLocation> out = new LinkedHashMap<>();
        if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
                if (e.getValue() == null || !e.getValue().isJsonPrimitive()) continue;
                try {
                    int stage = Integer.parseInt(e.getKey().trim());
                    ResourceLocation tex = normalizeTexture(e.getValue().getAsString());
                    if (stage >= 1 && tex != null) out.put(stage, tex);
                } catch (NumberFormatException ignored) {
                }
            }
        } else if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                JsonElement item = arr.get(i);
                if (item != null && item.isJsonPrimitive()) {
                    ResourceLocation tex = normalizeTexture(item.getAsString());
                    if (tex != null) out.put(i + 2, tex);
                }
            }
        }
        return out;
    }

    private static VariantOverride parseVariant(JsonObject obj) {
        ResourceLocation tex = normalizeTexture(optString(obj, "texture", ""));
        ResourceLocation hsTex = normalizeTexture(optString(obj, "headshot_texture", ""));
        ResourceLocation sound = normalizeSound(optString(obj, "sound", ""));
        float[] colorScale = optColorScale(obj, "color_scale");
        return new VariantOverride(tex, hsTex, sound, colorScale);
    }

    private static List<String> parseTagList(@Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (item != null && item.isJsonPrimitive()) {
                String norm = item.getAsString().trim().toLowerCase(Locale.ROOT);
                if (!norm.isEmpty() && !out.contains(norm)) out.add(norm);
            }
        }
        return out;
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) ? el.getAsString() : fallback;
    }

    private static int optInt(JsonObject obj, String key, int fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) ? el.getAsInt() : fallback;
    }

    private static float optFloat(JsonObject obj, String key, float fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            float v = el.getAsFloat();
            return Float.isFinite(v) ? v : fallback;
        }
        return fallback;
    }

    @Nullable
    private static float[] optColorScale(JsonObject obj, String key) {
        if (!obj.has(key)) return null;
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonArray()) return null;
        JsonArray arr = el.getAsJsonArray();
        if (arr.size() < 3) return null;
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) {
            JsonElement c = arr.get(i);
            float v = (c != null && c.isJsonPrimitive() && c.getAsJsonPrimitive().isNumber()) ? c.getAsFloat() : 1.0f;
            out[i] = Float.isFinite(v) ? Math.max(0.0f, Math.min(8.0f, v)) : 1.0f;
        }
        return out;
    }

    private static float clamp(float val, float min, float max, float fallback) {
        if (!Float.isFinite(val)) return fallback;
        return Math.max(min, Math.min(max, val));
    }

    private static float sanitizePositive(float val, float fallback, float max) {
        if (!Float.isFinite(val) || val <= 0f) return fallback;
        return Math.min(val, max);
    }

    public static final class VariantOverride {
        public static final VariantOverride EMPTY = new VariantOverride(null, null, null, null);

        @Nullable public final ResourceLocation texture;
        @Nullable public final ResourceLocation headshotTexture;
        @Nullable public final ResourceLocation sound;
        @Nullable public final float[] colorScale;

        public VariantOverride(
                @Nullable ResourceLocation texture,
                @Nullable ResourceLocation headshotTexture,
                @Nullable ResourceLocation sound,
                @Nullable float[] colorScale) {
            this.texture = texture;
            this.headshotTexture = headshotTexture;
            this.sound = sound;
            this.colorScale = colorScale;
        }
    }
}
