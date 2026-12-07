package com.example.taczmeshloader.charm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Data-driven weapon charm definition parsed from gunpack / resourcepack
 * {@code assets/<ns>/tml/charms/<id>.json} or {@code data/<ns>/tml/charms/<id>.json}.
 */
public record CharmDefinition(
        ResourceLocation id,
        String displayNameKey,
        @Nullable ResourceLocation icon,
        @Nullable ResourceLocation model,
        @Nullable ResourceLocation texture,
        @Nullable ResourceLocation emissiveTexture,
        @Nullable ResourceLocation animation,
        @Nullable String idleAnimation,
        @Nullable String fireAnimation,
        float scale,
        @Nullable SpringChainSpec springChain,
        List<String> compatibleTags
) {
    public record SpringChainSpec(
            @Nullable String rootBone,
            List<String> bones,
            float gravity,
            float stiffness,
            float damping,
            float coneLimitDeg,
            float parentVelocityScale,
            float resetDistance
    ) {
        public static SpringChainSpec parse(JsonObject obj) {
            String rootBone = optString(obj, "root_bone");
            List<String> bones = parseStringList(obj.get("bones"));
            float gravity = optFloat(obj, "gravity", -14.0f);
            float stiffness = Math.max(0.0f, optFloat(obj, "stiffness", 42.0f));
            float damping = Math.max(0.0f, optFloat(obj, "damping", 7.5f));
            float coneLimit = Math.max(0.0f, Math.min(180.0f, optFloat(obj, "cone_limit_deg", 12.0f)));
            float parentVel = Math.max(0.0f, Math.min(2.0f, optFloat(obj, "parent_velocity_scale", 1.0f)));
            float resetDist = Math.max(0.05f, optFloat(obj, "reset_distance", 2.0f));
            return new SpringChainSpec(
                    rootBone,
                    Collections.unmodifiableList(bones),
                    gravity,
                    stiffness,
                    damping,
                    coneLimit,
                    parentVel,
                    resetDist
            );
        }
    }

    @Nullable
    public static CharmDefinition parse(ResourceLocation id, String rawJson) {
        if (id == null || rawJson == null || rawJson.isBlank()) return null;
        JsonElement el = JsonParser.parseString(stripJsonComments(rawJson));
        if (!el.isJsonObject()) return null;
        return parse(id, el.getAsJsonObject());
    }

    @Nullable
    public static CharmDefinition parse(ResourceLocation id, JsonObject obj) {
        if (id == null || obj == null) return null;
        String defaultNs = id.getNamespace();
        String nameKey = optString(obj, "display_name_key");
        if (nameKey == null) {
            nameKey = "charm." + id.getNamespace() + "." + id.getPath() + ".name";
        }

        ResourceLocation icon = resolveResource(optString(obj, "icon"), defaultNs, "textures/", ".png");
        ResourceLocation model = resolveResource(optString(obj, "model"), defaultNs, "geo/", ".geo.json");
        ResourceLocation texture = resolveResource(optString(obj, "texture"), defaultNs, "textures/", ".png");
        ResourceLocation emissive = resolveResource(optString(obj, "emissive_texture"), defaultNs, "textures/", ".png");
        ResourceLocation animation = resolveResource(optString(obj, "animation"), defaultNs, "animations/", ".animation.json");

        String idleAnim = optString(obj, "idle_animation");
        String fireAnim = optString(obj, "fire_animation");

        float rawScale = optFloat(obj, "scale", 1.0f);
        float scale = (Float.isFinite(rawScale) && rawScale > 0.001f && rawScale <= 32.0f) ? rawScale : 1.0f;

        SpringChainSpec springChain = null;
        if (obj.has("spring_chain") && obj.get("spring_chain").isJsonObject()) {
            SpringChainSpec parsed = SpringChainSpec.parse(obj.getAsJsonObject("spring_chain"));
            if (!parsed.bones().isEmpty()) {
                springChain = parsed;
            }
        }

        List<String> rawTags = parseStringList(obj.get("compatible_tags"));
        List<String> tags = new ArrayList<>(rawTags.size());
        for (String tag : rawTags) {
            String normalized = tag.trim().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                tags.add(normalized);
            }
        }

        return new CharmDefinition(
                id,
                nameKey,
                icon,
                model,
                texture,
                emissive,
                animation,
                idleAnim,
                fireAnim,
                scale,
                springChain,
                Collections.unmodifiableList(tags)
        );
    }

    @Nullable
    public static ResourceLocation resolveResource(
            @Nullable String raw,
            String defaultNamespace,
            String defaultDirPrefix,
            @Nullable String defaultExtension
    ) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;

        String ns = defaultNamespace;
        String path = s;
        int colon = s.indexOf(':');
        if (colon >= 0) {
            ns = s.substring(0, colon);
            path = s.substring(colon + 1);
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.isEmpty()) return null;

        if (!path.contains("/") && defaultDirPrefix != null && !defaultDirPrefix.isEmpty()) {
            path = defaultDirPrefix + path;
        }
        if (defaultExtension != null && !defaultExtension.isEmpty()) {
            int lastSlash = path.lastIndexOf('/');
            String filename = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
            if (!filename.contains(".")) {
                path = path + defaultExtension;
            }
        }
        return ResourceLocation.tryBuild(ns, path);
    }

    public static String stripJsonComments(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        int n = raw.length();
        boolean inString = false;
        boolean escaped = false;
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if (inString) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
                i++;
                continue;
            }
            if (c == '/' && i + 1 < n) {
                char next = raw.charAt(i + 1);
                if (next == '/') {
                    i += 2;
                    while (i < n && raw.charAt(i) != '\n' && raw.charAt(i) != '\r') {
                        i++;
                    }
                    continue;
                }
                if (next == '*') {
                    i += 2;
                    while (i + 1 < n && !(raw.charAt(i) == '*' && raw.charAt(i + 1) == '/')) {
                        i++;
                    }
                    i = Math.min(n, i + 2);
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    @Nullable
    static String optString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key)) return null;
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) return null;
        String s = el.getAsString().trim();
        return s.isEmpty() ? null : s;
    }

    static float optFloat(JsonObject obj, String key, float fallback) {
        if (obj == null || !obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive()) return fallback;
        try {
            float v = el.getAsFloat();
            return Float.isFinite(v) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    static List<String> parseStringList(@Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) return Collections.emptyList();
        JsonArray arr = el.getAsJsonArray();
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement item : arr) {
            if (item != null && item.isJsonPrimitive()) {
                String s = item.getAsString().trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
