package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.scorpion.ScorpionState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.logging.log4j.LogManager;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Loads gunpack-specific FX, material routing, and shadow GPU verification rules
 * from {@code assets/<namespace>/nzm_native/ex_fx_profile.json} across loaded resource packs.
 */
public final class ExGunFxProfile {
    public record UiCardEntry(String suffix, String materialKey, JsonObject systemProperties,
                              JsonObject emitter, JsonObject material) {}
    public record EmojiOffsetRule(String side, String axis, float target, float tolerance,
                                  float x, float y, float z) {}

    private static final ExGunFxProfile EMPTY = new ExGunFxProfile();
    private static volatile Object cachedManager;
    private static volatile ExGunFxProfile cachedProfile = EMPTY;
    private static volatile boolean loaded;
    private static volatile long lastEmptyProbeNs;

    private final ResourceLocation[] shadowTextures;
    private final String[] shadowTextureSha256;
    private final Map<String, Integer> shadowAppearanceMaterialCounts;
    private final Set<String> fppDeferredAppearances;

    private final Map<String, String> packagePrefixes;

    private final Set<String> lineTargetSystems;
    private final int lineEmitterIndex;
    private final String lineEmitterName;
    private final String lineTargetMesh;
    private final String lineTargetMaterial;
    private final String lineTargetBaseTexture;
    private final String lineEmojiEvent;
    private final String lineEmojiMode;
    private final List<EmojiOffsetRule> lineEmojiOffsets;
    private final ResourceLocation lineDissolveTexture;
    private final ResourceLocation lineBaseTexture;
    private final ResourceLocation lineAlphaMaskB;
    private final ResourceLocation lineAlphaMaskA;

    private final String uiCardPrefix;
    private final List<UiCardEntry> uiCardEntries;

    private final String meshFacingPrefix;
    private final int meshFacingCount;

    private final Set<String> sharedMuzzleFamilies;
    private final Set<String> sharedMuzzleParticles;
    private final Map<String, String> exactSkinFamilies;
    private final Map<String, String> lowerSkinFamilies;
    private final String defaultFamily;

    private record SideTracerColors(Optional<float[]> left, Optional<float[]> right) {
        Optional<float[]> color(ScorpionState.Side side) {
            return side == ScorpionState.Side.LEFT ? left : side == ScorpionState.Side.RIGHT ? right : Optional.empty();
        }
    }

    private final Set<String> walkEasterSkinTokensLower;
    private final String walkEvent;
    private final boolean walkAllowSkillActive;
    private final String skillCycleEvent;
    private final float specialDrawProbability;
    private final long specialIdleMinMs;
    private final long specialIdleMaxMs;
    private final String dualTracerStateVariable;
    private final Map<String, Map<Integer, SideTracerColors>> dualTracerColorsLower;

    private ExGunFxProfile() {
        this.shadowTextures = new ResourceLocation[0];
        this.shadowTextureSha256 = new String[0];
        this.shadowAppearanceMaterialCounts = Map.of();
        this.fppDeferredAppearances = Set.of();
        this.packagePrefixes = Map.of();
        this.lineTargetSystems = Set.of();
        this.lineEmitterIndex = -1;
        this.lineEmitterName = "";
        this.lineTargetMesh = "";
        this.lineTargetMaterial = "";
        this.lineTargetBaseTexture = "";
        this.lineEmojiEvent = "";
        this.lineEmojiMode = "";
        this.lineEmojiOffsets = List.of();
        this.lineDissolveTexture = null;
        this.lineBaseTexture = null;
        this.lineAlphaMaskB = null;
        this.lineAlphaMaskA = null;
        this.uiCardPrefix = "";
        this.uiCardEntries = List.of();
        this.meshFacingPrefix = "";
        this.meshFacingCount = 0;
        this.sharedMuzzleFamilies = Set.of();
        this.sharedMuzzleParticles = Set.of();
        this.exactSkinFamilies = Map.of();
        this.lowerSkinFamilies = Map.of();
        this.defaultFamily = "";
        this.walkEasterSkinTokensLower = Set.of();
        this.walkEvent = "";
        this.walkAllowSkillActive = false;
        this.skillCycleEvent = "";
        this.specialDrawProbability = 0f;
        this.specialIdleMinMs = 0L;
        this.specialIdleMaxMs = 0L;
        this.dualTracerStateVariable = "";
        this.dualTracerColorsLower = Map.of();
    }

