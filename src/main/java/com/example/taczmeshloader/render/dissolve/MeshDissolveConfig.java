package com.example.taczmeshloader.render.dissolve;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Data-driven configuration for per-bone mesh dissolve and holographic edge overlays parsed from
 * {@code extras.dissolve} inside weapon or attachment geometry JSON files.
 */
public final class MeshDissolveConfig {

    public static final int MODE_NONE = 0;
    public static final int MODE_CLOUD_MASK = 1;
    public static final int MODE_PLANAR_CEIL_SWEEP = 2;

    public static final int SUB_KEEP_BELOW = 0;
    public static final int SUB_HIDE_BELOW = 1;
    public static final int SUB_MASKED_APPEAR = 2;
    public static final int SUB_MASKED_KEEP = 3;

    public final List<Layer> layers;
    public final Map<String, Layer> boneToLayer;
    public final Layer wildcardLayer;

    private MeshDissolveConfig(List<Layer> layers) {
        this.layers = Collections.unmodifiableList(layers);
        Map<String, Layer> map = new HashMap<>();
        Layer wild = null;
        for (Layer layer : layers) {
            if (layer.matchAllBones) {
                if (wild == null) {
                    wild = layer;
                }
            } else {
                for (String b : layer.bones) {
                    map.putIfAbsent(b, layer);
                }
            }
        }
        this.boneToLayer = Collections.unmodifiableMap(map);
        this.wildcardLayer = wild;
    }

    public Layer layerForBone(String boneName) {
        if (boneName == null) {
            return null;
        }
        Layer direct = boneToLayer.get(boneName);
        return direct != null ? direct : wildcardLayer;
    }

    public boolean hasActiveLayer(boolean fpActive, float inspectSeconds) {
        for (Layer layer : layers) {
            if (layer.isShaderActive(fpActive, inspectSeconds)) {
                return true;
            }
        }
        return false;
    }

    public static MeshDissolveConfig fromGeo(JsonObject root) {
        if (root == null || !root.has("extras") || !root.get("extras").isJsonObject()) {
            return null;
        }
        JsonObject extras = root.getAsJsonObject("extras");
        if (!extras.has("dissolve") || !extras.get("dissolve").isJsonObject()) {
            return null;
        }
        JsonObject dissolve = extras.getAsJsonObject("dissolve");
        if (dissolve.has("enabled") && !optBool(dissolve, "enabled", true)) {
            return null;
        }

        List<Layer> parsed = new ArrayList<>();
        if (dissolve.has("layers") && dissolve.get("layers").isJsonArray()) {
            JsonArray arr = dissolve.getAsJsonArray("layers");
            for (int i = 0; i < arr.size(); i++) {
                JsonElement el = arr.get(i);
                if (el != null && el.isJsonObject()) {
                    Layer l = Layer.parse(el.getAsJsonObject(), i);
                    if (l != null) {
                        parsed.add(l);
                    }
                }
            }
        } else {
            Layer single = Layer.parse(dissolve, 0);
            if (single != null) {
                parsed.add(single);
            }
        }
        return parsed.isEmpty() ? null : new MeshDissolveConfig(parsed);
    }

