package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Explicit opt-in graph/resource bindings. No game-specific material or bone IDs. */
public final class GunSurfacePlan {
    private static final Set<GunSurfacePlan> LIVE_PLANS =
            Collections.newSetFromMap(new WeakHashMap<>());

    public final List<Material> materials = new ArrayList<>();
    private final Set<String> claimed = new HashSet<>();
    public boolean active;

    private GunSurfacePlan() {
        synchronized (LIVE_PLANS) {
            LIVE_PLANS.add(this);
        }
    }

    public boolean claims(String name) {
        return active && claimed.contains(name);
    }

    public static void invalidateAll() {
        List<GunSurfacePlan> snapshot;
        synchronized (LIVE_PLANS) {
            snapshot = new ArrayList<>(LIVE_PLANS);
        }
        for (GunSurfacePlan plan : snapshot) {
            plan.active = false;
            for (Material m : plan.materials) {
                if (m.deferred != null) {
                    m.deferred.close();
                    m.deferred = null;
                }
            }
        }
    }

    public static GunSurfacePlan parse(JsonObject raw) {
        if (raw == null || !raw.has("minecraft:geometry")) return null;
        GunSurfacePlan p = new GunSurfacePlan();
        for (JsonElement geometry : raw.getAsJsonArray("minecraft:geometry")) {
            JsonObject g = geometry.getAsJsonObject();
            if (!g.has("bones")) continue;
            for (JsonElement bone : g.getAsJsonArray("bones")) {
                JsonObject b = bone.getAsJsonObject();
                if (!b.has("surface_material") || !b.has("name") || !b.has("poly_mesh")) continue;
                JsonObject data = b.getAsJsonObject("surface_material");
                if (data.has("enabled") && !data.get("enabled").getAsBoolean()) continue;
                if (b.has("texture")) {
                    throw new IllegalArgumentException("Surface material conflicts with legacy texture override");
                }
                String name = b.get("name").getAsString();
                Material m = new Material(name, data), target = null;
                for (Material previous : p.materials) {
                    if (sameBindings(previous, m)) {
                        target = previous;
                        break;
                    }
                }
                if (target == null) p.materials.add(m);
                else target.bones.add(name);
                p.claimed.add(name);
            }
        }
        return p.materials.isEmpty() ? null : p;
    }

    private static boolean sameBindings(Material a, Material b) {
        if (!a.shader.equals(b.shader) || a.scene != b.scene || a.depthWrite != b.depthWrite
                || !a.textures.equals(b.textures) || !a.skinTextures.equals(b.skinTextures)
                || !Arrays.equals(a.objectCenter, b.objectCenter)
                || a.uniforms.size() != b.uniforms.size()) {
            return false;
        }
        for (var e : a.uniforms.entrySet()) {
            if (!Arrays.equals(e.getValue(), b.uniforms.get(e.getKey()))) return false;
        }
        return true;
    }

    private static ResourceLocation resolveTexture(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String path = rl.getPath();
        String lower = path.toLowerCase(Locale.ROOT);
        boolean hasExt = lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
        if (path.startsWith("textures/") && hasExt) return rl;
        String norm = path.startsWith("textures/") ? path : ("textures/" + path);
        if (!hasExt) norm = norm + ".png";
        return ResourceLocation.fromNamespaceAndPath(rl.getNamespace(), norm);
    }