    private ExGunFxProfile(JsonObject root) {
        JsonObject shadow = obj(root, "shadow_gpu_routes");
        List<ResourceLocation> texList = new ArrayList<>();
        for (JsonElement el : arr(shadow, "textures")) {
            ResourceLocation rl = ResourceLocation.tryParse(el.getAsString());
            if (rl != null) texList.add(rl);
        }
        this.shadowTextures = texList.toArray(ResourceLocation[]::new);
        List<String> shaList = new ArrayList<>();
        for (JsonElement el : arr(shadow, "texture_sha256")) {
            shaList.add(el.getAsString());
        }
        this.shadowTextureSha256 = shaList.toArray(String[]::new);
        Map<String, Integer> apps = new HashMap<>();
        for (var e : obj(shadow, "appearances").entrySet()) {
            if (e.getValue().isJsonPrimitive()) apps.put(e.getKey(), e.getValue().getAsInt());
        }
        this.shadowAppearanceMaterialCounts = Map.copyOf(apps);
        if (root.has("fpp_deferred_appearances") && root.get("fpp_deferred_appearances").isJsonArray()) {
            Set<String> deferred = new HashSet<>();
            for (JsonElement el : root.getAsJsonArray("fpp_deferred_appearances")) deferred.add(el.getAsString());
            this.fppDeferredAppearances = Set.copyOf(deferred);
        } else {
            this.fppDeferredAppearances = this.shadowAppearanceMaterialCounts.keySet();
        }

        Map<String, String> prefixes = new HashMap<>();
        for (var e : obj(root, "package_prefixes").entrySet()) {
            if (e.getValue().isJsonPrimitive()) prefixes.put(e.getKey(), e.getValue().getAsString());
        }
        this.packagePrefixes = Map.copyOf(prefixes);

        JsonObject line = obj(root, "line_material");
        Set<String> sys = new HashSet<>();
        for (JsonElement el : arr(line, "target_systems")) sys.add(el.getAsString());
        this.lineTargetSystems = Set.copyOf(sys);
        this.lineEmitterIndex = line.has("emitter_index") ? line.get("emitter_index").getAsInt() : -1;
        this.lineEmitterName = str(line, "emitter_name", "");
        this.lineTargetMesh = str(line, "target_mesh", "");
        this.lineTargetMaterial = str(line, "target_material", "");
        this.lineTargetBaseTexture = str(line, "target_base_texture", "");
        this.lineEmojiEvent = str(line, "emoji_event", "");
        this.lineEmojiMode = str(line, "emoji_mode", "");
        List<EmojiOffsetRule> offsetRules = new ArrayList<>();
        for (JsonElement el : arr(line, "emoji_offsets")) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            JsonArray tr = arr(o, "translation");
            if (tr.size() < 3) continue;
            offsetRules.add(new EmojiOffsetRule(
                    str(o, "side", ""),
                    str(o, "axis", ""),
                    o.has("target") ? o.get("target").getAsFloat() : 0f,
                    o.has("tolerance") ? o.get("tolerance").getAsFloat() : 0.5f,
                    tr.get(0).getAsFloat(),
                    tr.get(1).getAsFloat(),
                    tr.get(2).getAsFloat()));
        }
        this.lineEmojiOffsets = List.copyOf(offsetRules);
        this.lineDissolveTexture = ResourceLocation.tryParse(str(line, "dissolve_texture", ""));
        this.lineBaseTexture = ResourceLocation.tryParse(this.lineTargetBaseTexture);
        this.lineAlphaMaskB = ResourceLocation.tryParse(str(line, "alpha_mask_b", ""));
        this.lineAlphaMaskA = ResourceLocation.tryParse(str(line, "alpha_mask_a", ""));