    /** Normalized texture resolver turning {@code "ns:fx/name"} into {@code "ns:textures/fx/name.png"}. */
    public static ResourceLocation resolveTexture(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) {
            return null;
        }
        String path = rl.getPath();
        if (path.startsWith("textures/") && path.endsWith(".png")) {
            return rl;
        }
        String norm = path.startsWith("textures/") ? path : ("textures/" + path);
        if (!norm.endsWith(".png")) {
            norm = norm + ".png";
        }
        return ResourceLocation.fromNamespaceAndPath(rl.getNamespace(), norm);
    }

    public static final class GridGlow {
        public final float[][] curve;
        public final float[] color;
        public final float tileScale;
        public final ResourceLocation tileTexture;
        public final ResourceLocation gradTexture;
        public final ResourceLocation edgeTexture;

        private GridGlow(float[][] curve, float[] color, float tileScale,
                         ResourceLocation tileTexture, ResourceLocation gradTexture, ResourceLocation edgeTexture) {
            this.curve = curve;
            this.color = color;
            this.tileScale = tileScale;
            this.tileTexture = tileTexture;
            this.gradTexture = gradTexture;
            this.edgeTexture = edgeTexture;
        }

        public float evalStrength(float inspectSeconds) {
            if (inspectSeconds < 0.0f) {
                return 0.0f;
            }
            return evalCurve(curve, inspectSeconds, 0.0f);
        }

        public static GridGlow parse(JsonObject obj) {
            if (obj == null || !optBool(obj, "enabled", true)) {
                return null;
            }
            float[][] curve = optCurve(obj, "curve");
            float[] color = optVec3(obj, "color", new float[]{0.0966f, 0.4635f, 1.0f});
            float tileScale = optFloat(obj, "tile_scale", 4.0f);
            ResourceLocation tileTex = resolveTexture(optString(obj, "tile_texture", ""));
            ResourceLocation gradTex = resolveTexture(optString(obj, "grad_texture", ""));
            ResourceLocation edgeTex = resolveTexture(optString(obj, "edge_texture", ""));
            return new GridGlow(curve, color, tileScale, tileTex, gradTex, edgeTex);
        }
    }

    public static final class Layer {
        public final String id;
        public final int mode;
        public final int subMode;
        public final Set<String> bones;
        public final boolean matchAllBones;
        public final float[][] curve;
        public final float defaultValue;
        public final boolean alwaysActive;
        public final boolean hasActiveWindow;
        public final float windowFrom;
        public final float windowTo;
        public final boolean hideOutsideFpInspect;
        public final boolean replacesInspectHide;
        public final Float fullyHiddenBelow;
        public final Float fullyHiddenAbove;
        public final float edgeWidth;
        public final float alphaCutoff;
        public final float ceilValue;
        public final float ceilStrength;
        public final float ceilPow;
        public final float patternSpeed;
        public final float[] uvTransform;
        public final int sweepSource;
        public final float[] sweepPlane;
        public final boolean clampCoord;
        public final int maskChannel;
        public final ResourceLocation noiseTexture;
        public final ResourceLocation maskTexture;
        public final ResourceLocation edgeNoise1;
        public final ResourceLocation edgeNoise2;
        public final ResourceLocation auxMaskTexture;
        public final float[] edgeColor1;
        public final float[] edgeColor2;
        public final Map<String, float[][]> skinColors;
        public final GridGlow gridGlow;

        private Layer(String id, int mode, int subMode, Set<String> bones, boolean matchAllBones,
                      float[][] curve, float defaultValue, boolean alwaysActive,
                      boolean hasActiveWindow, float windowFrom, float windowTo,
                      boolean hideOutsideFpInspect, boolean replacesInspectHide,
                      Float fullyHiddenBelow, Float fullyHiddenAbove,
                      float edgeWidth, float alphaCutoff,
                      float ceilValue, float ceilStrength, float ceilPow, float patternSpeed,
                      float[] uvTransform, int sweepSource, float[] sweepPlane, boolean clampCoord, int maskChannel,
                      ResourceLocation noiseTexture, ResourceLocation maskTexture,
                      ResourceLocation edgeNoise1, ResourceLocation edgeNoise2, ResourceLocation auxMaskTexture,
                      float[] edgeColor1, float[] edgeColor2, Map<String, float[][]> skinColors, GridGlow gridGlow) {
            this.id = id;
            this.mode = mode;
            this.subMode = subMode;
            this.bones = Collections.unmodifiableSet(bones);
            this.matchAllBones = matchAllBones;
            this.curve = curve;
            this.defaultValue = defaultValue;
            this.alwaysActive = alwaysActive;
            this.hasActiveWindow = hasActiveWindow;
            this.windowFrom = windowFrom;
            this.windowTo = windowTo;
            this.hideOutsideFpInspect = hideOutsideFpInspect;
            this.replacesInspectHide = replacesInspectHide;
            this.fullyHiddenBelow = fullyHiddenBelow;
            this.fullyHiddenAbove = fullyHiddenAbove;
            this.edgeWidth = edgeWidth;
            this.alphaCutoff = alphaCutoff;
            this.ceilValue = ceilValue;
            this.ceilStrength = ceilStrength;
            this.ceilPow = ceilPow;
            this.patternSpeed = patternSpeed;
            this.uvTransform = uvTransform;
            this.sweepSource = sweepSource;
            this.sweepPlane = sweepPlane;
            this.clampCoord = clampCoord;
            this.maskChannel = maskChannel;
            this.noiseTexture = noiseTexture;
            this.maskTexture = maskTexture;
            this.edgeNoise1 = edgeNoise1;
            this.edgeNoise2 = edgeNoise2;
            this.auxMaskTexture = auxMaskTexture;
            this.edgeColor1 = edgeColor1;
            this.edgeColor2 = edgeColor2;
            this.skinColors = skinColors;
            this.gridGlow = gridGlow;
        }

        public float evalControl(float inspectSeconds) {
            if (inspectSeconds < 0.0f) {
                return defaultValue;
            }
            return evalCurve(curve, inspectSeconds, defaultValue);
        }

        public boolean isShaderActive(boolean fpActive, float inspectSeconds) {
            if (!fpActive) {
                return false;
            }
            if (alwaysActive) {
                return true;
            }
            if (inspectSeconds < 0.0f) {
                return false;
            }
            if (!hasActiveWindow) {
                return true;
            }
            return inspectSeconds >= windowFrom && inspectSeconds <= windowTo;
        }

        public boolean isCulled(boolean fpActive, float inspectSeconds, float control) {
            if (hideOutsideFpInspect && (!fpActive || inspectSeconds < 0.0f)) {
                return true;
            }
            if (fullyHiddenBelow != null && control <= fullyHiddenBelow) {
                return true;
            }
            return fullyHiddenAbove != null && control >= fullyHiddenAbove;
        }

        public float[] edgeColor1ForSkin(String skinId) {
            if (skinId != null && skinColors.containsKey(skinId)) {
                return skinColors.get(skinId)[0];
            }
            return edgeColor1;
        }

        public float[] edgeColor2ForSkin(String skinId) {
            if (skinId != null && skinColors.containsKey(skinId)) {
                return skinColors.get(skinId)[1];
            }
            return edgeColor2;
        }

        public static Layer parse(JsonObject obj, int idx) {
            if (!optBool(obj, "enabled", true)) {
                return null;
            }
            String id = optString(obj, "id", "layer_" + idx);
            String modeStr = optString(obj, "mode", "planar_ceil_sweep").toLowerCase(Locale.ROOT);
            int mode = "cloud_mask".equals(modeStr) ? MODE_CLOUD_MASK : MODE_PLANAR_CEIL_SWEEP;

            String subStr = optString(obj, "sub_mode", "keep_below").toLowerCase(Locale.ROOT);
            int subMode;
            switch (subStr) {
                case "hide_below" -> subMode = SUB_HIDE_BELOW;
                case "masked_appear" -> subMode = SUB_MASKED_APPEAR;
                case "masked_keep" -> subMode = SUB_MASKED_KEEP;
                default -> subMode = SUB_KEEP_BELOW;
            }

            Set<String> bones = new HashSet<>();
            boolean matchAll = false;
            if (obj.has("bones") && obj.get("bones").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("bones")) {
                    if (el != null && el.isJsonPrimitive()) {
                        String b = el.getAsString();
                        if ("*".equals(b)) {
                            matchAll = true;
                        } else if (!b.isEmpty()) {
                            bones.add(b);
                        }
                    }
                }
            }
            if (!matchAll && bones.isEmpty()) {
                return null;
            }

            float[][] curve = optCurve(obj, "curve");
            float defaultValue = optFloat(obj, "default_value", 1.0f);
            boolean alwaysActive = optBool(obj, "always_active", false);

            boolean hasWindow = false;
            float wFrom = 0.0f;
            float wTo = 0.0f;
            if (obj.has("active_window") && obj.get("active_window").isJsonArray()) {
                JsonArray wa = obj.getAsJsonArray("active_window");
                if (wa.size() >= 2) {
                    hasWindow = true;
                    wFrom = wa.get(0).getAsFloat();
                    wTo = wa.get(1).getAsFloat();
                }
            }

            boolean hideOutside = optBool(obj, "hide_outside_fp_inspect", false);
            boolean replacesHide = optBool(obj, "replaces_inspect_hide", false);
            Float hiddenBelow = optNullableFloat(obj, "fully_hidden_below");
            Float hiddenAbove = optNullableFloat(obj, "fully_hidden_above");

            float edgeWidth = optFloat(obj, "edge_width", 0.05f);
            float alphaCutoff = optFloat(obj, "alpha_cutoff", 0.3333f);
            float ceilValue = optFloat(obj, "ceil_value", mode == MODE_CLOUD_MASK ? 300.0f : 50.0f);
            float ceilStrength = optFloat(obj, "ceil_strength", 2.0f);
            float ceilPow = optFloat(obj, "ceil_pow", 2.0f);
            float patternSpeed = optFloat(obj, "pattern_speed", 0.1f);

            float[] uvTransform = optVec4(obj, "uv_transform", new float[]{1.0f, 1.0f, 0.0f, 0.0f});
            String srcStr = optString(obj, "sweep_source", "model_pos").toLowerCase(Locale.ROOT);
            int sweepSource = "uv0".equals(srcStr) ? 1 : 0;
            float[] sweepPlane = optVec4(obj, "sweep_plane", new float[]{0.0f, 0.0f, 0.0f, 0.0f});
            boolean clampCoord = optBool(obj, "clamp_coord", true);
            int maskChannel = parseMaskChannel(obj.get("mask_channel"));

            ResourceLocation noiseTex = resolveTexture(optString(obj, "noise_texture", ""));
            ResourceLocation maskTex = resolveTexture(optString(obj, "mask_texture", ""));
            ResourceLocation en1Tex = resolveTexture(optString(obj, "edge_noise_1", ""));
            ResourceLocation en2Tex = resolveTexture(optString(obj, "edge_noise_2", ""));
            ResourceLocation auxTex = resolveTexture(optString(obj, "aux_mask_texture", ""));

            float[] ec1 = optVec3(obj, "edge_color", new float[]{1.0f, 1.0f, 1.0f});
            float[] ec2 = optVec3(obj, "edge_color_2", new float[]{1.0f, 1.0f, 1.0f});

            Map<String, float[][]> skinMap = new HashMap<>();
            if (obj.has("skin_colors") && obj.get("skin_colors").isJsonObject()) {
                JsonObject sc = obj.getAsJsonObject("skin_colors");
                for (Map.Entry<String, JsonElement> e : sc.entrySet()) {
                    JsonElement val = e.getValue();
                    float[] c1 = ec1;
                    float[] c2 = ec2;
                    if (val != null && val.isJsonArray()) {
                        JsonArray pair = val.getAsJsonArray();
                        if (pair.size() >= 1 && pair.get(0).isJsonArray()) {
                            c1 = readVec3(pair.get(0).getAsJsonArray(), ec1);
                        }
                        if (pair.size() >= 2 && pair.get(1).isJsonArray()) {
                            c2 = readVec3(pair.get(1).getAsJsonArray(), ec2);
                        }
                    } else if (val != null && val.isJsonObject()) {
                        JsonObject so = val.getAsJsonObject();
                        c1 = optVec3(so, "edge_color", ec1);
                        c2 = optVec3(so, "edge_color_2", ec2);
                    }
                    skinMap.put(e.getKey(), new float[][]{c1, c2});
                }
            }

            GridGlow gridGlow = (obj.has("grid_glow") && obj.get("grid_glow").isJsonObject())
                    ? GridGlow.parse(obj.getAsJsonObject("grid_glow"))
                    : null;

            return new Layer(
                    id, mode, subMode, bones, matchAll,
                    curve, defaultValue, alwaysActive,
                    hasWindow, wFrom, wTo,
                    hideOutside, replacesHide,
                    hiddenBelow, hiddenAbove,
                    edgeWidth, alphaCutoff,
                    ceilValue, ceilStrength, ceilPow, patternSpeed,
                    uvTransform, sweepSource, sweepPlane, clampCoord, maskChannel,
                    noiseTex, maskTex, en1Tex, en2Tex, auxTex,
                    ec1, ec2, Collections.unmodifiableMap(skinMap), gridGlow
            );
        }
    }

    public static float evalCurve(float[][] curve, float t, float fallback) {
        if (curve == null || curve.length == 0) {
            return fallback;
        }
        if (t <= curve[0][0]) {
            return curve[0][1];
        }
        int last = curve.length - 1;
        if (t >= curve[last][0]) {
            return curve[last][1];
        }
        for (int i = 0; i < last; i++) {
            float t0 = curve[i][0];
            float t1 = curve[i + 1][0];
            if (t >= t0 && t <= t1) {
                float span = t1 - t0;
                if (span <= 1e-6f) {
                    return curve[i + 1][1];
                }
                float alpha = (t - t0) / span;
                return curve[i][1] + (curve[i + 1][1] - curve[i][1]) * alpha;
            }
        }
        return fallback;
    }

    private static int parseMaskChannel(JsonElement el) {
        if (el == null || !el.isJsonPrimitive()) {
            return 0;
        }
        if (el.getAsJsonPrimitive().isNumber()) {
            int v = el.getAsInt();
            return Math.max(0, Math.min(3, v));
        }
        String s = el.getAsString().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "g", "1" -> 1;
            case "b", "2" -> 2;
            case "a", "3" -> 3;
            default -> 0;
        };
    }

    private static boolean optBool(JsonObject obj, String key, boolean def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsBoolean() : def;
    }

    private static float optFloat(JsonObject obj, String key, float def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsFloat() : def;
    }

    private static Float optNullableFloat(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsFloat() : null;
    }

    private static String optString(JsonObject obj, String key, String def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : def;
    }

    private static float[] optVec3(JsonObject obj, String key, float[] def) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return def;
        }
        return readVec3(obj.getAsJsonArray(key), def);
    }

    private static float[] readVec3(JsonArray arr, float[] def) {
        if (arr.size() < 3) {
            return def;
        }
        return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
    }

    private static float[] optVec4(JsonObject obj, String key, float[] def) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return def;
        }
        JsonArray arr = obj.getAsJsonArray(key);
        if (arr.size() < 4) {
            return def;
        }
        return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat(), arr.get(3).getAsFloat()};
    }

    private static float[][] optCurve(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return null;
        }
        JsonArray arr = obj.getAsJsonArray(key);
        List<float[]> pts = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (el != null && el.isJsonArray()) {
                JsonArray p = el.getAsJsonArray();
                if (p.size() >= 2) {
                    pts.add(new float[]{p.get(0).getAsFloat(), p.get(1).getAsFloat()});
                }
            }
        }
        pts.sort((a, b) -> Float.compare(a[0], b[0]));
        return pts.isEmpty() ? null : pts.toArray(new float[0][]);
    }
}
