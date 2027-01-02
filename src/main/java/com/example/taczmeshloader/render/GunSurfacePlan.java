package com.example.taczmeshloader.render;

import com.example.taczmeshloader.client.TmlTextureQuality;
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
                || a.additive != b.additive
                || Float.compare(a.bloomIntensity, b.bloomIntensity) != 0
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
        return new ResourceLocation(rl.getNamespace(), norm);
    }

    private static String mapSamplerRole(String key) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "diffuse", "albedo", "base", "base_color", "color", "sheet" -> "Sampler0";
            case "normal", "normal_map" -> "Sampler1";
            case "roughness", "orm", "rma", "arm", "packed" -> "Sampler2";
            case "metallic", "metalness" -> "Sampler3";
            case "ao", "occlusion", "ambient_occlusion" -> "Sampler4";
            case "emissive", "emission", "glow" -> "Sampler5";
            case "flow", "secondary", "dual_flow", "dual_flow_texture" -> "Sampler7";
            case "flowmap", "flow_map" -> "Sampler8";
            case "detail_normal", "detail_normal_map" -> "Sampler9";
            case "env_map", "env_cubemap", "ibl", "reflection_map" -> "Sampler10";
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
        public final boolean additive;
        public final boolean isHologram;
        public final float holoLodBias;
        public final float bloomIntensity;
        public final String shaderKey;
        public final float[] objectCenter;
        public final com.example.taczmeshloader.engine.material.UnifiedMaterialSchema materialV2;
        public SurfaceDeferredMesh deferred;

        public Material(String name, JsonObject data) {
            bone = name;
            bones = new LinkedHashSet<>();
            bones.add(name);
            shader = data.has("shader") && data.get("shader").isJsonPrimitive()
                    ? new ResourceLocation(data.get("shader").getAsString())
                    : new ResourceLocation("taczmeshloader", "gun_source_surface");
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
            isHologram = "gun_hologram".equals(shader.getPath());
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
            boolean translucentFlag = optBool(pbrObj, "translucent", optBool(data, "translucent", isHologram));
            int alphaMode;
            if ("additive".equals(alphaModeStr) || "add".equals(alphaModeStr)) {
                alphaMode = 3;
            } else if ("blend".equals(alphaModeStr) || "translucent".equals(alphaModeStr) || translucentFlag) {
                alphaMode = 2;
            } else if ("mask".equals(alphaModeStr) || "cutout".equals(alphaModeStr)) {
                alphaMode = 1;
            } else if ("opaque".equals(alphaModeStr)) {
                alphaMode = 0;
            } else if (data.has("depth_write") && !data.get("depth_write").getAsBoolean() && surfaceMode == 3) {
                alphaMode = 2;
            } else {
                alphaMode = (scene || isHologram) ? 2 : 0;
            }

            additive = alphaMode == 3;
            depthWrite = data.has("depth_write") ? data.get("depth_write").getAsBoolean() : (!scene && !isHologram && alphaMode != 2 && !additive);
            shaderKey = shader.toString() + "|" + depthWrite + "|" + additive;

            objectCenter = data.has("object_center")
                    ? new float[]{
                            data.getAsJsonArray("object_center").get(0).getAsFloat(),
                            data.getAsJsonArray("object_center").get(1).getAsFloat(),
                            data.getAsJsonArray("object_center").get(2).getAsFloat()}
                    : null;
            if (scene && isGenericSurface && surfaceMode == 2 && objectCenter == null) {
                throw new IllegalArgumentException("Source glass requires explicit primitive object_center, never a bone pivot");
            }

            float bloomVal = 0f;
            float hLod = 0f;
            if (isGenericSurface && surfaceMode == 3) {
                configureGenericPbr(data, pbrObj, packedOrm, explicitRoughnessMap, alphaMode);
                boolean hasEmissiveTex = textures.containsKey("Sampler5");
                float hdr = uniforms.containsKey("PbrFresnelParams") ? uniforms.get("PbrFresnelParams")[1] : 1.0f;
                float flowEmissive = uniforms.containsKey("PbrFlowOverlay") ? uniforms.get("PbrFlowOverlay")[3] : 0f;
                if (hasEmissiveTex && hdr > 1.001f) {
                    bloomVal = Math.min(2.5f, (hdr - 1.0f) * 0.55f);
                } else if (textures.containsKey("Sampler8") && flowEmissive > 0.05f) {
                    bloomVal = Math.min(2.0f, flowEmissive * 0.45f);
                }
            } else if (isHologram) {
                bloomVal = configureHologram(data, pbrObj);
                hLod = uniforms.containsKey("HoloParams2") ? uniforms.get("HoloParams2")[0] : 0f;
            }
            if (data.has("depth_bias") || pbrObj.has("depth_bias")) {
                uniforms.putIfAbsent("DepthBias", new float[]{optFloat(pbrObj, "depth_bias", optFloat(data, "depth_bias", 0f))});
            }
            this.holoLodBias = hLod;
            this.bloomIntensity = bloomVal;
            JsonObject holoObj = data.has("hologram") && data.get("hologram").isJsonObject()
                    ? data.getAsJsonObject("hologram") : pbrObj;
            boolean skipDownsample = optBool(data, "skip_downsample",
                    optBool(pbrObj, "skip_downsample", optBool(holoObj, "skip_downsample", false)))
                    || optBool(data, "no_resize",
                    optBool(pbrObj, "no_resize", optBool(holoObj, "no_resize", false)));
            float[] fb = uniforms.get("UvFlipbook");
            int fbCols = fb != null && fb.length >= 2 ? Math.max(1, Math.round(fb[0])) : 1;
            int fbRows = fb != null && fb.length >= 2 ? Math.max(1, Math.round(fb[1])) : 1;
            if (skipDownsample || fbCols > 1 || fbRows > 1) {
                registerTextureQualityHints(textures.values(), skipDownsample, fbCols, fbRows);
                for (Map<String, ResourceLocation> ov : skinTextures.values()) {
                    registerTextureQualityHints(ov.values(), skipDownsample, fbCols, fbRows);
                }
            }
            this.materialV2 = com.example.taczmeshloader.engine.material.UnifiedMaterialSchema.parse(data);
            if (this.materialV2.enabled) {
                int baseFlags = uniforms.containsKey("PbrExtFlags") ? Math.round(uniforms.get("PbrExtFlags")[0]) : 0;
                uniforms.put("PbrExtFlags", new float[]{this.materialV2.extFlagMask(baseFlags)});
                this.materialV2.writeUniforms(uniforms, false, 0);
            }
        }

        private float configureHologram(JsonObject data, JsonObject pbrObj) {
            JsonObject animRoot = data.has("uv_animation") && data.get("uv_animation").isJsonObject()
                    ? data.getAsJsonObject("uv_animation") : data;
            JsonObject holo = data.has("hologram") && data.get("hologram").isJsonObject()
                    ? data.getAsJsonObject("hologram") : pbrObj;

            if (!uniforms.containsKey("UvScaleOffset") && (data.has("uv_scale_offset") || holo.has("uv_scale_offset"))) {
                uniforms.put("UvScaleOffset", readFloatArray(holo, "uv_scale_offset",
                        readFloatArray(data, "uv_scale_offset", new float[]{1f, 1f, 0f, 0f})));
            }
            parseUvScrollAndFlipbook(data, animRoot);

            float[] tint = readFloatArray(holo, "tint", readFloatArray(data, "tint", new float[]{1f, 1f, 1f}));
            float alpha = Math.max(0f, Math.min(1f, optFloat(holo, "alpha", optFloat(data, "alpha", 1f))));
            uniforms.putIfAbsent("HoloTintAlpha", new float[]{tint[0], tint[1], tint[2], alpha});

            float scanDensity = Math.max(0f, optFloat(holo, "scanline_density", 0f));
            float scanSpeed = optFloat(holo, "scanline_speed", 0f);
            float scanStrength = Math.max(0f, Math.min(1f, optFloat(holo, "scanline_strength", 0f)));
            float rgbShift = optFloat(holo, "rgb_shift", 0f);
            uniforms.putIfAbsent("HoloScanline", new float[]{scanDensity, scanSpeed, scanStrength, rgbShift});

            float glitchStrength = Math.max(0f, optFloat(holo, "glitch_strength", 0f));
            float glitchSpeed = Math.max(0f, optFloat(holo, "glitch_speed", 1f));
            float flickerStrength = Math.max(0f, Math.min(1f, optFloat(holo, "flicker_strength", 0f)));
            uniforms.putIfAbsent("HoloGlitch", new float[]{glitchStrength, glitchSpeed, flickerStrength, 0f});

            float fresnelFade = Math.max(0f, optFloat(holo, "fresnel_fade", 0f));
            float hdr = Math.max(0f, Math.min(16f, optFloat(holo, "hdr_emissive_scale", optFloat(data, "hdr_emissive_scale", 1f))));
            float edgeAa = Math.max(0f, Math.min(4f, optFloat(holo, "edge_aa", optFloat(data, "edge_aa", 0f))));
            uniforms.putIfAbsent("HoloExtra", new float[]{fresnelFade, hdr, edgeAa, 0f});
            float holoLod = Math.max(-4f, Math.min(4f, optFloat(holo, "lod_bias", optFloat(data, "lod_bias", 0f))));
            float holoParallax = Math.max(-0.5f, Math.min(0.5f, optFloat(holo, "parallax", optFloat(data, "parallax", 0f))));
            uniforms.putIfAbsent("HoloParams2", new float[]{holoLod, holoParallax, 0f, 0f});
            uniforms.putIfAbsent("DepthBias", new float[]{optFloat(holo, "depth_bias", optFloat(data, "depth_bias", 0f))});
            boolean explicitBloom = optBool(holo, "bloom", optBool(data, "bloom", false));
            return (explicitBloom || hdr > 1.5f) ? Math.min(2.5f, Math.max(0.2f, (hdr - 1.0f) * 0.5f)) : 0f;
        }

        private void parseUvScrollAndFlipbook(JsonObject data, JsonObject animRoot) {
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

            float fbCols = 1f, fbRows = 1f, fbFps = 0f, fbTotal = 1f;
            boolean wrapRepeat = false;
            boolean halfPixelInset = true;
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
                    String wrap = optString(fo, "wrap", "clamp").toLowerCase(Locale.ROOT);
                    wrapRepeat = "repeat".equals(wrap);
                    halfPixelInset = optBool(fo, "half_pixel_inset", true);
                }
            }
            uniforms.putIfAbsent("UvFlipbook", new float[]{fbCols, fbRows, fbFps, fbTotal});
            uniforms.putIfAbsent("PbrFlipbookWrap", new float[]{wrapRepeat ? 1f : 0f, halfPixelInset ? 1f : 0f, 0f, 0f});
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

            // Never default emissive RGB to pure white when no emissive texture is bound.
            float[] emisDefault = hasEmissive ? new float[]{1f, 1f, 1f} : new float[]{0f, 0f, 0f};
            float[] emisRgb = readFloatArray(pbrObj, "emissive_color",
                    readFloatArray(data, "emissive_color",
                            readFloatArray(pbrObj, "emissive_tint", emisDefault)));
            float emisIntensity = optFloat(pbrObj, "emissive_intensity", optFloat(data, "emissive_intensity", hasEmissive ? 1.0f : 0.0f));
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

            parseUvScrollAndFlipbook(data, animRoot);

            // v1.1.0 PBR extensions: flowmap, detail_normal, fresnel_rim, iridescence, clearcoat, reverse_fresnel, hdr_emissive_scale
            boolean hasFlowMap = textures.containsKey("Sampler8");
            boolean hasDetailNormal = textures.containsKey("Sampler9");
            uniforms.putIfAbsent("PbrExtFlags", new float[]{(hasFlowMap ? 1 : 0) | (hasDetailNormal ? 2 : 0)});

            float[] flowSpeed = readFloatArray(pbrObj, "flow_speed", readFloatArray(data, "flow_speed", new float[]{0f, 0f}));
            float flowDistort = optFloat(pbrObj, "flow_distort", optFloat(data, "flow_distort", 0f));
            uniforms.putIfAbsent("PbrFlowParams", new float[]{flowSpeed[0], flowSpeed[1], flowDistort, 0f});

            float detailScaleX = 1f, detailScaleY = 1f;
            JsonElement dsEl = pbrObj.has("detail_uv_scale") ? pbrObj.get("detail_uv_scale") : data.get("detail_uv_scale");
            if (dsEl != null) {
                if (dsEl.isJsonPrimitive() && dsEl.getAsJsonPrimitive().isNumber()) {
                    detailScaleX = detailScaleY = dsEl.getAsFloat();
                } else if (dsEl.isJsonArray() && dsEl.getAsJsonArray().size() >= 2) {
                    detailScaleX = dsEl.getAsJsonArray().get(0).getAsFloat();
                    detailScaleY = dsEl.getAsJsonArray().get(1).getAsFloat();
                }
            }
            float detailNormalScale = optFloat(pbrObj, "detail_normal_scale", optFloat(data, "detail_normal_scale", 0.5f));
            uniforms.putIfAbsent("PbrDetailParams", new float[]{detailScaleX, detailScaleY, detailNormalScale, 0f});

            float rimR = 1f, rimG = 1f, rimB = 1f, rimIntensity = 0f, rimPower = 3.0f;
            JsonElement rimEl = pbrObj.has("fresnel_rim") ? pbrObj.get("fresnel_rim") : data.get("fresnel_rim");
            if (rimEl != null) {
                if (rimEl.isJsonPrimitive() && rimEl.getAsJsonPrimitive().isNumber()) {
                    rimIntensity = Math.max(0f, rimEl.getAsFloat());
                } else if (rimEl.isJsonObject()) {
                    JsonObject ro = rimEl.getAsJsonObject();
                    float[] rc = readFloatArray(ro, "color", new float[]{1f, 1f, 1f});
                    rimR = rc[0]; rimG = rc[1]; rimB = rc[2];
                    rimPower = optFloat(ro, "power", 3.0f);
                    rimIntensity = Math.max(0f, optFloat(ro, "intensity", 0f));
                }
            }
            float hdrEmissive = Math.max(0f, Math.min(16f, optFloat(pbrObj, "hdr_emissive_scale", optFloat(data, "hdr_emissive_scale", 1.0f))));
            uniforms.putIfAbsent("PbrFresnelRim", new float[]{rimR, rimG, rimB, rimIntensity});
            uniforms.putIfAbsent("PbrFresnelParams", new float[]{rimPower, hdrEmissive, 0f, 0f});

            float iriStrength = 0f, iriShift = 0f, iriScale = 1f, iriPower = 2.5f;
            float iriMode = 0f; // 0 = f0_max (default), 1 = additive (legacy alpha)
            float iriDesat = 0f, iriNhSoft = 0.85f, iriRoughLink = 0f;
            JsonElement iriEl = pbrObj.has("iridescence") ? pbrObj.get("iridescence") : data.get("iridescence");
            if (iriEl != null && iriEl.isJsonObject()) {
                JsonObject io = iriEl.getAsJsonObject();
                iriStrength = Math.max(0f, optFloat(io, "strength", 0f));
                iriShift = optFloat(io, "shift", 0f);
                iriScale = optFloat(io, "scale", 1f);
                iriPower = optFloat(io, "power", 2.5f);
                String im = optString(io, "mode", "f0_max").toLowerCase(Locale.ROOT);
                iriMode = ("additive".equals(im) || "add".equals(im)) ? 1f : 0f;
                iriDesat = Math.max(0f, Math.min(1f, optFloat(io, "desat", 0f)));
                iriNhSoft = Math.max(0f, Math.min(1f, optFloat(io, "nh_softness", 0.85f)));
                iriRoughLink = Math.max(0f, Math.min(1f, optFloat(io, "rough_link", 0f)));
            }
            uniforms.putIfAbsent("PbrIridescence", new float[]{iriStrength, iriShift, iriScale, iriPower});

            // v1.1.0-beta PBR parity: IBL env params, lod_bias, ACES tone mapping, flowmap overlay mode.
            boolean hasEnvMap = textures.containsKey("Sampler10");
            float envIntensity = Math.max(0f, Math.min(8f, optFloat(pbrObj, "env_intensity", optFloat(data, "env_intensity", 1.0f))));
            float envRotRad = (float) Math.toRadians(optFloat(pbrObj, "env_rotation", optFloat(data, "env_rotation", 0.0f)));
            boolean specAo = optBool(pbrObj, "spec_ao", optBool(data, "spec_ao", true));
            uniforms.putIfAbsent("PbrEnvParams", new float[]{hasEnvMap ? 1f : 0f, envIntensity, envRotRad, specAo ? 1f : 0f});

            float lodBias = Math.max(-4f, Math.min(4f, optFloat(pbrObj, "lod_bias", optFloat(data, "lod_bias", 0.0f))));
            String tmStr = optString(pbrObj, "tone_mapping", optString(data, "tone_mapping", "aces")).toLowerCase(Locale.ROOT);
            float toneMode = switch (tmStr) {
                case "none", "linear" -> 0f;
                case "shoulder" -> 2f;
                default -> 1f;
            };
            float exposure = Math.max(0.05f, Math.min(8f, optFloat(pbrObj, "exposure", optFloat(data, "exposure", 1.0f))));
            uniforms.putIfAbsent("PbrLodTone", new float[]{lodBias, toneMode, exposure, iriMode});
            uniforms.putIfAbsent("PbrIridExt", new float[]{iriDesat, iriNhSoft, iriRoughLink, 5f});

            String fmStr = optString(pbrObj, "flowmap_mode", optString(data, "flowmap_mode", "warp")).toLowerCase(Locale.ROOT);
            float fmOverlay = "overlay".equals(fmStr) ? 1f : 0f;
            String fmMaskStr = optString(pbrObj, "flow_mask_channel", optString(data, "flow_mask_channel", "none")).toLowerCase(Locale.ROOT);
            float fmMaskCh = switch (fmMaskStr) {
                case "r", "0" -> 0f;
                case "g", "1" -> 1f;
                case "b", "2" -> 2f;
                case "a", "3" -> 3f;
                default -> -1f;
            };
            float[] fmContrib = readFloatArray(pbrObj, "flow_contribution",
                    readFloatArray(data, "flow_contribution", new float[]{0f, 0f}));
            uniforms.putIfAbsent("PbrFlowOverlay", new float[]{fmOverlay, fmMaskCh, fmContrib[0], fmContrib[1]});
            float[] fmUvScale = readFloatArray(pbrObj, "flow_uv_scale",
                    readFloatArray(data, "flow_uv_scale", new float[]{1f, 1f}));
            float fmNormDistort = optFloat(pbrObj, "flow_normal_distort", optFloat(data, "flow_normal_distort", 0f));
            uniforms.putIfAbsent("PbrFlowUvScale", new float[]{fmUvScale[0], fmUvScale[1], fmNormDistort, 0f});
            float[] fmR = readFloatArray(pbrObj, "flow_channel_r", readFloatArray(data, "flow_channel_r", new float[]{1f, 0f, 0f}));
            float[] fmG = readFloatArray(pbrObj, "flow_channel_g", readFloatArray(data, "flow_channel_g", new float[]{0f, 1f, 0f}));
            float[] fmB = readFloatArray(pbrObj, "flow_channel_b", readFloatArray(data, "flow_channel_b", new float[]{0f, 0f, 1f}));
            uniforms.putIfAbsent("PbrFlowColR", new float[]{fmR[0], fmR[1], fmR[2], 0f});
            uniforms.putIfAbsent("PbrFlowColG", new float[]{fmG[0], fmG[1], fmG[2], 0f});
            uniforms.putIfAbsent("PbrFlowColB", new float[]{fmB[0], fmB[1], fmB[2], 0f});

            float ccStrength = 0f, ccRough = 0.08f;
            JsonElement ccEl = pbrObj.has("clearcoat") ? pbrObj.get("clearcoat") : data.get("clearcoat");
            if (ccEl != null && ccEl.isJsonObject()) {
                JsonObject co = ccEl.getAsJsonObject();
                ccStrength = Math.max(0f, optFloat(co, "strength", 0f));
                ccRough = optFloat(co, "roughness", 0.08f);
            }
            uniforms.putIfAbsent("PbrClearcoat", new float[]{ccStrength, ccRough, 0f, 0f});

            boolean rfEnabled = false;
            float rfPower = 2.0f, rfEdge = 0.15f, rfCenter = 0.9f;
            JsonElement rfEl = pbrObj.has("reverse_fresnel") ? pbrObj.get("reverse_fresnel") : data.get("reverse_fresnel");
            if (rfEl != null && rfEl.isJsonObject()) {
                JsonObject rfo = rfEl.getAsJsonObject();
                rfEnabled = optBool(rfo, "enabled", true);
                rfPower = optFloat(rfo, "power", 2.0f);
                rfEdge = Math.max(0f, Math.min(1f, optFloat(rfo, "edge_alpha", 0.15f)));
                rfCenter = Math.max(0f, Math.min(1f, optFloat(rfo, "center_alpha", 0.9f)));
            }
            uniforms.putIfAbsent("PbrReverseFresnel", new float[]{rfEnabled ? 1f : 0f, rfPower, rfEdge, rfCenter});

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

        private static void registerTextureQualityHints(java.util.Collection<ResourceLocation> locs,
                                                        boolean skipDownsample, int fbCols, int fbRows) {
            for (ResourceLocation loc : locs) {
                if (skipDownsample) {
                    TmlTextureQuality.protectSurfaceTexture(loc);
                }
                if (fbCols > 1 || fbRows > 1) {
                    TmlTextureQuality.registerFlipbookGrid(loc, fbCols, fbRows);
                }
            }
        }
    }
}
