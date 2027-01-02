package com.example.taczmeshloader.killfx;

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
 * Pure common-safe definition for a data-driven final kill effect ({@code tml/killfx/*.json}).
 * Stores emitter and preset payloads as JSON so server and unit tests never load client-only classes.
 */
public final class KillFxDefinition {

    public static final float DEFAULT_ELITE_MIN_HEALTH = 40.0f;
    public static final float DEFAULT_BOSS_MIN_HEALTH = 150.0f;
    public static final int DEFAULT_STREAK_WINDOW_TICKS = 100;
    public static final int DEFAULT_COOLDOWN_TICKS = 100;
    public static final double DEFAULT_LAST_HOSTILE_RADIUS = 24.0;
    public static final double DEFAULT_BROADCAST_RADIUS = 48.0;

    public final ResourceLocation id;
    public final String displayNameKey;
    @Nullable
    public final ResourceLocation icon;
    public final List<String> compatibleTags;
    public final TriggerConfig trigger;
    @Nullable
    public final SummonModelConfig summonModel;
    public final List<JsonObject> rawEmitters;
    public final List<JsonElement> rawFxPresets;
    @Nullable
    public final ResourceLocation sound;
    public final float soundVolume;
    public final float soundPitch;
    @Nullable
    public final HudBannerConfig hudBanner;
    @Nullable
    public final VictimEffectConfig victimEffect;
    public final Map<String, VariantOverride> variants;

    public KillFxDefinition(
            ResourceLocation id,
            String displayNameKey,
            TriggerConfig trigger,
            @Nullable SummonModelConfig summonModel,
            List<JsonObject> rawEmitters,
            List<JsonElement> rawFxPresets,
            @Nullable ResourceLocation sound,
            float soundVolume,
            float soundPitch,
            @Nullable HudBannerConfig hudBanner,
            Map<String, VariantOverride> variants) {
        this(id, displayNameKey, null, Collections.emptyList(), trigger, summonModel,
                rawEmitters, rawFxPresets, sound, soundVolume, soundPitch, hudBanner, null, variants);
    }

    public KillFxDefinition(
            ResourceLocation id,
            String displayNameKey,
            @Nullable ResourceLocation icon,
            List<String> compatibleTags,
            TriggerConfig trigger,
            @Nullable SummonModelConfig summonModel,
            List<JsonObject> rawEmitters,
            List<JsonElement> rawFxPresets,
            @Nullable ResourceLocation sound,
            float soundVolume,
            float soundPitch,
            @Nullable HudBannerConfig hudBanner,
            Map<String, VariantOverride> variants) {
        this(id, displayNameKey, icon, compatibleTags, trigger, summonModel,
                rawEmitters, rawFxPresets, sound, soundVolume, soundPitch, hudBanner, null, variants);
    }

    public KillFxDefinition(
            ResourceLocation id,
            String displayNameKey,
            @Nullable ResourceLocation icon,
            List<String> compatibleTags,
            TriggerConfig trigger,
            @Nullable SummonModelConfig summonModel,
            List<JsonObject> rawEmitters,
            List<JsonElement> rawFxPresets,
            @Nullable ResourceLocation sound,
            float soundVolume,
            float soundPitch,
            @Nullable HudBannerConfig hudBanner,
            @Nullable VictimEffectConfig victimEffect,
            Map<String, VariantOverride> variants) {
        this.id = id;
        this.displayNameKey = displayNameKey != null ? displayNameKey : "";
        this.icon = icon;
        this.compatibleTags = (compatibleTags == null || compatibleTags.isEmpty())
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(compatibleTags));
        this.trigger = trigger != null ? trigger : TriggerConfig.DEFAULT;
        this.summonModel = summonModel;
        this.rawEmitters = copyObjectList(rawEmitters);
        this.rawFxPresets = copyElementList(rawFxPresets);
        this.sound = sound;
        this.soundVolume = sanitizePositive(soundVolume, 1.0f, 4.0f);
        this.soundPitch = clamp(soundPitch, 0.25f, 4.0f, 1.0f);
        this.hudBanner = hudBanner;
        this.victimEffect = victimEffect;
        this.variants = variants == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(variants));
    }

    /** Total visual lifetime in seconds across summon model, victim effect, and banner. */
    public float maxVisualDurationSec() {
        float dur = 0f;
        if (summonModel != null) dur = Math.max(dur, summonModel.durationSec);
        if (hudBanner != null) dur = Math.max(dur, hudBanner.durationSec);
        if (victimEffect != null && victimEffect.enabled) dur = Math.max(dur, victimEffect.maxDurationSec());
        return dur > 0f ? dur : 2.5f;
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

    @Nullable
    public ResourceLocation resolveSummonTexture(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        if (v.texture != null) return v.texture;
        return summonModel != null ? summonModel.texture : null;
    }

    @Nullable
    public ResourceLocation resolveSummonEmissiveTexture(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        if (v.emissiveTexture != null) return v.emissiveTexture;
        return summonModel != null ? summonModel.emissiveTexture : null;
    }

    @Nullable
    public ResourceLocation resolveHudBannerTexture(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        if (v.hudBannerTexture != null) return v.hudBannerTexture;
        return hudBanner != null ? hudBanner.texture : null;
    }

    @Nullable
    public ResourceLocation resolveSound(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        return v.sound != null ? v.sound : sound;
    }

    public float[] resolveColorScale(@Nullable String skinId) {
        VariantOverride v = resolveVariant(skinId);
        if (v.colorScale != null) {
            return new float[]{v.colorScale[0], v.colorScale[1], v.colorScale[2]};
        }
        return new float[]{1.0f, 1.0f, 1.0f};
    }

    @Nullable
    public static KillFxDefinition parse(ResourceLocation id, String rawJson) {
        if (id == null || rawJson == null || rawJson.isBlank()) return null;
        String clean = stripJsonComments(rawJson);
        JsonReader reader = new JsonReader(new StringReader(clean));
        reader.setLenient(true);
        JsonElement el = JsonParser.parseReader(reader);
        if (el == null || !el.isJsonObject()) return null;
        return parse(id, el.getAsJsonObject());
    }

    @Nullable
    public static KillFxDefinition parse(ResourceLocation id, JsonObject root) {
        if (id == null || root == null) return null;

        String displayNameKey = optString(root, "display_name_key", "");
        ResourceLocation icon = normalizeTexture(optString(root, "icon", ""));
        List<String> compatibleTags = parseTagList(root.get("compatible_tags"));
        TriggerConfig trigger = parseTrigger(optObject(root, "trigger"));
        SummonModelConfig summon = parseSummonModel(optObject(root, "summon_model"));

        List<JsonObject> emitters = new ArrayList<>();
        if (root.has("emitters") && root.get("emitters").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("emitters")) {
                if (el != null && el.isJsonObject()) {
                    emitters.add(el.getAsJsonObject().deepCopy());
                }
            }
        }

        List<JsonElement> presets = new ArrayList<>();
        if (root.has("fx_presets") && root.get("fx_presets").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("fx_presets")) {
                if (el != null && !el.isJsonNull()) {
                    presets.add(el.deepCopy());
                }
            }
        }

        ResourceLocation sound = normalizeSound(optString(root, "sound", ""));
        float soundVol = sanitizePositive(optFloat(root, "sound_volume", 1.0f), 1.0f, 4.0f);
        float soundPitch = clamp(optFloat(root, "sound_pitch", 1.0f), 0.25f, 4.0f, 1.0f);
        HudBannerConfig banner = parseHudBanner(optObject(root, "hud_banner"));
        VictimEffectConfig victimFx = parseVictimEffect(optObject(root, "victim_effect"));

        Map<String, VariantOverride> variants = new LinkedHashMap<>();
        JsonObject varObj = optObject(root, "variants");
        if (varObj != null) {
            for (Map.Entry<String, JsonElement> entry : varObj.entrySet()) {
                if (entry.getValue() != null && entry.getValue().isJsonObject()) {
                    String key = entry.getKey().trim().toLowerCase(Locale.ROOT);
                    if (!key.isEmpty()) {
                        variants.put(key, parseVariant(entry.getValue().getAsJsonObject()));
                    }
                }
            }
        }

        return new KillFxDefinition(
                id, displayNameKey, icon, compatibleTags, trigger, summon, emitters, presets,
                sound, soundVol, soundPitch, banner, victimFx, variants);
    }

    private static List<String> parseTagList(@Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (item != null && item.isJsonPrimitive()) {
                String norm = item.getAsString().trim().toLowerCase(Locale.ROOT);
                if (!norm.isEmpty() && !out.contains(norm)) {
                    out.add(norm);
                }
            }
        }
        return out.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(out);
    }

    private static TriggerConfig parseTrigger(@Nullable JsonObject obj) {
        if (obj == null) return TriggerConfig.DEFAULT;
        List<String> rules;
        if (!obj.has("rules") || obj.get("rules").isJsonNull()) {
            rules = TriggerConfig.DEFAULT_RULES;
        } else {
            List<String> parsed = new ArrayList<>();
            JsonElement rulesEl = obj.get("rules");
            if (rulesEl.isJsonArray()) {
                for (JsonElement el : rulesEl.getAsJsonArray()) {
                    if (el != null && el.isJsonPrimitive()) {
                        String r = el.getAsString().trim().toLowerCase(Locale.ROOT);
                        if (!r.isEmpty() && !parsed.contains(r)) {
                            parsed.add(r);
                        }
                    }
                }
            } else if (rulesEl.isJsonPrimitive()) {
                String r = rulesEl.getAsString().trim().toLowerCase(Locale.ROOT);
                if (!r.isEmpty()) parsed.add(r);
            }
            rules = Collections.unmodifiableList(parsed);
        }
        double lastHostileRadius = Math.max(0.0, optDouble(obj, "last_hostile_radius", DEFAULT_LAST_HOSTILE_RADIUS));
        int streakCount = Math.max(0, optInt(obj, "streak_count", 0));
        int streakWindow = Math.max(1, optInt(obj, "streak_window_ticks", DEFAULT_STREAK_WINDOW_TICKS));
        int cooldown = Math.max(0, optInt(obj, "cooldown_ticks", DEFAULT_COOLDOWN_TICKS));
        double broadcastRadius = Math.max(0.0, optDouble(obj, "broadcast_radius", DEFAULT_BROADCAST_RADIUS));
        float eliteMinHealth = Math.max(1.0f, optFloat(obj, "elite_min_health", DEFAULT_ELITE_MIN_HEALTH));
        float bossMinHealth = Math.max(1.0f, optFloat(obj, "boss_min_health", DEFAULT_BOSS_MIN_HEALTH));
        boolean singleplayerOnly = optBool(obj, "singleplayer_only", false);
        return new TriggerConfig(
                Collections.unmodifiableList(rules),
                lastHostileRadius,
                streakCount,
                streakWindow,
                cooldown,
                broadcastRadius,
                eliteMinHealth,
                bossMinHealth,
                singleplayerOnly);
    }

    @Nullable
    private static SummonModelConfig parseSummonModel(@Nullable JsonObject obj) {
        if (obj == null) return null;
        ResourceLocation geo = normalizeGeo(optString(obj, "geo", ""));
        if (geo == null) return null;
        ResourceLocation tex = normalizeTexture(optString(obj, "texture", ""));
        ResourceLocation emissive = normalizeTexture(optString(obj, "emissive_texture", ""));
        ResourceLocation anim = normalizeAnimation(optString(obj, "animation", ""));
        String clip = optString(obj, "clip", "lastkill");
        if (clip.isEmpty()) clip = "lastkill";
        float duration = clamp(optFloat(obj, "duration_sec", 2.5f), 0.05f, 30.0f, 2.5f);
        float scale = clamp(optFloat(obj, "scale", 1.0f), 0.01f, 32.0f, 1.0f);
        float yOffset = clamp(optFloat(obj, "y_offset", 0.0f), -16.0f, 32.0f, 0.0f);
        boolean faceKiller = optBool(obj, "face_killer", true);

        float[] rim = parseFresnelRim(obj.get("fresnel_rim"), 2.5f);
        float hdrScale = clamp(optFloat(obj, "hdr_emissive_scale", 1.0f), 0.0f, 16.0f, 1.0f);

        boolean anyBoneBloom = false;
        Map<String, SummonBoneOverride> bones = new LinkedHashMap<>();
        JsonObject bonesObj = optObject(obj, "bones");
        if (bonesObj != null) {
            for (Map.Entry<String, JsonElement> be : bonesObj.entrySet()) {
                if (be.getValue() == null || !be.getValue().isJsonObject()) continue;
                String bName = be.getKey().trim();
                if (bName.isEmpty()) continue;
                SummonBoneOverride ov = parseSummonBoneOverride(be.getValue().getAsJsonObject(), rim, hdrScale);
                if (ov.bloom) anyBoneBloom = true;
                bones.put(bName, ov);
            }
        }

        boolean bloomEnabled = hdrScale > 1.001f || anyBoneBloom;
        float bloomIntensity = hdrScale > 1.001f ? Math.min(2.5f, (hdrScale - 1.0f) * 0.55f) : 0.8f;
        float bloomThreshold = 0.9f;
        JsonObject bloomObj = optObject(obj, "bloom");
        if (bloomObj != null) {
            bloomEnabled = optBool(bloomObj, "enabled", bloomEnabled);
            bloomIntensity = clamp(optFloat(bloomObj, "intensity", bloomIntensity), 0.0f, 4.0f, bloomIntensity);
            bloomThreshold = clamp(optFloat(bloomObj, "threshold", 0.9f), 0.0f, 4.0f, 0.9f);
        }
        SummonBloomConfig bloomCfg = new SummonBloomConfig(bloomEnabled, bloomIntensity, bloomThreshold);

        SummonDistortionConfig distCfg = SummonDistortionConfig.DISABLED;
        JsonObject distObj = optObject(obj, "distortion");
        if (distObj != null) {
            boolean dEn = optBool(distObj, "enabled", true);
            float dStr = clamp(optFloat(distObj, "strength", 0.0f), 0.0f, 4.0f, 0.0f);
            distCfg = new SummonDistortionConfig(
                    dEn && dStr > 0.0f,
                    optString(distObj, "bone", ""),
                    dStr,
                    clamp(optFloat(distObj, "radius_px", 24.0f), 1.0f, 256.0f, 24.0f),
                    clamp(optFloat(distObj, "falloff", 2.0f), 0.1f, 8.0f, 2.0f),
                    clamp(optFloat(distObj, "speed", 1.0f), -20.0f, 20.0f, 1.0f));
        }

        return new SummonModelConfig(
                geo, tex, emissive, anim, clip, duration, scale, yOffset, faceKiller,
                new float[]{rim[0], rim[1], rim[2]}, rim[3], rim[4], hdrScale,
                bloomCfg, bones, distCfg);
    }

    private static float[] parseFresnelRim(@Nullable JsonElement el, float defPower) {
        float[] out = new float[]{1.0f, 1.0f, 1.0f, 0.0f, defPower}; // r, g, b, intensity, power
        if (el == null || el.isJsonNull()) return out;
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            out[3] = clamp(el.getAsFloat(), 0.0f, 8.0f, 0.0f);
            return out;
        }
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            float[] c = optColorScale(o, "color");
            if (c != null) { out[0] = c[0]; out[1] = c[1]; out[2] = c[2]; }
            out[3] = clamp(optFloat(o, "intensity", 0.0f), 0.0f, 8.0f, 0.0f);
            out[4] = clamp(optFloat(o, "power", defPower), 0.1f, 16.0f, defPower);
        }
        return out;
    }

    private static SummonBoneOverride parseSummonBoneOverride(JsonObject o, float[] defaultRim, float defaultHdr) {
        ResourceLocation boneTex = normalizeTexture(optString(o, "texture", ""));
        String blend = optString(o, "blend", "").toLowerCase(Locale.ROOT);
        if (!"opaque".equals(blend) && !"alpha_blend".equals(blend) && !"additive".equals(blend)) {
            blend = "translucent".equals(blend) ? "alpha_blend" : "";
        }
        float scrollU = 0.0f, scrollV = 0.0f;
        if (o.has("uv_scroll") && o.get("uv_scroll").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("uv_scroll");
            if (arr.size() >= 1 && arr.get(0).isJsonPrimitive()) scrollU = optArrayFloat(arr, 0, 0.0f);
            if (arr.size() >= 2 && arr.get(1).isJsonPrimitive()) scrollV = optArrayFloat(arr, 1, 0.0f);
        }
        float twistScale = clamp(optFloat(o, "twist_scale", 0.0f), -32.0f, 32.0f, 0.0f);
        String twistAxis = optString(o, "twist_axis", "y").toLowerCase(Locale.ROOT);
        int axisIdx = "x".equals(twistAxis) ? 0 : ("z".equals(twistAxis) ? 2 : 1);
        float twistSpeed = clamp(optFloat(o, "twist_speed", 0.0f), -32.0f, 32.0f, 0.0f);
        float[] rim = o.has("fresnel_rim") ? parseFresnelRim(o.get("fresnel_rim"), defaultRim[4]) : defaultRim;
        float hdr = clamp(optFloat(o, "hdr_emissive_scale", defaultHdr), 0.0f, 16.0f, defaultHdr);
        boolean emissive = optBool(o, "emissive", "additive".equals(blend) || hdr > 1.001f);
        Boolean depthWrite = (o.has("depth_write") && o.get("depth_write").isJsonPrimitive())
                ? Boolean.valueOf(o.get("depth_write").getAsBoolean()) : null;
        float distortion = clamp(optFloat(o, "distortion", 0.0f), 0.0f, 4.0f, 0.0f);
        boolean bloom = optBool(o, "bloom", hdr > 1.001f);

        // v1.1.0-beta MSParticle parity fields (generic UV twist, dual scroll, reverse fresnel, soft particle, TOD, ACES).
        ResourceLocation twistTex = normalizeTexture(optString(o, "twist_tex", ""));
        float twistUvX = 0.0f, twistUvY = 0.0f;
        if (o.has("twist_uv_scale")) {
            JsonElement tuEl = o.get("twist_uv_scale");
            if (tuEl.isJsonPrimitive() && tuEl.getAsJsonPrimitive().isNumber()) {
                twistUvX = twistUvY = clamp(tuEl.getAsFloat(), -8.0f, 8.0f, 0.0f);
            } else if (tuEl.isJsonArray()) {
                JsonArray arr = tuEl.getAsJsonArray();
                twistUvX = clamp(optArrayFloat(arr, 0, 0.0f), -8.0f, 8.0f, 0.0f);
                twistUvY = clamp(optArrayFloat(arr, 1, twistUvX), -8.0f, 8.0f, twistUvX);
            }
        }
        float mainTileX = 1.0f, mainTileY = 1.0f;
        if (o.has("main_tiling") && o.get("main_tiling").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("main_tiling");
            mainTileX = optArrayFloat(arr, 0, 1.0f);
            mainTileY = optArrayFloat(arr, 1, mainTileX);
        }
        float twistTileX = 1.0f, twistTileY = 1.0f;
        if (o.has("twist_tiling") && o.get("twist_tiling").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("twist_tiling");
            twistTileX = optArrayFloat(arr, 0, 1.0f);
            twistTileY = optArrayFloat(arr, 1, twistTileX);
        }
        float mtMU = 0.0f, mtMV = 0.0f, mtTU = 0.0f, mtTV = 0.0f;
        if (o.has("uv_scroll_mt") && o.get("uv_scroll_mt").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("uv_scroll_mt");
            mtMU = optArrayFloat(arr, 0, 0.0f);
            mtMV = optArrayFloat(arr, 1, 0.0f);
            mtTU = optArrayFloat(arr, 2, 0.0f);
            mtTV = optArrayFloat(arr, 3, 0.0f);
        }
        boolean revFEn = false;
        float revFVal = 1.0f, revFPow = 1.0f, revFInt = 1.0f;
        float[] revRimCol = new float[]{rim[0], rim[1], rim[2]};
        JsonObject rfObj = optObject(o, "reverse_fresnel_alpha");
        if (rfObj != null) {
            revFEn = optBool(rfObj, "enabled", true);
            revFVal = clamp(optFloat(rfObj, "value", 1.0f), 0.0f, 4.0f, 1.0f);
            revFPow = clamp(optFloat(rfObj, "power", 1.0f), 0.05f, 16.0f, 1.0f);
            revFInt = clamp(optFloat(rfObj, "intensity", 1.0f), 0.0f, 8.0f, 1.0f);
            float[] rc = optColorScale(rfObj, "rim_color");
            if (rc != null) { revRimCol[0] = rc[0]; revRimCol[1] = rc[1]; revRimCol[2] = rc[2]; }
        }
        // v1.1.0-beta opt-in MultiChannelParticleProfile + Dissolve/Wave/MotionVector channels.
        com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile vfxProfile =
                com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile.DISABLED;
        JsonObject vpObj = optObject(o, "vfx_profile");
        if (vpObj != null) {
            vfxProfile = com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile.parse(vpObj);
        } else if (o.has("mask_tex") || o.has("dissolve_tex") || o.has("wave_tex")
                || o.has("motion_vector_tex") || o.has("flipbook_cols")
                || o.has("flipbook_rows") || o.has("flipbook_fps")
                || o.has("premultiply_alpha") || o.has("one_pass_linear_hdr")) {
            JsonObject synth = new JsonObject();
            synth.addProperty("main", boneTex != null ? boneTex.toString() : "inherit");
            if (o.has("mask_tex")) synth.add("mask", o.get("mask_tex"));
            if (o.has("dissolve_tex")) synth.add("dissolve", o.get("dissolve_tex"));
            if (o.has("twist_tex")) synth.add("twist", o.get("twist_tex"));
            if (o.has("wave_tex")) synth.add("wave", o.get("wave_tex"));
            if (o.has("motion_vector_tex")) synth.add("motion_vector", o.get("motion_vector_tex"));
            if (o.has("flipbook_cols")) synth.add("flipbook_cols", o.get("flipbook_cols"));
            if (o.has("flipbook_rows")) synth.add("flipbook_rows", o.get("flipbook_rows"));
            if (o.has("flipbook_fps")) synth.add("flipbook_fps", o.get("flipbook_fps"));
            if (o.has("soft_particle_fade")) synth.add("soft_inv_fade", o.get("soft_particle_fade"));
            if (o.has("premultiply_alpha")) synth.add("premultiply_alpha", o.get("premultiply_alpha"));
            if (o.has("tod_light")) synth.add("tod_light_weight", o.get("tod_light"));
            if (o.has("hdr_emissive_scale")) synth.add("hdr_scale", o.get("hdr_emissive_scale"));
            if (o.has("one_pass_linear_hdr")) synth.add("one_pass_linear_hdr", o.get("one_pass_linear_hdr"));
            vfxProfile = com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile.parse(synth);
        }

        if (twistTex == null && vfxProfile.enabled && !vfxProfile.twistTex.isEmpty() && !"inherit".equals(vfxProfile.twistTex)) {
            twistTex = normalizeTexture(vfxProfile.twistTex);
        }
        ResourceLocation maskTex = normalizeTexture(optString(o, "mask_tex", ""));
        if (maskTex == null && vfxProfile.enabled && !vfxProfile.maskTex.isEmpty()) {
            maskTex = normalizeTexture(vfxProfile.maskTex);
        }
        ResourceLocation dissolveTex = normalizeTexture(optString(o, "dissolve_tex", ""));
        if (dissolveTex == null && vfxProfile.enabled && !vfxProfile.dissolveTex.isEmpty()) {
            dissolveTex = normalizeTexture(vfxProfile.dissolveTex);
        }
        ResourceLocation waveTex = normalizeTexture(optString(o, "wave_tex", ""));
        if (waveTex == null && vfxProfile.enabled && !vfxProfile.waveTex.isEmpty()) {
            waveTex = normalizeTexture(vfxProfile.waveTex);
        }
        ResourceLocation mvTex = normalizeTexture(optString(o, "motion_vector_tex", ""));
        if (mvTex == null && vfxProfile.enabled && !vfxProfile.motionVectorTex.isEmpty()) {
            mvTex = normalizeTexture(vfxProfile.motionVectorTex);
        }

        float softFade = clamp(optFloat(o, "soft_particle_fade", 0.0f), 0.0f, 32.0f, 0.0f);
        if (!o.has("soft_particle_fade") && vfxProfile.enabled && vfxProfile.softParticle) {
            softFade = clamp(vfxProfile.invFade, 0.0f, 32.0f, 0.0f);
        }
        float todLight = clamp(optFloat(o, "tod_light", 0.0f), 0.0f, 1.0f, 0.0f);
        if (!o.has("tod_light") && vfxProfile.enabled && o.has("vfx_profile")) {
            todLight = clamp(vfxProfile.todLightWeight, 0.0f, 1.0f, 0.0f);
        }
        if (!o.has("hdr_emissive_scale") && vfxProfile.enabled && vfxProfile.hdrScale > 1.001f) {
            hdr = clamp(vfxProfile.hdrScale, 0.0f, 16.0f, defaultHdr);
            emissive = optBool(o, "emissive", "additive".equals(blend) || hdr > 1.001f);
            bloom = optBool(o, "bloom", hdr > 1.001f);
        }
        float dissolveThreshold = clamp(optFloat(o, "dissolve_threshold", 0.0f), 0.0f, 1.0f, 0.0f);
        boolean dissolveAuto = optBool(o, "dissolve_auto", false);
        float dissolveEdgeWidth = clamp(optFloat(o, "dissolve_edge_width", 0.08f), 0.001f, 0.5f, 0.08f);
        float[] dissolveEdgeColor = optColorScale(o, "dissolve_edge_color");
        if (dissolveEdgeColor == null) dissolveEdgeColor = new float[]{1.0f, 1.0f, 1.0f};
        float dissolveEdgeIntensity = clamp(optFloat(o, "dissolve_edge_intensity", 1.5f), 0.0f, 16.0f, 1.5f);
        float waveStrength = clamp(optFloat(o, "wave_strength", 0.05f), -1.0f, 1.0f, 0.05f);
        float waveScrollU = 0.0f, waveScrollV = 0.0f;
        if (o.has("wave_scroll") && o.get("wave_scroll").isJsonArray()) {
            JsonArray ws = o.getAsJsonArray("wave_scroll");
            waveScrollU = optArrayFloat(ws, 0, 0.0f);
            waveScrollV = optArrayFloat(ws, 1, 0.0f);
        }
        float mvStrength = clamp(optFloat(o, "motion_vector_strength", 0.08f), -1.0f, 1.0f, 0.08f);

        String tm = optString(o, "tone_mapping", "aces").toLowerCase(Locale.ROOT);
        boolean toneAces = !"none".equals(tm) && !"linear".equals(tm);

        return new SummonBoneOverride(
                boneTex, blend, scrollU, scrollV, twistScale, axisIdx, twistSpeed,
                revFEn ? revRimCol : new float[]{rim[0], rim[1], rim[2]}, rim[3], rim[4],
                hdr, emissive, depthWrite, distortion, bloom,
                twistTex, twistUvX, twistUvY, mainTileX, mainTileY, twistTileX, twistTileY,
                mtMU, mtMV, mtTU, mtTV, revFEn, revFVal, revFPow, revFInt, softFade, todLight, toneAces,
                vfxProfile, maskTex, dissolveTex, waveTex, mvTex,
                dissolveThreshold, dissolveEdgeWidth, dissolveEdgeColor, dissolveEdgeIntensity, dissolveAuto,
                waveStrength, waveScrollU, waveScrollV, mvStrength);
    }

    private static float optArrayFloat(JsonArray arr, int idx, float def) {
        if (idx < 0 || idx >= arr.size()) return def;
        JsonElement el = arr.get(idx);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            float v = el.getAsFloat();
            return Float.isFinite(v) ? v : def;
        }
        return def;
    }

    @Nullable
    private static HudBannerConfig parseHudBanner(@Nullable JsonObject obj) {
        if (obj == null) return null;
        ResourceLocation tex = normalizeTexture(optString(obj, "texture", ""));
        if (tex == null) return null;
        float duration = clamp(optFloat(obj, "duration_sec", 2.5f), 0.1f, 30.0f, 2.5f);
        float rawY = optFloat(obj, "y_percent", 0.82f);
        float yPercent = normalizePercentFraction(rawY);
        int width = Math.max(16, Math.min(2048, optInt(obj, "width", 220)));
        int height = Math.max(8, Math.min(1024, optInt(obj, "height", 56)));
        float[] colorScale = optColorScale(obj, "color_scale");
        return new HudBannerConfig(tex, duration, yPercent, width, height, colorScale);
    }

    @Nullable
    private static VictimEffectConfig parseVictimEffect(@Nullable JsonObject obj) {
        if (obj == null) return null;
        boolean enabled = optBool(obj, "enabled", true);
        float consumeDelay = clamp(optFloat(obj, "consume_delay_sec", 1.35f), 0.05f, 15.0f, 1.35f);
        float dissolveDur = clamp(optFloat(obj, "dissolve_duration_sec", 0.70f), 0.05f, 10.0f, 0.70f);
        float liftHeight = clamp(optFloat(obj, "lift_height", 0.35f), 0.0f, 4.0f, 0.35f);
        float shakeAmp = clamp(optFloat(obj, "shake_amplitude", 0.045f), 0.0f, 0.5f, 0.045f);
        boolean suppressCorpse = optBool(obj, "suppress_vanilla_corpse", true);
        float vortexDur = clamp(optFloat(obj, "vortex_duration_sec", Math.max(consumeDelay + 1.85f, 3.2f)), 0.1f, 20.0f, 3.2f);
        float vortexRadius = clamp(optFloat(obj, "vortex_radius", 1.90f), 0.2f, 12.0f, 1.90f);
        float vortexSpin = clamp(optFloat(obj, "vortex_spin_speed", 3.0f), -20.0f, 20.0f, 3.0f);
        float[] vortexColor = optColorScale(obj, "vortex_color");
        if (vortexColor == null) vortexColor = new float[]{1.0f, 0.10f, 0.08f};
        float pillarDelay = clamp(optFloat(obj, "pillar_delay_sec", consumeDelay), 0.0f, 15.0f, consumeDelay);
        float pillarDur = clamp(optFloat(obj, "pillar_duration_sec", 1.85f), 0.1f, 15.0f, 1.85f);
        float pillarRadius = clamp(optFloat(obj, "pillar_radius", 0.90f), 0.1f, 8.0f, 0.90f);
        float pillarHeight = clamp(optFloat(obj, "pillar_height", 5.2f), 0.5f, 32.0f, 5.2f);
        float[] pillarColor = optColorScale(obj, "pillar_color");
        if (pillarColor == null) pillarColor = new float[]{1.0f, 0.14f, 0.10f};
        float shockwaveRadius = clamp(optFloat(obj, "shockwave_radius", 3.0f), 0.0f, 16.0f, 3.0f);
        return new VictimEffectConfig(
                enabled,
                consumeDelay,
                dissolveDur,
                liftHeight,
                shakeAmp,
                suppressCorpse,
                vortexDur,
                vortexRadius,
                vortexSpin,
                vortexColor,
                pillarDelay,
                pillarDur,
                pillarRadius,
                pillarHeight,
                pillarColor,
                shockwaveRadius);
    }

    private static VariantOverride parseVariant(JsonObject obj) {
        ResourceLocation tex = normalizeTexture(optString(obj, "texture", ""));
        ResourceLocation emissive = normalizeTexture(optString(obj, "emissive_texture", ""));
        ResourceLocation bannerTex = normalizeTexture(optString(obj, "hud_banner_texture", ""));
        if (bannerTex == null) {
            bannerTex = normalizeTexture(optString(obj, "banner_texture", ""));
        }
        JsonObject nestedBanner = optObject(obj, "hud_banner");
        if (bannerTex == null && nestedBanner != null) {
            bannerTex = normalizeTexture(optString(nestedBanner, "texture", ""));
        }
        JsonObject nestedSummon = optObject(obj, "summon_model");
        if (nestedSummon != null) {
            if (tex == null) tex = normalizeTexture(optString(nestedSummon, "texture", ""));
            if (emissive == null) emissive = normalizeTexture(optString(nestedSummon, "emissive_texture", ""));
        }
        ResourceLocation variantSound = normalizeSound(optString(obj, "sound", ""));
        float[] colorScale = optColorScale(obj, "color_scale");
        return new VariantOverride(tex, emissive, bannerTex, variantSound, colorScale);
    }

    /** Normalizes either fractional {@code [0,1]} or percentage {@code (1,100]} to {@code [0,1]}. */
    public static float normalizePercentFraction(float rawValue) {
        if (!Float.isFinite(rawValue)) return 0.82f;
        float frac = rawValue > 1.0f ? (rawValue / 100.0f) : rawValue;
        return clamp(frac, 0.0f, 1.0f, 0.82f);
    }

    /**
     * Converts both full texture paths ({@code ns:textures/killfx/foo.png}) and short sprite IDs
     * ({@code ns:killfx/foo}) to canonical {@code ns:textures/...png} ResourceLocations.
     */
    @Nullable
    public static ResourceLocation normalizeTexture(@Nullable String raw) {
        ResourceLocation parsed = parseLocation(raw);
        if (parsed == null) return null;
        String path = parsed.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        if (!path.endsWith(".png")) {
            path = path + ".png";
        }
        return ResourceLocation.tryBuild(parsed.getNamespace(), path);
    }

    /**
     * Converts both full geo paths ({@code ns:geo/killfx/foo.geo.json}) and short IDs
     * ({@code ns:killfx/foo}) to canonical {@code ns:geo/...json} paths.
     */
    @Nullable
    public static ResourceLocation normalizeGeo(@Nullable String raw) {
        ResourceLocation parsed = parseLocation(raw);
        if (parsed == null) return null;
        String path = parsed.getPath();
        if (!path.startsWith("geo/") && !path.startsWith("geo_models/")) {
            path = "geo/" + path;
        }
        if (!path.endsWith(".json")) {
            path = path + ".geo.json";
        }
        return ResourceLocation.tryBuild(parsed.getNamespace(), path);
    }

    /** Converts a weapon/melee display {@code model} reference (e.g. {@code ns:gun/foo_geo}) to {@code geo_models/...json}. */
    @Nullable
    public static ResourceLocation normalizeWeaponGeoPath(@Nullable ResourceLocation modelId) {
        if (modelId == null) return null;
        String path = modelId.getPath();
        if (!path.startsWith("geo_models/") && !path.startsWith("geo/")) {
            path = "geo_models/" + path;
        }
        if (!path.endsWith(".json")) {
            path = path + ".json";
        }
        return ResourceLocation.tryBuild(modelId.getNamespace(), path);
    }

    /** Converts both full animation paths and short IDs to {@code ns:animations/...animation.json}. */
    @Nullable
    public static ResourceLocation normalizeAnimation(@Nullable String raw) {
        ResourceLocation parsed = parseLocation(raw);
        if (parsed == null) return null;
        String path = parsed.getPath();
        if (!path.startsWith("animations/")) {
            path = "animations/" + path;
        }
        if (!path.endsWith(".json")) {
            path = path + ".animation.json";
        }
        return ResourceLocation.tryBuild(parsed.getNamespace(), path);
    }

    @Nullable
    public static ResourceLocation normalizeSound(@Nullable String raw) {
        return parseLocation(raw);
    }

    @Nullable
    public static ResourceLocation parseLocation(@Nullable String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        return ResourceLocation.tryParse(trimmed);
    }

    /** Strips {@code // line} and {@code /* block * /} JSONC comments while preserving string literals. */
    public static String stripJsonComments(String src) {
        if (src == null || src.isEmpty()) return "";
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        boolean inStr = false;
        boolean esc = false;
        int i = 0;
        if (src.charAt(0) == '\uFEFF') {
            i = 1;
        }
        for (; i < n; i++) {
            char c = src.charAt(i);
            if (inStr) {
                out.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
                out.append(c);
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                i += 2;
                while (i < n && src.charAt(i) != '\n' && src.charAt(i) != '\r') i++;
                i--;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static List<JsonObject> copyObjectList(List<JsonObject> in) {
        if (in == null || in.isEmpty()) return Collections.emptyList();
        List<JsonObject> copy = new ArrayList<>(in.size());
        for (JsonObject o : in) {
            if (o != null) copy.add(o.deepCopy());
        }
        return Collections.unmodifiableList(copy);
    }

    private static List<JsonElement> copyElementList(List<JsonElement> in) {
        if (in == null || in.isEmpty()) return Collections.emptyList();
        List<JsonElement> copy = new ArrayList<>(in.size());
        for (JsonElement e : in) {
            if (e != null) copy.add(e.deepCopy());
        }
        return Collections.unmodifiableList(copy);
    }

    @Nullable
    private static JsonObject optObject(JsonObject obj, String key) {
        if (!obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : null;
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            return el.getAsString();
        }
        return fallback;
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

    private static double optDouble(JsonObject obj, String key, double fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            double v = el.getAsDouble();
            return Double.isFinite(v) ? v : fallback;
        }
        return fallback;
    }

    private static int optInt(JsonObject obj, String key, int fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        return fallback;
    }

    private static boolean optBool(JsonObject obj, String key, boolean fallback) {
        if (!obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            return el.getAsBoolean();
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

    public static final class TriggerConfig {
        public static final List<String> DEFAULT_RULES = List.of("boss", "elite", "last_hostile_in_radius");
        public static final TriggerConfig DEFAULT = new TriggerConfig(
                DEFAULT_RULES,
                DEFAULT_LAST_HOSTILE_RADIUS,
                0,
                DEFAULT_STREAK_WINDOW_TICKS,
                DEFAULT_COOLDOWN_TICKS,
                DEFAULT_BROADCAST_RADIUS,
                DEFAULT_ELITE_MIN_HEALTH,
                DEFAULT_BOSS_MIN_HEALTH,
                false);

        public final List<String> rules;
        public final double lastHostileRadius;
        public final int streakCount;
        public final int streakWindowTicks;
        public final int cooldownTicks;
        public final double broadcastRadius;
        public final float eliteMinHealth;
        public final float bossMinHealth;
        public final boolean singleplayerOnly;

        public TriggerConfig(
                List<String> rules,
                double lastHostileRadius,
                int streakCount,
                int streakWindowTicks,
                int cooldownTicks,
                double broadcastRadius,
                float eliteMinHealth,
                float bossMinHealth,
                boolean singleplayerOnly) {
            this.rules = rules != null ? rules : Collections.emptyList();
            this.lastHostileRadius = lastHostileRadius;
            this.streakCount = streakCount;
            this.streakWindowTicks = streakWindowTicks;
            this.cooldownTicks = cooldownTicks;
            this.broadcastRadius = broadcastRadius;
            this.eliteMinHealth = eliteMinHealth;
            this.bossMinHealth = bossMinHealth;
            this.singleplayerOnly = singleplayerOnly;
        }
    }

    public static final class SummonBloomConfig {
        public static final SummonBloomConfig DISABLED = new SummonBloomConfig(false, 0.8f, 0.9f);
        public final boolean enabled;
        public final float intensity;
        public final float threshold;

        public SummonBloomConfig(boolean enabled, float intensity, float threshold) {
            this.enabled = enabled;
            this.intensity = intensity;
            this.threshold = threshold;
        }
    }

    public static final class SummonDistortionConfig {
        public static final SummonDistortionConfig DISABLED = new SummonDistortionConfig(false, "", 0.0f, 24.0f, 2.0f, 1.0f);
        public final boolean enabled;
        public final String bone;
        public final float strength;
        public final float radiusPx;
        public final float falloff;
        public final float speed;

        public SummonDistortionConfig(boolean enabled, String bone, float strength, float radiusPx, float falloff, float speed) {
            this.enabled = enabled;
            this.bone = bone == null ? "" : bone;
            this.strength = strength;
            this.radiusPx = radiusPx;
            this.falloff = falloff;
            this.speed = speed;
        }
    }

    public static final class SummonBoneOverride {
        @Nullable public final ResourceLocation texture;
        public final String blend; // "", "opaque", "alpha_blend", "additive"
        public final float uvScrollU;
        public final float uvScrollV;
        public final float twistScale;
        public final int twistAxis; // 0=x, 1=y, 2=z
        public final float twistSpeed;
        public final float[] fresnelColor;
        public final float fresnelIntensity;
        public final float fresnelPower;
        public final float hdrEmissiveScale;
        public final boolean emissive;
        @Nullable public final Boolean depthWrite;
        public final float distortion;
        public final boolean bloom;
        @Nullable public final ResourceLocation twistTex;
        public final float twistUvScaleX;
        public final float twistUvScaleY;
        public final float mainTileX;
        public final float mainTileY;
        public final float twistTileX;
        public final float twistTileY;
        public final float scrollMtMainU;
        public final float scrollMtMainV;
        public final float scrollMtTwistU;
        public final float scrollMtTwistV;
        public final boolean revFresnelEnabled;
        public final float revFresnelValue;
        public final float revFresnelPower;
        public final float revFresnelIntensity;
        public final float softParticleFade;
        public final float todLight;
        public final boolean toneMappingAces;
        public final com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile vfxProfile;
        @Nullable public final ResourceLocation maskTex;
        @Nullable public final ResourceLocation dissolveTex;
        @Nullable public final ResourceLocation waveTex;
        @Nullable public final ResourceLocation motionVectorTex;
        public final float dissolveThreshold;
        public final float dissolveEdgeWidth;
        public final float[] dissolveEdgeColor;
        public final float dissolveEdgeIntensity;
        public final boolean dissolveAutoProgress;
        public final float waveStrength;
        public final float waveScrollU;
        public final float waveScrollV;
        public final float motionVectorStrength;

        public SummonBoneOverride(
                @Nullable ResourceLocation texture, String blend,
                float uvScrollU, float uvScrollV,
                float twistScale, int twistAxis, float twistSpeed,
                float[] fresnelColor, float fresnelIntensity, float fresnelPower,
                float hdrEmissiveScale, boolean emissive, @Nullable Boolean depthWrite,
                float distortion, boolean bloom) {
            this(texture, blend, uvScrollU, uvScrollV, twistScale, twistAxis, twistSpeed,
                    fresnelColor, fresnelIntensity, fresnelPower, hdrEmissiveScale, emissive, depthWrite,
                    distortion, bloom, null, 0f, 0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f, 0f,
                    false, 1f, 1f, 1f, 0f, 0f, true);
        }

        public SummonBoneOverride(
                @Nullable ResourceLocation texture, String blend,
                float uvScrollU, float uvScrollV,
                float twistScale, int twistAxis, float twistSpeed,
                float[] fresnelColor, float fresnelIntensity, float fresnelPower,
                float hdrEmissiveScale, boolean emissive, @Nullable Boolean depthWrite,
                float distortion, boolean bloom,
                @Nullable ResourceLocation twistTex, float twistUvScaleX, float twistUvScaleY,
                float mainTileX, float mainTileY, float twistTileX, float twistTileY,
                float scrollMtMainU, float scrollMtMainV, float scrollMtTwistU, float scrollMtTwistV,
                boolean revFresnelEnabled, float revFresnelValue, float revFresnelPower, float revFresnelIntensity,
                float softParticleFade, float todLight, boolean toneMappingAces) {
            this(texture, blend, uvScrollU, uvScrollV, twistScale, twistAxis, twistSpeed,
                    fresnelColor, fresnelIntensity, fresnelPower, hdrEmissiveScale, emissive, depthWrite,
                    distortion, bloom, twistTex, twistUvScaleX, twistUvScaleY, mainTileX, mainTileY,
                    twistTileX, twistTileY, scrollMtMainU, scrollMtMainV, scrollMtTwistU, scrollMtTwistV,
                    revFresnelEnabled, revFresnelValue, revFresnelPower, revFresnelIntensity,
                    softParticleFade, todLight, toneMappingAces,
                    com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile.DISABLED,
                    null, null, null, null, 0f, 0.08f, new float[]{1f, 1f, 1f}, 1.5f, false,
                    0.05f, 0f, 0f, 0.08f);
        }

        public SummonBoneOverride(
                @Nullable ResourceLocation texture, String blend,
                float uvScrollU, float uvScrollV,
                float twistScale, int twistAxis, float twistSpeed,
                float[] fresnelColor, float fresnelIntensity, float fresnelPower,
                float hdrEmissiveScale, boolean emissive, @Nullable Boolean depthWrite,
                float distortion, boolean bloom,
                @Nullable ResourceLocation twistTex, float twistUvScaleX, float twistUvScaleY,
                float mainTileX, float mainTileY, float twistTileX, float twistTileY,
                float scrollMtMainU, float scrollMtMainV, float scrollMtTwistU, float scrollMtTwistV,
                boolean revFresnelEnabled, float revFresnelValue, float revFresnelPower, float revFresnelIntensity,
                float softParticleFade, float todLight, boolean toneMappingAces,
                @Nullable com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile vfxProfile,
                @Nullable ResourceLocation maskTex, @Nullable ResourceLocation dissolveTex,
                @Nullable ResourceLocation waveTex, @Nullable ResourceLocation motionVectorTex,
                float dissolveThreshold, float dissolveEdgeWidth, @Nullable float[] dissolveEdgeColor,
                float dissolveEdgeIntensity, boolean dissolveAutoProgress,
                float waveStrength, float waveScrollU, float waveScrollV, float motionVectorStrength) {
            this.texture = texture;
            this.blend = blend == null ? "" : blend;
            this.uvScrollU = uvScrollU;
            this.uvScrollV = uvScrollV;
            this.twistScale = twistScale;
            this.twistAxis = twistAxis;
            this.twistSpeed = twistSpeed;
            this.fresnelColor = fresnelColor != null && fresnelColor.length >= 3
                    ? fresnelColor : new float[]{1.0f, 1.0f, 1.0f};
            this.fresnelIntensity = fresnelIntensity;
            this.fresnelPower = fresnelPower;
            this.hdrEmissiveScale = hdrEmissiveScale;
            this.emissive = emissive;
            this.depthWrite = depthWrite;
            this.distortion = distortion;
            this.bloom = bloom;
            this.twistTex = twistTex;
            this.twistUvScaleX = twistUvScaleX;
            this.twistUvScaleY = twistUvScaleY;
            this.mainTileX = mainTileX;
            this.mainTileY = mainTileY;
            this.twistTileX = twistTileX;
            this.twistTileY = twistTileY;
            this.scrollMtMainU = scrollMtMainU;
            this.scrollMtMainV = scrollMtMainV;
            this.scrollMtTwistU = scrollMtTwistU;
            this.scrollMtTwistV = scrollMtTwistV;
            this.revFresnelEnabled = revFresnelEnabled;
            this.revFresnelValue = revFresnelValue;
            this.revFresnelPower = revFresnelPower;
            this.revFresnelIntensity = revFresnelIntensity;
            this.softParticleFade = softParticleFade;
            this.todLight = todLight;
            this.toneMappingAces = toneMappingAces;
            this.vfxProfile = vfxProfile != null
                    ? vfxProfile : com.example.taczmeshloader.engine.vfx.MultiChannelParticleProfile.DISABLED;
            this.maskTex = maskTex;
            this.dissolveTex = dissolveTex;
            this.waveTex = waveTex;
            this.motionVectorTex = motionVectorTex;
            this.dissolveThreshold = dissolveThreshold;
            this.dissolveEdgeWidth = dissolveEdgeWidth;
            this.dissolveEdgeColor = dissolveEdgeColor != null && dissolveEdgeColor.length >= 3
                    ? dissolveEdgeColor : new float[]{1.0f, 1.0f, 1.0f};
            this.dissolveEdgeIntensity = dissolveEdgeIntensity;
            this.dissolveAutoProgress = dissolveAutoProgress;
            this.waveStrength = waveStrength;
            this.waveScrollU = waveScrollU;
            this.waveScrollV = waveScrollV;
            this.motionVectorStrength = motionVectorStrength;
        }
    }

    public static final class SummonModelConfig {
        public final ResourceLocation geo;
        @Nullable
        public final ResourceLocation texture;
        @Nullable
        public final ResourceLocation emissiveTexture;
        @Nullable
        public final ResourceLocation animation;
        public final String clip;
        public final float durationSec;
        public final float scale;
        public final float yOffset;
        public final boolean faceKiller;
        public final float[] fresnelColor;
        public final float fresnelIntensity;
        public final float fresnelPower;
        public final float hdrEmissiveScale;
        public final SummonBloomConfig bloom;
        public final Map<String, SummonBoneOverride> bones;
        public final SummonDistortionConfig distortion;

        public SummonModelConfig(
                ResourceLocation geo,
                @Nullable ResourceLocation texture,
                @Nullable ResourceLocation emissiveTexture,
                @Nullable ResourceLocation animation,
                String clip,
                float durationSec,
                float scale,
                float yOffset,
                boolean faceKiller) {
            this(geo, texture, emissiveTexture, animation, clip, durationSec, scale, yOffset, faceKiller,
                    new float[]{1.0f, 1.0f, 1.0f}, 0.0f, 2.5f, 1.0f,
                    SummonBloomConfig.DISABLED, Collections.emptyMap(), SummonDistortionConfig.DISABLED);
        }

        public SummonModelConfig(
                ResourceLocation geo,
                @Nullable ResourceLocation texture,
                @Nullable ResourceLocation emissiveTexture,
                @Nullable ResourceLocation animation,
                String clip,
                float durationSec,
                float scale,
                float yOffset,
                boolean faceKiller,
                float[] fresnelColor,
                float fresnelIntensity,
                float fresnelPower,
                float hdrEmissiveScale,
                SummonBloomConfig bloom,
                Map<String, SummonBoneOverride> bones,
                SummonDistortionConfig distortion) {
            this.geo = geo;
            this.texture = texture;
            this.emissiveTexture = emissiveTexture;
            this.animation = animation;
            this.clip = clip;
            this.durationSec = durationSec;
            this.scale = scale;
            this.yOffset = yOffset;
            this.faceKiller = faceKiller;
            this.fresnelColor = fresnelColor != null && fresnelColor.length >= 3
                    ? fresnelColor : new float[]{1.0f, 1.0f, 1.0f};
            this.fresnelIntensity = fresnelIntensity;
            this.fresnelPower = fresnelPower;
            this.hdrEmissiveScale = hdrEmissiveScale;
            this.bloom = bloom != null ? bloom : SummonBloomConfig.DISABLED;
            this.bones = (bones == null || bones.isEmpty())
                    ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(bones));
            this.distortion = distortion != null ? distortion : SummonDistortionConfig.DISABLED;
        }
    }

    public static final class HudBannerConfig {
        public final ResourceLocation texture;
        public final float durationSec;
        public final float yPercent;
        public final int width;
        public final int height;
        @Nullable
        public final float[] colorScale;

        public HudBannerConfig(
                ResourceLocation texture,
                float durationSec,
                float yPercent,
                int width,
                int height,
                @Nullable float[] colorScale) {
            this.texture = texture;
            this.durationSec = durationSec;
            this.yPercent = yPercent;
            this.width = width;
            this.height = height;
            this.colorScale = colorScale;
        }
    }

    public static final class VictimEffectConfig {
        public final boolean enabled;
        public final float consumeDelaySec;
        public final float dissolveDurationSec;
        public final float liftHeight;
        public final float shakeAmplitude;
        public final boolean suppressVanillaCorpse;
        public final float vortexDurationSec;
        public final float vortexRadius;
        public final float vortexSpinSpeed;
        public final float[] vortexColor;
        public final float pillarDelaySec;
        public final float pillarDurationSec;
        public final float pillarRadius;
        public final float pillarHeight;
        public final float[] pillarColor;
        public final float shockwaveRadius;

        public VictimEffectConfig(
                boolean enabled,
                float consumeDelaySec,
                float dissolveDurationSec,
                float liftHeight,
                float shakeAmplitude,
                boolean suppressVanillaCorpse,
                float vortexDurationSec,
                float vortexRadius,
                float vortexSpinSpeed,
                float[] vortexColor,
                float pillarDelaySec,
                float pillarDurationSec,
                float pillarRadius,
                float pillarHeight,
                float[] pillarColor,
                float shockwaveRadius) {
            this.enabled = enabled;
            this.consumeDelaySec = consumeDelaySec;
            this.dissolveDurationSec = dissolveDurationSec;
            this.liftHeight = liftHeight;
            this.shakeAmplitude = shakeAmplitude;
            this.suppressVanillaCorpse = suppressVanillaCorpse;
            this.vortexDurationSec = vortexDurationSec;
            this.vortexRadius = vortexRadius;
            this.vortexSpinSpeed = vortexSpinSpeed;
            this.vortexColor = vortexColor != null && vortexColor.length >= 3
                    ? new float[]{vortexColor[0], vortexColor[1], vortexColor[2]}
                    : new float[]{1.0f, 0.10f, 0.08f};
            this.pillarDelaySec = pillarDelaySec;
            this.pillarDurationSec = pillarDurationSec;
            this.pillarRadius = pillarRadius;
            this.pillarHeight = pillarHeight;
            this.pillarColor = pillarColor != null && pillarColor.length >= 3
                    ? new float[]{pillarColor[0], pillarColor[1], pillarColor[2]}
                    : new float[]{1.0f, 0.14f, 0.10f};
            this.shockwaveRadius = shockwaveRadius;
        }

        public float maxDurationSec() {
            float endConsume = consumeDelaySec + dissolveDurationSec;
            float endPillar = pillarDelaySec + pillarDurationSec;
            return Math.max(vortexDurationSec, Math.max(endConsume, endPillar));
        }
    }

    public static final class VariantOverride {
        public static final VariantOverride EMPTY = new VariantOverride(null, null, null, null, null);

        @Nullable
        public final ResourceLocation texture;
        @Nullable
        public final ResourceLocation emissiveTexture;
        @Nullable
        public final ResourceLocation hudBannerTexture;
        @Nullable
        public final ResourceLocation sound;
        @Nullable
        public final float[] colorScale;

        public VariantOverride(
                @Nullable ResourceLocation texture,
                @Nullable ResourceLocation emissiveTexture,
                @Nullable ResourceLocation hudBannerTexture,
                @Nullable ResourceLocation sound,
                @Nullable float[] colorScale) {
            this.texture = texture;
            this.emissiveTexture = emissiveTexture;
            this.hudBannerTexture = hudBannerTexture;
            this.sound = sound;
            this.colorScale = colorScale;
        }
    }
}