    private static String mapSamplerRole(String key) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "diffuse", "albedo", "base", "base_color", "color" -> "Sampler0";
            case "normal", "normal_map" -> "Sampler1";
            case "roughness", "orm", "rma", "arm", "packed" -> "Sampler2";
            case "metallic", "metalness" -> "Sampler3";
            case "ao", "occlusion", "ambient_occlusion" -> "Sampler4";
            case "emissive", "emission", "glow" -> "Sampler5";
            case "flow", "secondary", "dual_flow", "dual_flow_texture" -> "Sampler7";
            default -> key;
        };
    }

    private static int parseChannel(JsonElement el, int def) {
        if (el == null || !el.isJsonPrimitive()) return def;
        if (el.getAsJsonPrimitive().isNumber()) return Math.max(0, Math.min(3, el.getAsInt()));
        return switch (el.getAsString().toLowerCase(Locale.ROOT)) {
            case "g", "1" -> 1;
            case "b", "2" -> 2;
            case "a", "3" -> 3;
            case "r", "0" -> 0;
            default -> def;
        };
    }

    private static float[] readFloatArray(JsonObject obj, String key, float[] def) {
        if (obj == null || !obj.has(key)) return def;
        JsonElement el = obj.get(key);
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            float[] out = Arrays.copyOf(def, def.length);
            for (int i = 0; i < Math.min(arr.size(), out.length); i++) {
                out[i] = arr.get(i).getAsFloat();
            }
            return out;
        }
        return def;
    }

    private static float optFloat(JsonObject obj, String key, float def) {
        return obj != null && obj.has(key) && obj.get(key).isJsonPrimitive()
                ? obj.get(key).getAsFloat() : def;
    }

    private static boolean optBool(JsonObject obj, String key, boolean def) {
        return obj != null && obj.has(key) && obj.get(key).isJsonPrimitive()
                ? obj.get(key).getAsBoolean() : def;
    }

    private static String optString(JsonObject obj, String key, String def) {
        return obj != null && obj.has(key) && obj.get(key).isJsonPrimitive()
                ? obj.get(key).getAsString() : def;
    }

    public static final class Material {
        public final String bone;
        public final Set<String> bones;
        public final ResourceLocation shader;
        public final Map<String, ResourceLocation> textures = new LinkedHashMap<>();
        public final Map<String, Map<String, ResourceLocation>> skinTextures = new LinkedHashMap<>();
        public final Map<String, float[]> uniforms = new LinkedHashMap<>();
        public final boolean scene;
        public final boolean depthWrite;
        public final String shaderKey;
        public final float[] objectCenter;
        public SurfaceDeferredMesh deferred;

        public Material(String name, JsonObject data) {
            bone = name;
            bones = new LinkedHashSet<>();
            bones.add(name);
            shader = data.has("shader") && data.get("shader").isJsonPrimitive()
                    ? ResourceLocation.parse(data.get("shader").getAsString())
                    : ResourceLocation.fromNamespaceAndPath("taczmeshloader", "gun_source_surface");
            scene = optBool(data, "scene", false);

            boolean packedOrm = false;
            boolean explicitRoughnessMap = false;
            if (data.has("textures") && data.get("textures").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : data.getAsJsonObject("textures").entrySet()) {
                    if (!e.getValue().isJsonPrimitive()) continue;
                    String rawKey = e.getKey();
                    String lower = rawKey.toLowerCase(Locale.ROOT);
                    if ("orm".equals(lower) || "rma".equals(lower) || "arm".equals(lower) || "packed".equals(lower)) {
                        packedOrm = true;
                    } else if ("roughness".equals(lower)) {
                        explicitRoughnessMap = true;
                    }
                    ResourceLocation loc = resolveTexture(e.getValue().getAsString());
                    if (loc != null) {
                        textures.put(mapSamplerRole(rawKey), loc);
                    }
                }
            }
            if (data.has("skins") && data.get("skins").isJsonObject()) {
                for (Map.Entry<String, JsonElement> skEntry : data.getAsJsonObject("skins").entrySet()) {
                    if (!skEntry.getValue().isJsonObject()) continue;
                    Map<String, ResourceLocation> ov = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> te : skEntry.getValue().getAsJsonObject().entrySet()) {
                        if (!te.getValue().isJsonPrimitive()) continue;
                        ResourceLocation loc = resolveTexture(te.getValue().getAsString());
                        if (loc != null) ov.put(mapSamplerRole(te.getKey()), loc);
                    }
                    if (!ov.isEmpty()) skinTextures.put(skEntry.getKey(), ov);
                }
            }

            if (data.has("uniforms") && data.get("uniforms").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : data.getAsJsonObject("uniforms").entrySet()) {
                    JsonElement v = e.getValue();
                    float[] a;
                    if (v.isJsonArray()) {
                        a = new float[v.getAsJsonArray().size()];
                        for (int i = 0; i < a.length; i++) a[i] = v.getAsJsonArray().get(i).getAsFloat();
                    } else {
                        a = new float[]{v.getAsFloat()};
                    }
                    if (a.length != 1 && a.length != 2 && a.length != 3 && a.length != 4 && a.length != 9 && a.length != 16) {
                        throw new IllegalArgumentException("Surface uniform shape " + e.getKey());
                    }
                    uniforms.put(e.getKey(), a);
                }
            }

            boolean isGenericSurface = "gun_source_surface".equals(shader.getPath());
            int surfaceMode;
            if (uniforms.containsKey("SurfaceMode")) {
                surfaceMode = Math.round(uniforms.get("SurfaceMode")[0]);
            } else {
                surfaceMode = isGenericSurface ? 3 : 0;
                if (isGenericSurface) {
                    uniforms.put("SurfaceMode", new float[]{3f});
                }
            }

            JsonObject pbrObj = data.has("pbr") && data.get("pbr").isJsonObject()
                    ? data.getAsJsonObject("pbr") : data;
            String alphaModeStr = optString(pbrObj, "alpha_mode", optString(data, "alpha_mode", "")).toLowerCase(Locale.ROOT);
            boolean translucentFlag = optBool(pbrObj, "translucent", optBool(data, "translucent", false));
            int alphaMode;
            if ("blend".equals(alphaModeStr) || "translucent".equals(alphaModeStr) || translucentFlag) {
                alphaMode = 2;
            } else if ("mask".equals(alphaModeStr) || "cutout".equals(alphaModeStr)) {
                alphaMode = 1;
            } else if ("opaque".equals(alphaModeStr)) {
                alphaMode = 0;
            } else if (data.has("depth_write") && !data.get("depth_write").getAsBoolean() && surfaceMode == 3) {
                alphaMode = 2;
            } else {
                alphaMode = scene ? 2 : 0;
            }

            depthWrite = data.has("depth_write") ? data.get("depth_write").getAsBoolean() : (!scene && alphaMode != 2);
            shaderKey = shader.toString() + "|" + depthWrite;

            objectCenter = data.has("object_center")
                    ? new float[]{
                            data.getAsJsonArray("object_center").get(0).getAsFloat(),
                            data.getAsJsonArray("object_center").get(1).getAsFloat(),
                            data.getAsJsonArray("object_center").get(2).getAsFloat()}
                    : null;
            if (scene && isGenericSurface && surfaceMode == 2 && objectCenter == null) {
                throw new IllegalArgumentException("Source glass requires explicit primitive object_center, never a bone pivot");
            }

            if (isGenericSurface && surfaceMode == 3) {
                configureGenericPbr(data, pbrObj, packedOrm, explicitRoughnessMap, alphaMode);
            }
        }

        public Map<String, ResourceLocation> texturesForSkin(String skinId) {
            if (skinId == null || skinId.isEmpty() || skinTextures.isEmpty()) return textures;
            Map<String, ResourceLocation> ov = skinTextures.get(skinId);
            if (ov == null || ov.isEmpty()) return textures;
            Map<String, ResourceLocation> merged = new LinkedHashMap<>(textures);
            merged.putAll(ov);
            return merged;
        }

        private void configureGenericPbr(JsonObject data, JsonObject pbrObj,
                                         boolean packedOrm, boolean explicitRoughnessMap, int alphaMode) {
            packedOrm = optBool(pbrObj, "packed_orm", packedOrm);

            JsonObject animRoot = data.has("uv_animation") && data.get("uv_animation").isJsonObject()
                    ? data.getAsJsonObject("uv_animation") : data;

            // Dual-flow optional secondary texture
            JsonObject dfObj = animRoot.has("dual_flow") && animRoot.get("dual_flow").isJsonObject()
                    ? animRoot.getAsJsonObject("dual_flow")
                    : (data.has("dual_flow") && data.get("dual_flow").isJsonObject() ? data.getAsJsonObject("dual_flow") : null);
            if (dfObj != null && optBool(dfObj, "enabled", true) && dfObj.has("texture")) {
                ResourceLocation flowLoc = resolveTexture(optString(dfObj, "texture", ""));
                if (flowLoc != null) {
                    textures.putIfAbsent("Sampler7", flowLoc);
                }
            }

            boolean hasDiffuse = textures.containsKey("Sampler0");
            boolean hasNormal = textures.containsKey("Sampler1");
            boolean hasRoughness = textures.containsKey("Sampler2") && (explicitRoughnessMap || !packedOrm);
            boolean hasMetallic = textures.containsKey("Sampler3");
            boolean hasAo = textures.containsKey("Sampler4");
            boolean hasEmissive = textures.containsKey("Sampler5");
            boolean hasDualTex = textures.containsKey("Sampler7");
            boolean normalFlipY = optBool(pbrObj, "normal_flip_y", optBool(data, "normal_flip_y", false));

            int flags = (hasDiffuse ? 1 : 0)
                    | (hasNormal ? 2 : 0)
                    | (hasRoughness ? 4 : 0)
                    | (hasMetallic ? 8 : 0)
                    | (hasAo ? 16 : 0)
                    | (hasEmissive ? 32 : 0)
                    | (hasDualTex ? 64 : 0)
                    | (packedOrm ? 128 : 0)
                    | (normalFlipY ? 256 : 0);

            uniforms.putIfAbsent("PbrFlags", new float[]{(float) flags});
            uniforms.putIfAbsent("PbrAlphaMode", new float[]{(float) alphaMode});

            float roughDef = (hasRoughness || packedOrm) ? 1.0f : 0.5f;
            float metalDef = (hasMetallic || packedOrm) ? 1.0f : 0.0f;
            float rough = optFloat(pbrObj, "roughness", optFloat(data, "roughness", roughDef));
            float metal = optFloat(pbrObj, "metallic", optFloat(data, "metallic", metalDef));
            float aoStr = optFloat(pbrObj, "ao_strength", optFloat(data, "ao_strength", 1.0f));
            float spec = optFloat(pbrObj, "specular", optFloat(data, "specular", 0.5f));
            uniforms.putIfAbsent("PbrMaterial", new float[]{rough, metal, aoStr, spec});

            float[] baseColor = readFloatArray(pbrObj, "base_color",
                    readFloatArray(data, "base_color",
                            readFloatArray(pbrObj, "tint", new float[]{1f, 1f, 1f, 1f})));
            uniforms.putIfAbsent("PbrBaseColor", baseColor);

            boolean hasEmisTint = pbrObj.has("emissive_color") || data.has("emissive_color")
                    || pbrObj.has("emissive_tint") || data.has("emissive_tint")
                    || pbrObj.has("emissive_intensity") || data.has("emissive_intensity");
            float[] emisDefault = (hasEmissive || hasEmisTint) ? new float[]{1f, 1f, 1f} : new float[]{0f, 0f, 0f};
            float[] emisRgb = readFloatArray(pbrObj, "emissive_color",
                    readFloatArray(data, "emissive_color",
                            readFloatArray(pbrObj, "emissive_tint", emisDefault)));
            float emisIntensity = optFloat(pbrObj, "emissive_intensity", optFloat(data, "emissive_intensity", 1.0f));
            uniforms.putIfAbsent("PbrEmissive", new float[]{emisRgb[0], emisRgb[1], emisRgb[2], emisIntensity});

            int roughCh = parseChannel(pbrObj.has("roughness_channel") ? pbrObj.get("roughness_channel") : data.get("roughness_channel"), packedOrm ? 1 : 0);
            int metalCh = parseChannel(pbrObj.has("metallic_channel") ? pbrObj.get("metallic_channel") : data.get("metallic_channel"), packedOrm ? 2 : 0);
            int aoCh = parseChannel(pbrObj.has("ao_channel") ? pbrObj.get("ao_channel") : data.get("ao_channel"), 0);
            float cutoff = optFloat(pbrObj, "alpha_cutoff", optFloat(data, "alpha_cutoff", 0.1f));
            uniforms.putIfAbsent("PbrChannels", new float[]{roughCh, metalCh, aoCh, cutoff});

            float normalScale = optFloat(pbrObj, "normal_scale", optFloat(data, "normal_scale", 1.0f));
            boolean emisOnlyAnim = optBool(pbrObj, "animate_emissive_only", optBool(data, "animate_emissive_only", false));
            uniforms.putIfAbsent("PbrNormalParams", new float[]{normalScale, emisOnlyAnim ? 1f : 0f, 0f, 0f});

            if (!uniforms.containsKey("UvScaleOffset") && (data.has("uv_scale_offset") || pbrObj.has("uv_scale_offset"))) {
                uniforms.put("UvScaleOffset", readFloatArray(pbrObj, "uv_scale_offset",
                        readFloatArray(data, "uv_scale_offset", new float[]{1f, 1f, 0f, 0f})));
            }

            // UV Animation: scroll (speedU, speedV)
            float scrollU = 0f, scrollV = 0f, scrollOffU = 0f, scrollOffV = 0f;
            JsonElement scrollEl = animRoot.has("scroll") ? animRoot.get("scroll") : data.get("scroll");
            if (scrollEl != null) {
                if (scrollEl.isJsonObject()) {
                    JsonObject so = scrollEl.getAsJsonObject();
                    if (optBool(so, "enabled", true)) {
                        scrollU = optFloat(so, "speed_u", optFloat(so, "speedU", 0f));
                        scrollV = optFloat(so, "speed_v", optFloat(so, "speedV", 0f));
                        scrollOffU = optFloat(so, "offset_u", 0f);
                        scrollOffV = optFloat(so, "offset_v", 0f);
                    }
                } else if (scrollEl.isJsonArray() && scrollEl.getAsJsonArray().size() >= 2) {
                    scrollU = scrollEl.getAsJsonArray().get(0).getAsFloat();
                    scrollV = scrollEl.getAsJsonArray().get(1).getAsFloat();
                }
            }
            uniforms.putIfAbsent("UvScroll", new float[]{scrollU, scrollV, scrollOffU, scrollOffV});

            // UV Animation: flipbook (rows, cols, fps, total_frames)
            float fbCols = 1f, fbRows = 1f, fbFps = 0f, fbTotal = 1f;
            JsonElement fbEl = animRoot.has("flipbook") ? animRoot.get("flipbook") : data.get("flipbook");
            if (fbEl != null && fbEl.isJsonObject()) {
                JsonObject fo = fbEl.getAsJsonObject();
                if (optBool(fo, "enabled", true)) {
                    fbCols = Math.max(1f, optFloat(fo, "cols", 1f));
                    fbRows = Math.max(1f, optFloat(fo, "rows", 1f));
                    fbFps = Math.max(0f, optFloat(fo, "fps", 0f));
                    float maxF = fbCols * fbRows;
                    float total = optFloat(fo, "total_frames", maxF);
                    fbTotal = total <= 0f ? maxF : Math.min(maxF, total);
                }
            }
            uniforms.putIfAbsent("UvFlipbook", new float[]{fbCols, fbRows, fbFps, fbTotal});

            // UV Animation: dual_flow (speedU2, speedV2, scale, interference blend weight)
            float dfU2 = 0f, dfV2 = 0f, dfScaleU = 1f, dfScaleV = 1f;
            float dfWeight = 0f, dfMode = 0f, dfTarget = 0f;
            if (dfObj != null && optBool(dfObj, "enabled", true)) {
                dfU2 = optFloat(dfObj, "speed_u2", optFloat(dfObj, "speedU2", optFloat(dfObj, "speed_u", 0f)));
                dfV2 = optFloat(dfObj, "speed_v2", optFloat(dfObj, "speedV2", optFloat(dfObj, "speed_v", 0f)));
                float uniformScale = optFloat(dfObj, "scale", 1f);
                dfScaleU = optFloat(dfObj, "scale_u", optFloat(dfObj, "scaleU", uniformScale));
                dfScaleV = optFloat(dfObj, "scale_v", optFloat(dfObj, "scaleV", uniformScale));
                dfWeight = optFloat(dfObj, "weight", optFloat(dfObj, "blend_weight", 0.5f));
                String modeStr = optString(dfObj, "mode", optString(dfObj, "blend_mode", "interference")).toLowerCase(Locale.ROOT);
                dfMode = switch (modeStr) {
                    case "mix", "lerp" -> 1f;
                    case "add", "additive" -> 2f;
                    case "multiply", "mul" -> 3f;
                    default -> 0f;
                };
                String targetStr = optString(dfObj, "target", "auto").toLowerCase(Locale.ROOT);
                dfTarget = switch (targetStr) {
                    case "diffuse", "albedo" -> 1f;
                    case "emissive", "emission" -> 2f;
                    case "both", "all" -> 3f;
                    default -> 0f;
                };
            }
            uniforms.putIfAbsent("DualFlowParams", new float[]{dfU2, dfV2, dfScaleU, dfScaleV});
            uniforms.putIfAbsent("DualFlowBlend", new float[]{dfWeight, dfMode, dfTarget, 0f});
        }
    }
}