        JsonObject ui = obj(root, "ui_card_material");
        this.uiCardPrefix = str(ui, "prefix", "");
        List<UiCardEntry> entries = new ArrayList<>();
        for (JsonElement el : arr(ui, "entries")) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            entries.add(new UiCardEntry(
                    str(o, "suffix", ""),
                    str(o, "material_key", ""),
                    obj(o, "system_properties"),
                    obj(o, "emitter"),
                    obj(o, "material")
            ));
        }
        this.uiCardEntries = List.copyOf(entries);

        JsonObject facing = obj(root, "mesh_facing_candidate");
        this.meshFacingPrefix = str(facing, "prefix", "");
        this.meshFacingCount = facing.has("count") ? facing.get("count").getAsInt() : 0;

        JsonObject muzzle = obj(root, "shared_muzzle");
        Set<String> mFamilies = new HashSet<>();
        for (JsonElement el : arr(muzzle, "weapon_families")) mFamilies.add(el.getAsString());
        this.sharedMuzzleFamilies = Set.copyOf(mFamilies);
        Set<String> mParticles = new HashSet<>();
        for (JsonElement el : arr(muzzle, "particle_assets")) mParticles.add(el.getAsString());
        this.sharedMuzzleParticles = Set.copyOf(mParticles);

        JsonObject pc = obj(root, "particle_conditions");
        Map<String, String> exact = new HashMap<>();
        for (var e : obj(pc, "skin_families").entrySet()) {
            exact.put(e.getKey(), e.getValue().getAsString());
        }
        this.exactSkinFamilies = Map.copyOf(exact);
        Map<String, String> lower = new HashMap<>();
        for (var e : obj(pc, "case_insensitive_skin_families").entrySet()) {
            lower.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue().getAsString());
        }
        this.lowerSkinFamilies = Map.copyOf(lower);
        this.defaultFamily = str(pc, "default_family", "");

        JsonObject audio = obj(root, "audio");
        Set<String> walkTokens = new HashSet<>();
        for (JsonElement el : arr(audio, "walk_easter_skin_tokens")) {
            walkTokens.add(el.getAsString().toLowerCase(Locale.ROOT));
        }
        for (JsonElement el : arr(audio, "collection_skin_tokens")) {
            walkTokens.add(el.getAsString().toLowerCase(Locale.ROOT));
        }
        this.walkEasterSkinTokensLower = Set.copyOf(walkTokens);

        JsonObject backend = obj(root, "backend");
        this.walkEvent = str(backend, "walk_event", "");
        this.walkAllowSkillActive = bool(backend, "walk_allow_skill_active", false);
        this.skillCycleEvent = str(backend, "skill_cycle_event", "");
        this.specialDrawProbability = (float) Math.max(0.0, Math.min(1.0, num(backend, "special_draw_probability", 0.0)));
        long idleMin = Math.max(0L, (long) num(backend, "special_idle_min_ms", 0.0));
        long idleMax = Math.max(idleMin, (long) num(backend, "special_idle_max_ms", idleMin));
        this.specialIdleMinMs = idleMin;
        this.specialIdleMaxMs = idleMax;

        JsonObject tracer = obj(root, "dual_tracer_colors");
        this.dualTracerStateVariable = str(tracer, "state_variable", "");
        Map<String, Map<Integer, SideTracerColors>> tracerMap = new HashMap<>();
        JsonObject skins = obj(tracer, "skins");
        for (var skinEntry : skins.entrySet()) {
            if (!skinEntry.getValue().isJsonObject()) continue;
            Map<Integer, SideTracerColors> stateMap = new HashMap<>();
            for (var stateEntry : skinEntry.getValue().getAsJsonObject().entrySet()) {
                if (!stateEntry.getValue().isJsonObject()) continue;
                int stateVal;
                try {
                    stateVal = Integer.parseInt(stateEntry.getKey());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                JsonObject sides = stateEntry.getValue().getAsJsonObject();
                stateMap.put(stateVal, new SideTracerColors(optColor(sides, "LEFT"), optColor(sides, "RIGHT")));
            }
            if (!stateMap.isEmpty()) {
                tracerMap.put(skinEntry.getKey().toLowerCase(Locale.ROOT), Map.copyOf(stateMap));
            }
        }
        this.dualTracerColorsLower = Map.copyOf(tracerMap);
    }

    public static ExGunFxProfile get() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return cachedProfile;
        ResourceManager rm = mc.getResourceManager();
        if (rm == null) return cachedProfile;
        if (loaded && cachedManager == rm) return cachedProfile;
        if (!loaded && cachedManager == rm && System.nanoTime() - lastEmptyProbeNs < 500_000_000L) {
            return cachedProfile;
        }
        return reloadFrom(rm, false);
    }

    public static synchronized void reload(ResourceManager rm) {
        invalidate();
        if (rm != null) {
            reloadFrom(rm, true);
        }
    }

    public static synchronized void invalidate() {
        cachedManager = null;
        cachedProfile = EMPTY;
        loaded = false;
        lastEmptyProbeNs = 0L;
    }

    private static synchronized ExGunFxProfile reloadFrom(ResourceManager rm, boolean force) {
        if (!force && loaded && cachedManager == rm) return cachedProfile;
        if (!force && !loaded && cachedManager == rm && System.nanoTime() - lastEmptyProbeNs < 500_000_000L) {
            return cachedProfile;
        }
        ExGunFxProfile parsedProfile = EMPTY;
        ResourceLocation loadedId = null;
        try {
            Map<ResourceLocation, Resource> found = rm.listResources("nzm_native",
                    id -> id.getPath().equals("nzm_native/ex_fx_profile.json"));
            for (var entry : found.entrySet()) {
                ExGunFxProfile candidate = tryRead(entry.getValue());
                if (candidate != null) {
                    parsedProfile = candidate;
                    loadedId = entry.getKey();
                    break;
                }
            }
            if (parsedProfile == EMPTY) {
                for (String ns : rm.getNamespaces()) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ns, "nzm_native/ex_fx_profile.json");
                    var opt = rm.getResource(id);
                    if (opt.isPresent()) {
                        ExGunFxProfile candidate = tryRead(opt.get());
                        if (candidate != null) {
                            parsedProfile = candidate;
                            loadedId = id;
                            break;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Minecraft mc = Minecraft.getInstance();
        ResourceManager canonical = (mc != null && mc.getResourceManager() != null) ? mc.getResourceManager() : rm;
        if (parsedProfile != EMPTY) {
            cachedProfile = parsedProfile;
            cachedManager = canonical;
            loaded = true;
            lastEmptyProbeNs = 0L;
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                LogManager.getLogger("MeshyLoader").info("[ExGunFxProfile] Loaded profile from {}", loadedId);
            }
        } else {
            cachedProfile = EMPTY;
            cachedManager = canonical;
            loaded = false;
            lastEmptyProbeNs = System.nanoTime();
        }
        return cachedProfile;
    }

    private static ExGunFxProfile tryRead(Resource res) {
        try (var reader = new InputStreamReader(res.open(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (parsed != null && parsed.isJsonObject()) {
                return new ExGunFxProfile(parsed.getAsJsonObject());
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public ResourceLocation[] shadowGpuTextures() { return shadowTextures; }
    public String[] shadowGpuTextureSha256() { return shadowTextureSha256; }
    public boolean supportsShadowAppearance(String appearance) {
        return appearance != null && shadowAppearanceMaterialCounts.containsKey(appearance);
    }
    public boolean supportsShadowAppearance(String appearance, int materialCount) {
        Integer expected = shadowAppearanceMaterialCounts.get(appearance);
        return expected != null && expected == materialCount;
    }
    public boolean supportsFppDeferredAppearance(String appearance) {
        return appearance != null && fppDeferredAppearances.contains(appearance);
    }

    public String normalizePackagePath(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        for (var e : packagePrefixes.entrySet()) {
            if (raw.startsWith(e.getKey())) return e.getValue() + raw.substring(e.getKey().length());
        }
        return raw;
    }

    public Set<String> lineTargetSystems() { return lineTargetSystems; }
    public int lineEmitterIndex() { return lineEmitterIndex; }
    public String lineEmitterName() { return lineEmitterName; }
    public String lineTargetMesh() { return lineTargetMesh; }
    public String lineTargetMaterial() { return lineTargetMaterial; }
    public String lineTargetBaseTexture() { return lineTargetBaseTexture; }
    public String lineEmojiEvent() { return lineEmojiEvent; }
    public String lineEmojiMode() { return lineEmojiMode; }
    public List<EmojiOffsetRule> lineEmojiOffsets() { return lineEmojiOffsets; }
    public ResourceLocation lineDissolveTexture() { return lineDissolveTexture; }
    public ResourceLocation lineBaseTexture() { return lineBaseTexture; }
    public ResourceLocation lineAlphaMaskB() { return lineAlphaMaskB; }
    public ResourceLocation lineAlphaMaskA() { return lineAlphaMaskA; }

    public String uiCardPrefix() { return uiCardPrefix; }
    public List<UiCardEntry> uiCardEntries() { return uiCardEntries; }

    public String meshFacingPrefix() { return meshFacingPrefix; }
    public int meshFacingCount() { return meshFacingCount; }

    public boolean isSharedMuzzleFamily(String family) {
        return !sharedMuzzleFamilies.isEmpty() && sharedMuzzleFamilies.contains(family);
    }

    public boolean isSharedMuzzleParticle(String particlePackage) {
        if (particlePackage == null || particlePackage.isEmpty() || sharedMuzzleParticles.isEmpty()) return false;
        String normalized = normalizePackagePath(particlePackage);
        for (String asset : sharedMuzzleParticles) {
            if (normalized.equals(asset)) return true;
            for (var e : packagePrefixes.entrySet()) {
                if (normalized.equals(e.getKey() + asset) || normalized.equals(e.getValue() + asset)) return true;
            }
        }
        return false;
    }

    public String resolveSkinFamily(String skin) {
        if (skin != null) {
            String direct = exactSkinFamilies.get(skin);
            if (direct != null) return direct;
            String ci = lowerSkinFamilies.get(skin.toLowerCase(Locale.ROOT));
            if (ci != null) return ci;
        }
        return defaultFamily;
    }

    public boolean isWalkEasterSkin(String skin) {
        return skin != null && walkEasterSkinTokensLower.contains(skin.toLowerCase(Locale.ROOT));
    }

    public String walkEvent() { return walkEvent; }
    public boolean walkAllowSkillActive() { return walkAllowSkillActive; }
    public String skillCycleEvent() { return skillCycleEvent; }
    public float specialDrawProbability() { return specialDrawProbability; }
    public long specialIdleMinMs() { return specialIdleMinMs; }
    public long specialIdleMaxMs() { return specialIdleMaxMs; }
    public String dualTracerStateVariable() { return dualTracerStateVariable; }

    public Optional<float[]> resolveDualTracerColor(String skin, int stateValue, ScorpionState.Side side) {
        if (skin == null || side == null || dualTracerColorsLower.isEmpty()) return Optional.empty();
        Map<Integer, SideTracerColors> byState = dualTracerColorsLower.get(skin.toLowerCase(Locale.ROOT));
        if (byState == null) return Optional.empty();
        SideTracerColors palette = byState.get(stateValue);
        return palette == null ? Optional.empty() : palette.color(side);
    }

    private static JsonObject obj(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) return new JsonObject();
        return parent.getAsJsonObject(key);
    }

    private static JsonArray arr(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonArray()) return new JsonArray();
        return parent.getAsJsonArray(key);
    }

    private static String str(JsonObject parent, String key, String def) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return def;
        return parent.get(key).getAsString();
    }

    private static boolean bool(JsonObject parent, String key, boolean def) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonPrimitive()) return def;
        var p = parent.getAsJsonPrimitive(key);
        return p.isBoolean() ? p.getAsBoolean() : def;
    }

    private static double num(JsonObject parent, String key, double def) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonPrimitive()) return def;
        var p = parent.getAsJsonPrimitive(key);
        return p.isNumber() ? p.getAsDouble() : def;
    }

    private static Optional<float[]> optColor(JsonObject parent, String key) {
        JsonArray arr = arr(parent, key);
        if (arr.size() < 3) return Optional.empty();
        float[] rgb = new float[3];
        for (int i = 0; i < 3; i++) {
            JsonElement el = arr.get(i);
            if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return Optional.empty();
            float v = el.getAsFloat();
            rgb[i] = Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 1f;
        }
        return Optional.of(rgb);
    }
}
