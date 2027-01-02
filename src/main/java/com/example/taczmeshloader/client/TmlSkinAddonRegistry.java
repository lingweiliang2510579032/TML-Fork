package com.example.taczmeshloader.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Dual-side-safe registry for cross-pack external skin addon manifests located at
 * {@code assets/<namespace>/tml_skin_addons/*.json}.
 *
 * <p>Must NOT depend on {@code net.minecraft.client.*} or {@code @OnlyIn(Dist.CLIENT)} so that
 * shared registries and headless JVM tests can load it without bootstrapping client classes.</p>
 */
public final class TmlSkinAddonRegistry {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");

    private static volatile Map<ResourceLocation, List<AddonManifest>> BY_TARGET_GEO = Map.of();
    private static volatile List<AddonManifest> ALL_MANIFESTS = List.of();
    private static volatile Map<String, Integer> RUSH_COLOR_BY_WEAPON_SKIN = Map.of();
    private static volatile Map<String, Integer> RUSH_COLOR_BY_SKIN = Map.of();
    private static volatile Map<ResourceLocation, Map<String, ResourceLocation>> DISPLAY_BY_WEAPON = Map.of();
    private static volatile Map<ResourceLocation, Map<String, ResourceLocation>> DISPLAY_BY_GEO = Map.of();
    private static volatile boolean HAS_DISPLAY_OVERRIDES = false;
    private static volatile boolean EXPLICITLY_LOADED = false;

    private TmlSkinAddonRegistry() {}

    public static final class AddonSkinEntry {
        public final String id;
        @Nullable public final String name;
        @Nullable public final String texture;
        @Nullable public final ResourceLocation textureFile;
        @Nullable public final ResourceLocation iconFile;
        @Nullable public final ResourceLocation slotFile;
        @Nullable public final Integer sort;
        @Nullable public final String model;
        @Nullable public final JsonObject thirdPersonHandModels;
        @Nullable public final String displayModel;
        @Nullable public final Integer rushVfxColor;
        @Nullable public final ResourceLocation displayId;

        public AddonSkinEntry(
                String id,
                @Nullable String name,
                @Nullable String texture,
                @Nullable ResourceLocation textureFile,
                @Nullable ResourceLocation iconFile,
                @Nullable ResourceLocation slotFile,
                @Nullable Integer sort,
                @Nullable String model,
                @Nullable JsonObject thirdPersonHandModels,
                @Nullable String displayModel,
                @Nullable Integer rushVfxColor
        ) {
            this(id, name, texture, textureFile, iconFile, slotFile, sort,
                    model, thirdPersonHandModels, displayModel, rushVfxColor, null);
        }

        public AddonSkinEntry(
                String id,
                @Nullable String name,
                @Nullable String texture,
                @Nullable ResourceLocation textureFile,
                @Nullable ResourceLocation iconFile,
                @Nullable ResourceLocation slotFile,
                @Nullable Integer sort,
                @Nullable String model,
                @Nullable JsonObject thirdPersonHandModels,
                @Nullable String displayModel,
                @Nullable Integer rushVfxColor,
                @Nullable ResourceLocation displayId
        ) {
            this.id = id;
            this.name = name;
            this.texture = texture;
            this.textureFile = textureFile;
            this.iconFile = iconFile;
            this.slotFile = slotFile;
            this.sort = sort;
            this.model = model;
            this.thirdPersonHandModels = thirdPersonHandModels;
            this.displayModel = displayModel;
            this.rushVfxColor = rushVfxColor;
            this.displayId = displayId;
        }
    }

    public static final class AddonManifest {
        public final ResourceLocation addonId;
        @Nullable public final ResourceLocation targetWeaponId;
        public final ResourceLocation targetGeo;
        public final List<AddonSkinEntry> skins;
        public final Map<String, JsonObject> surfaces;
        public final Map<String, Map<String, String>> boneTextures;
        public final Map<String, Map<String, float[]>> glowTints;
        @Nullable public final JsonArray fxEmitters;

        public AddonManifest(
                ResourceLocation addonId,
                @Nullable ResourceLocation targetWeaponId,
                ResourceLocation targetGeo,
                List<AddonSkinEntry> skins,
                Map<String, JsonObject> surfaces,
                Map<String, Map<String, String>> boneTextures,
                Map<String, Map<String, float[]>> glowTints,
                @Nullable JsonArray fxEmitters
        ) {
            this.addonId = addonId;
            this.targetWeaponId = targetWeaponId;
            this.targetGeo = targetGeo;
            this.skins = Collections.unmodifiableList(skins);
            this.surfaces = Collections.unmodifiableMap(surfaces);
            this.boneTextures = Collections.unmodifiableMap(boneTextures);
            this.glowTints = Collections.unmodifiableMap(glowTints);
            this.fxEmitters = fxEmitters;
        }
    }

    @Nullable
    public static ResourceLocation normalizeGeoLocation(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation parsed = ResourceLocation.tryParse(raw.trim());
        return normalizeGeoLocation(parsed);
    }

    @Nullable
    public static ResourceLocation normalizeGeoLocation(@Nullable ResourceLocation loc) {
        if (loc == null) return null;
        String stripped = stripGeoPrefixAndSuffix(loc.getPath());
        if (stripped.isEmpty()) return null;
        return ResourceLocation.tryBuild(loc.getNamespace(), "geo_models/" + stripped + ".json");
    }

    @Nullable
    public static ResourceLocation toShortModelId(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation parsed = ResourceLocation.tryParse(raw.trim());
        return toShortModelId(parsed);
    }

    @Nullable
    public static ResourceLocation toShortModelId(@Nullable ResourceLocation loc) {
        if (loc == null) return null;
        String stripped = stripGeoPrefixAndSuffix(loc.getPath());
        if (stripped.isEmpty()) return null;
        return ResourceLocation.tryBuild(loc.getNamespace(), stripped);
    }

    private static String stripGeoPrefixAndSuffix(String path) {
        String p = path == null ? "" : path.trim();
        if (p.startsWith("geo_models/")) {
            p = p.substring("geo_models/".length());
        }
        if (p.endsWith(".json")) {
            p = p.substring(0, p.length() - ".json".length());
        }
        return p;
    }

    @Nullable
    public static ResourceLocation toTextureFileLocation(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String path = rl.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        if (!hasImageSuffix(path)) {
            path = path + ".png";
        }
        return ResourceLocation.tryBuild(rl.getNamespace(), path);
    }

    private static boolean hasImageSuffix(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png")
                || lower.endsWith(".webp")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg");
    }

    @Nullable
    public static Integer parseColorRgb(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive()) {
            var prim = el.getAsJsonPrimitive();
            if (prim.isNumber()) {
                return prim.getAsInt() & 0xFFFFFF;
            }
            if (prim.isString()) {
                String s = prim.getAsString().trim();
                if (s.startsWith("#")) s = s.substring(1);
                else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
                if (s.isEmpty()) return null;
                try {
                    return Integer.parseInt(s, 16) & 0xFFFFFF;
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            if (arr.size() >= 3) {
                try {
                    float r = arr.get(0).getAsFloat();
                    float g = arr.get(1).getAsFloat();
                    float b = arr.get(2).getAsFloat();
                    if (r <= 1.0f && g <= 1.0f && b <= 1.0f) {
                        r *= 255f;
                        g *= 255f;
                        b *= 255f;
                    }
                    int ri = Math.max(0, Math.min(255, Math.round(r)));
                    int gi = Math.max(0, Math.min(255, Math.round(g)));
                    int bi = Math.max(0, Math.min(255, Math.round(b)));
                    return (ri << 16) | (gi << 8) | bi;
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    @Nullable
    public static AddonManifest parseManifest(ResourceLocation addonId, @Nullable JsonObject root) {
        if (addonId == null || root == null) return null;
        if (!root.has("target_geo") || !root.get("target_geo").isJsonPrimitive()) {
            LOG.warn("[TmlSkinAddon] Manifest {} missing valid 'target_geo'; skipping", addonId);
            return null;
        }
        ResourceLocation targetGeo = normalizeGeoLocation(root.get("target_geo").getAsString());
        if (targetGeo == null) {
            LOG.warn("[TmlSkinAddon] Manifest {} has invalid 'target_geo': {}; skipping",
                    addonId, root.get("target_geo"));
            return null;
        }
        ResourceLocation targetWeapon = null;
        if (root.has("target_weapon") && root.get("target_weapon").isJsonPrimitive()) {
            targetWeapon = ResourceLocation.tryParse(root.get("target_weapon").getAsString().trim());
        }

        List<AddonSkinEntry> skins = new ArrayList<>();
        if (root.has("skins") && root.get("skins").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("skins")) {
                if (!el.isJsonObject()) continue;
                JsonObject sObj = el.getAsJsonObject();
                String id = readOptString(sObj, "id");
                if (id == null || id.isBlank()) continue;
                String name = readOptString(sObj, "name");
                String texRaw = readOptString(sObj, "texture");
                ResourceLocation texFile = toTextureFileLocation(texRaw);
                ResourceLocation iconFile = toTextureFileLocation(readOptString(sObj, "icon"));
                ResourceLocation slotFile = toTextureFileLocation(readOptString(sObj, "slot"));
                Integer sort = null;
                if (sObj.has("sort") && sObj.get("sort").isJsonPrimitive()) {
                    try {
                        sort = sObj.get("sort").getAsInt();
                    } catch (Exception ignored) {
                    }
                }
                String model = readOptString(sObj, "model");
                JsonObject tpHands = (sObj.has("third_person_hand_models")
                        && sObj.get("third_person_hand_models").isJsonObject())
                        ? sObj.getAsJsonObject("third_person_hand_models").deepCopy()
                        : null;
                String displayModel = readOptString(sObj, "display_model");
                Integer rushColor = sObj.has("rush_vfx_color") ? parseColorRgb(sObj.get("rush_vfx_color")) : null;
                String displayRaw = readOptString(sObj, "display");
                ResourceLocation displayId = displayRaw != null ? ResourceLocation.tryParse(displayRaw) : null;
                skins.add(new AddonSkinEntry(
                        id, name, texRaw, texFile, iconFile, slotFile, sort,
                        model, tpHands, displayModel, rushColor, displayId
                ));
            }
        }

        Map<String, JsonObject> surfaces = new LinkedHashMap<>();
        if (root.has("surface")) {
            JsonElement surfEl = root.get("surface");
            if (surfEl.isJsonArray()) {
                for (JsonElement el : surfEl.getAsJsonArray()) {
                    if (!el.isJsonObject()) continue;
                    JsonObject surfObj = el.getAsJsonObject();
                    String skin = readOptString(surfObj, "skin");
                    if (skin == null || skin.isBlank()) continue;
                    surfaces.putIfAbsent(skin, surfObj.deepCopy());
                }
            } else if (surfEl.isJsonObject()) {
                JsonObject surfWrap = surfEl.getAsJsonObject();
                if (surfWrap.has("skins") && surfWrap.get("skins").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> e : surfWrap.getAsJsonObject("skins").entrySet()) {
                        if (e.getKey() != null && !e.getKey().isBlank() && e.getValue().isJsonObject()) {
                            surfaces.putIfAbsent(e.getKey(), e.getValue().getAsJsonObject().deepCopy());
                        }
                    }
                }
            }
        }

        Map<String, Map<String, String>> boneTextures = new LinkedHashMap<>();
        if (root.has("bone_textures") && root.get("bone_textures").isJsonObject()) {
            JsonObject btRoot = root.getAsJsonObject("bone_textures");
            for (Map.Entry<String, JsonElement> skinEntry : btRoot.entrySet()) {
                String skinKey = skinEntry.getKey();
                if (skinKey == null || skinKey.isBlank() || !skinEntry.getValue().isJsonObject()) continue;
                Map<String, String> perBone = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> boneEntry : skinEntry.getValue().getAsJsonObject().entrySet()) {
                    if (boneEntry.getValue() != null && boneEntry.getValue().isJsonPrimitive()) {
                        String val = boneEntry.getValue().getAsString().trim();
                        if (!val.isEmpty()) {
                            perBone.put(boneEntry.getKey(), val);
                        }
                    }
                }
                if (!perBone.isEmpty()) {
                    boneTextures.put(skinKey, Collections.unmodifiableMap(perBone));
                }
            }
        }

        Map<String, Map<String, float[]>> glowTints = new LinkedHashMap<>();
        if (root.has("glow_tints") && root.get("glow_tints").isJsonObject()) {
            JsonObject gtRoot = root.getAsJsonObject("glow_tints");
            for (Map.Entry<String, JsonElement> skinEntry : gtRoot.entrySet()) {
                String skinKey = skinEntry.getKey();
                if (skinKey == null || skinKey.isBlank() || !skinEntry.getValue().isJsonObject()) continue;
                Map<String, float[]> perBone = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> boneEntry : skinEntry.getValue().getAsJsonObject().entrySet()) {
                    float[] rgb = parseFloatRgb(boneEntry.getValue());
                    if (rgb != null) {
                        perBone.put(boneEntry.getKey(), rgb);
                    }
                }
                if (!perBone.isEmpty()) {
                    glowTints.put(skinKey, Collections.unmodifiableMap(perBone));
                }
            }
        }

        JsonArray fxEmitters = (root.has("fx_emitters") && root.get("fx_emitters").isJsonArray())
                ? root.getAsJsonArray("fx_emitters").deepCopy()
                : null;

        return new AddonManifest(
                addonId, targetWeapon, targetGeo,
                skins, surfaces, boneTextures, glowTints, fxEmitters
        );
    }

    @Nullable
    private static String readOptString(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return null;
        String val = obj.get(key).getAsString().trim();
        return val.isEmpty() ? null : val;
    }

    @Nullable
    private static float[] parseFloatRgb(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            if (arr.size() >= 3) {
                try {
                    float r = arr.get(0).getAsFloat();
                    float g = arr.get(1).getAsFloat();
                    float b = arr.get(2).getAsFloat();
                    if (r > 1.0f || g > 1.0f || b > 1.0f) {
                        r /= 255f;
                        g /= 255f;
                        b /= 255f;
                    }
                    return new float[]{clamp01(r), clamp01(g), clamp01(b)};
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        Integer rgb = parseColorRgb(el);
        if (rgb != null) {
            return new float[]{
                    ((rgb >> 16) & 0xFF) / 255f,
                    ((rgb >> 8) & 0xFF) / 255f,
                    (rgb & 0xFF) / 255f
            };
        }
        return null;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    public static synchronized void replaceAll(Map<ResourceLocation, JsonObject> rawManifests) {
        replaceAll(rawManifests, true);
    }

    public static synchronized void replaceAll(
            @Nullable Map<ResourceLocation, JsonObject> rawManifests,
            boolean supplementFromDiskScanner
    ) {
        Map<ResourceLocation, JsonObject> mergedRaw = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (rawManifests != null) {
            for (Map.Entry<ResourceLocation, JsonObject> e : rawManifests.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    mergedRaw.put(e.getKey(), e.getValue());
                }
            }
        }
        if (supplementFromDiskScanner) {
            Map<ResourceLocation, String> diskAddons = TmlGunpackScanner.collectCachedSkinAddonJsons();
            for (Map.Entry<ResourceLocation, String> e : diskAddons.entrySet()) {
                if (mergedRaw.containsKey(e.getKey())) continue;
                JsonObject parsed = TmlGunpackScanner.parseLenientJsonObject(e.getValue());
                if (parsed != null) {
                    mergedRaw.put(e.getKey(), parsed);
                } else {
                    LOG.warn("[TmlSkinAddon] Invalid JSON in disk addon {}; skipping", e.getKey());
                }
            }
        }

        Map<ResourceLocation, List<AddonManifest>> byGeo = new LinkedHashMap<>();
        List<AddonManifest> all = new ArrayList<>();
        Map<String, Integer> rushByWeaponSkin = new HashMap<>();
        Map<String, Integer> rushBySkin = new HashMap<>();
        Map<ResourceLocation, Map<String, ResourceLocation>> dispByWeapon = new HashMap<>();
        Map<ResourceLocation, Map<String, ResourceLocation>> dispByGeo = new HashMap<>();

        for (Map.Entry<ResourceLocation, JsonObject> e : mergedRaw.entrySet()) {
            try {
                AddonManifest manifest = parseManifest(e.getKey(), e.getValue());
                if (manifest == null) continue;
                all.add(manifest);
                byGeo.computeIfAbsent(manifest.targetGeo, k -> new ArrayList<>()).add(manifest);
                for (AddonSkinEntry skin : manifest.skins) {
                    if ("base".equals(skin.id)) continue;
                    if (skin.displayId != null) {
                        if (manifest.targetWeaponId != null) {
                            dispByWeapon.computeIfAbsent(manifest.targetWeaponId, k -> new HashMap<>())
                                    .putIfAbsent(skin.id, skin.displayId);
                        }
                        dispByGeo.computeIfAbsent(manifest.targetGeo, k -> new HashMap<>())
                                .putIfAbsent(skin.id, skin.displayId);
                    }
                    if (skin.rushVfxColor == null) continue;
                    if (manifest.targetWeaponId != null) {
                        rushByWeaponSkin.putIfAbsent(manifest.targetWeaponId + "|" + skin.id, skin.rushVfxColor);
                    }
                    rushBySkin.putIfAbsent(skin.id, skin.rushVfxColor);
                }
            } catch (Throwable t) {
                LOG.warn("[TmlSkinAddon] Failed parsing manifest {}; skipping: {}", e.getKey(), t.toString());
            }
        }

        Map<ResourceLocation, List<AddonManifest>> frozenByGeo = new HashMap<>(byGeo.size() * 2 + 1);
        for (Map.Entry<ResourceLocation, List<AddonManifest>> e : byGeo.entrySet()) {
            frozenByGeo.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        Map<ResourceLocation, Map<String, ResourceLocation>> frozenDispWeapon = new HashMap<>(dispByWeapon.size() * 2 + 1);
        for (Map.Entry<ResourceLocation, Map<String, ResourceLocation>> e : dispByWeapon.entrySet()) {
            frozenDispWeapon.put(e.getKey(), Collections.unmodifiableMap(e.getValue()));
        }
        Map<ResourceLocation, Map<String, ResourceLocation>> frozenDispGeo = new HashMap<>(dispByGeo.size() * 2 + 1);
        for (Map.Entry<ResourceLocation, Map<String, ResourceLocation>> e : dispByGeo.entrySet()) {
            frozenDispGeo.put(e.getKey(), Collections.unmodifiableMap(e.getValue()));
        }
        BY_TARGET_GEO = Collections.unmodifiableMap(frozenByGeo);
        ALL_MANIFESTS = Collections.unmodifiableList(all);
        RUSH_COLOR_BY_WEAPON_SKIN = Collections.unmodifiableMap(rushByWeaponSkin);
        RUSH_COLOR_BY_SKIN = Collections.unmodifiableMap(rushBySkin);
        DISPLAY_BY_WEAPON = Collections.unmodifiableMap(frozenDispWeapon);
        DISPLAY_BY_GEO = Collections.unmodifiableMap(frozenDispGeo);
        HAS_DISPLAY_OVERRIDES = !frozenDispWeapon.isEmpty() || !frozenDispGeo.isEmpty();
        EXPLICITLY_LOADED = true;
    }

    public static void reloadFromResources(@Nullable ResourceManager resources) {
        Map<ResourceLocation, JsonObject> raw = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        if (resources != null) {
            Map<ResourceLocation, Resource> found = resources.listResources(
                    "tml_skin_addons",
                    id -> id.getPath().endsWith(".json")
            );
            List<Map.Entry<ResourceLocation, Resource>> sorted = new ArrayList<>(found.entrySet());
            sorted.sort(Comparator.comparing(e -> e.getKey().toString()));
            for (Map.Entry<ResourceLocation, Resource> entry : sorted) {
                ResourceLocation addonId = entry.getKey();
                try (var reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                    StringBuilder sb = new StringBuilder();
                    char[] buf = new char[4096];
                    int n;
                    while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
                    JsonObject parsed = TmlGunpackScanner.parseLenientJsonObject(sb.toString());
                    if (parsed != null) {
                        raw.put(addonId, parsed);
                    } else {
                        LOG.warn("[TmlSkinAddon] Malformed JSON in {}; skipping", addonId);
                    }
                } catch (Throwable t) {
                    LOG.warn("[TmlSkinAddon] Failed reading {}; skipping: {}", addonId, t.toString());
                }
            }
        }
        replaceAll(raw, true);
    }

    private static void ensureSeededFromDiskIfNeeded() {
        if (EXPLICITLY_LOADED) return;
        Map<ResourceLocation, String> disk = TmlGunpackScanner.collectCachedSkinAddonJsons();
        if (!disk.isEmpty()) {
            replaceAll(null, true);
        }
    }

    public static List<AddonManifest> findAddonsForGeo(@Nullable ResourceLocation geoLocation) {
        ResourceLocation norm = normalizeGeoLocation(geoLocation);
        if (norm == null) return List.of();
        ensureSeededFromDiskIfNeeded();
        return BY_TARGET_GEO.getOrDefault(norm, List.of());
    }

    public static Set<ResourceLocation> allTargetGeos() {
        ensureSeededFromDiskIfNeeded();
        return BY_TARGET_GEO.keySet();
    }

    public static List<AddonManifest> allManifests() {
        ensureSeededFromDiskIfNeeded();
        return ALL_MANIFESTS;
    }

    @Nullable
    public static Integer findRushVfxColor(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
        if (skinId == null || skinId.isBlank() || "base".equals(skinId)) return null;
        ensureSeededFromDiskIfNeeded();
        if (weaponId != null) {
            Integer exact = RUSH_COLOR_BY_WEAPON_SKIN.get(weaponId + "|" + skinId);
            if (exact != null) return exact;
        }
        return RUSH_COLOR_BY_SKIN.get(skinId);
    }

    public static boolean hasDisplayOverrides() {
        ensureSeededFromDiskIfNeeded();
        return HAS_DISPLAY_OVERRIDES;
    }

    @Nullable
    public static ResourceLocation findDisplayOverride(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation targetGeo,
            @Nullable String skinId
    ) {
        if (skinId == null || skinId.isEmpty() || "base".equals(skinId)) return null;
        ensureSeededFromDiskIfNeeded();
        if (!HAS_DISPLAY_OVERRIDES) return null;
        if (weaponId != null) {
            Map<String, ResourceLocation> bySkin = DISPLAY_BY_WEAPON.get(weaponId);
            if (bySkin != null) {
                ResourceLocation hit = bySkin.get(skinId);
                if (hit != null) return hit;
            }
        }
        if (targetGeo != null) {
            ResourceLocation normGeo = normalizeGeoLocation(targetGeo);
            if (normGeo != null) {
                Map<String, ResourceLocation> bySkin = DISPLAY_BY_GEO.get(normGeo);
                if (bySkin != null) {
                    return bySkin.get(skinId);
                }
            }
        }
        return null;
    }

    public static synchronized void clear() {
        BY_TARGET_GEO = Map.of();
        ALL_MANIFESTS = List.of();
        RUSH_COLOR_BY_WEAPON_SKIN = Map.of();
        RUSH_COLOR_BY_SKIN = Map.of();
        DISPLAY_BY_WEAPON = Map.of();
        DISPLAY_BY_GEO = Map.of();
        HAS_DISPLAY_OVERRIDES = false;
        EXPLICITLY_LOADED = false;
    }
}
