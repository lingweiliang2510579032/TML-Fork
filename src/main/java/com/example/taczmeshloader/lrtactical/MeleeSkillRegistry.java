package com.example.taczmeshloader.lrtactical;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data-driven registry for melee active skill / combo energy bars parsed from optional
 * {@code tml_melee_skill} blocks inside LRTactical melee index JSONs.
 * Contains zero hardcoded weapon, pack, or item IDs and no client/LRTactical class dependencies.
 */
public final class MeleeSkillRegistry {

    public static final String JSON_KEY = "tml_melee_skill";
    public static final String WHIRLWIND_JSON_KEY = "tml_melee_whirlwind";
    public static final String RUSH_JSON_KEY = "tml_melee_rush";

    public static final class RushHudSpec {
        @Nullable public final ResourceLocation icon;
        public final String readyKey;

        public RushHudSpec(@Nullable ResourceLocation icon, String readyKey) {
            this.icon = icon;
            this.readyKey = (readyKey == null || readyKey.isBlank())
                    ? "taczmeshloader.hud.melee_rush_ready"
                    : readyKey;
        }
    }

    public static final class RushVfxSpec {
        public final int color;
        public final int coreColor;
        public final Map<String, Integer> skinColors;
        public final int durationTicks;

        public RushVfxSpec(int color, int coreColor, Map<String, Integer> skinColors, int durationTicks) {
            this.color = color & 0xFFFFFF;
            this.coreColor = coreColor & 0xFFFFFF;
            this.skinColors = skinColors == null || skinColors.isEmpty()
                    ? java.util.Collections.emptyMap()
                    : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(skinColors));
            this.durationTicks = Math.max(4, Math.min(60, durationTicks));
        }

        public int colorForSkin(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
            if (skinId != null && !skinId.isBlank() && !"base".equals(skinId)) {
                Integer explicit = skinColors.get(skinId);
                if (explicit != null) return explicit;
                Integer addonColor = com.example.taczmeshloader.client.TmlSkinAddonRegistry
                        .findRushVfxColor(weaponId, skinId);
                if (addonColor != null) return addonColor;
            }
            Integer base = skinColors.get("base");
            return base != null ? base : color;
        }
    }

    public static final class RushSpec {
        public final ResourceLocation meleeId;
        public final int cooldownTicks;
        public final int preDelayTicks;
        public final int durationTicks;
        public final int endTicks;
        public final double speed;
        public final double upwardBoost;
        public final double maxDistance;
        public final float damage;
        public final float pvpDamageScale;
        public final float knockback;
        public final double hitWidth;
        public final double hitHeight;
        public final double hitForward;
        public final String animationInput;
        @Nullable public final ResourceLocation sound;
        @Nullable public final RushHudSpec hud;
        public final RushVfxSpec vfx;

        public RushSpec(
                ResourceLocation meleeId,
                int cooldownTicks,
                int preDelayTicks,
                int durationTicks,
                int endTicks,
                double speed,
                double upwardBoost,
                double maxDistance,
                float damage,
                float pvpDamageScale,
                float knockback,
                double hitWidth,
                double hitHeight,
                double hitForward,
                String animationInput,
                @Nullable ResourceLocation sound,
                @Nullable RushHudSpec hud,
                RushVfxSpec vfx
        ) {
            this.meleeId = meleeId;
            this.cooldownTicks = Math.max(10, Math.min(1200, cooldownTicks));
            this.preDelayTicks = Math.max(0, Math.min(20, preDelayTicks));
            this.durationTicks = Math.max(1, Math.min(20, durationTicks));
            this.endTicks = Math.max(0, Math.min(20, endTicks));
            this.speed = clampDouble(speed, 0.2, 4.0, 1.65);
            this.upwardBoost = clampDouble(upwardBoost, 0.0, 0.6, 0.08);
            this.maxDistance = clampDouble(maxDistance, 1.0, 16.0, 9.5);
            this.damage = clampFloat(damage, 0.0f, 500.0f, 32.0f);
            this.pvpDamageScale = clampFloat(pvpDamageScale, 0.0f, 1.0f, 0.25f);
            this.knockback = clampFloat(knockback, 0.0f, 4.0f, 0.7f);
            this.hitWidth = clampDouble(hitWidth, 0.4, 5.0, 2.0);
            this.hitHeight = clampDouble(hitHeight, 0.5, 4.0, 2.0);
            this.hitForward = clampDouble(hitForward, 0.5, 5.0, 2.2);
            this.animationInput = (animationInput == null || animationInput.isBlank()) ? "melee_rush" : animationInput.trim();
            this.sound = sound;
            this.hud = hud;
            this.vfx = vfx != null ? vfx : new RushVfxSpec(0x38D6FF, 0xE8F8FF, null, 12);
        }

        public int totalActiveTicks() {
            return preDelayTicks + durationTicks + endTicks;
        }
    }

    public static final class WhirlwindSpec {
        public final int delayTicks;
        public final int cooldownTicks;
        public final float speed;
        public final int lifeTicks;
        public final float hitRadius;
        public final float damage;
        public final float knockback;
        public final int hitIntervalTicks;
        public final float lifestealRatio;
        public final float maxHealPerHit;
        public final float visualRadius;
        public final float[] color;
        public final float[] coreColor;
        @Nullable public final ResourceLocation sound;
        @Nullable public final ResourceLocation burstTexture;
        @Nullable public final ResourceLocation lightningTexture;

        public WhirlwindSpec(int delayTicks, int cooldownTicks, float speed, int lifeTicks,
                             float hitRadius, float damage, float knockback, int hitIntervalTicks,
                             float lifestealRatio, float maxHealPerHit, float visualRadius,
                             float[] color, float[] coreColor,
                             @Nullable ResourceLocation sound,
                             @Nullable ResourceLocation burstTexture,
                             @Nullable ResourceLocation lightningTexture) {
            this.delayTicks = Math.max(0, Math.min(40, delayTicks));
            this.cooldownTicks = Math.max(4, cooldownTicks);
            this.speed = Math.max(0.15f, Math.min(3.0f, speed));
            this.lifeTicks = Math.max(6, Math.min(120, lifeTicks));
            this.hitRadius = Math.max(0.5f, Math.min(6.0f, hitRadius));
            this.damage = Math.max(0.5f, damage);
            this.knockback = Math.max(0.0f, knockback);
            this.hitIntervalTicks = Math.max(2, Math.min(40, hitIntervalTicks));
            this.lifestealRatio = Math.max(0.0f, Math.min(1.0f, lifestealRatio));
            this.maxHealPerHit = Math.max(0.0f, maxHealPerHit);
            this.visualRadius = Math.max(0.35f, Math.min(4.0f, visualRadius));
            this.color = color;
            this.coreColor = coreColor;
            this.sound = sound;
            this.burstTexture = burstTexture;
            this.lightningTexture = lightningTexture;
        }
    }

    public static final class HudSpec {
        public final ResourceLocation texture;
        public final int texW;
        public final int texH;
        public final String anchor;
        public final float scale;
        public final int offsetX;
        public final int offsetY;
        public final int[] bgRect;
        public final int[] fillRect;
        public final int[] fillOffset;
        public final int[] readyFrameRect;
        public final int[] flashFrameRect;
        public final int[] frameOffset;
        public final int[] promptRect;
        public final int[] promptOffset;

        public HudSpec(ResourceLocation texture, int texW, int texH, String anchor, float scale, int offsetX, int offsetY,
                       int[] bgRect, int[] fillRect, int[] fillOffset,
                       int[] readyFrameRect, int[] flashFrameRect, int[] frameOffset,
                       int[] promptRect, int[] promptOffset) {
            this.texture = texture;
            this.texW = Math.max(1, texW);
            this.texH = Math.max(1, texH);
            this.anchor = (anchor == null || anchor.isEmpty()) ? "center" : anchor.toLowerCase(java.util.Locale.ROOT);
            this.scale = Math.max(0.1f, scale);
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.bgRect = bgRect;
            this.fillRect = fillRect;
            this.fillOffset = fillOffset;
            this.readyFrameRect = readyFrameRect;
            this.flashFrameRect = flashFrameRect;
            this.frameOffset = frameOffset;
            this.promptRect = promptRect;
            this.promptOffset = promptOffset;
        }
    }

    public static final class VfxSpec {
        public final float[] ringColor;
        public final float[] coreColor;
        public final float ringRadius;
        public final int durationTicks;
        public final float impactForwardOffset;
        public final float groundCrackRadius;
        public final int groundCrackCount;
        public final float groundSlashLength;
        public final float groundSlashWidth;
        public final String groundImpactStyle;
        public final int fissureDurationTicks;
        public final boolean forwardWave;
        @Nullable public final ResourceLocation burstTexture;
        @Nullable public final ResourceLocation lightningTexture;

        public VfxSpec(float[] ringColor, float[] coreColor, float ringRadius, int durationTicks,
                       float impactForwardOffset, float groundCrackRadius, int groundCrackCount,
                       float groundSlashLength, float groundSlashWidth, String groundImpactStyle,
                       int fissureDurationTicks, boolean forwardWave,
                       @Nullable ResourceLocation burstTexture, @Nullable ResourceLocation lightningTexture) {
            this.ringColor = ringColor;
            this.coreColor = coreColor;
            this.ringRadius = Math.max(1.0f, ringRadius);
            this.durationTicks = Math.max(4, durationTicks);
            this.impactForwardOffset = Math.max(0.0f, Math.min(6.0f, impactForwardOffset));
            this.groundCrackRadius = Math.max(0.0f, Math.min(8.0f, groundCrackRadius));
            this.groundCrackCount = Math.max(0, Math.min(16, groundCrackCount));
            this.groundSlashLength = Math.max(0.0f, Math.min(8.0f, groundSlashLength));
            this.groundSlashWidth = Math.max(0.05f, Math.min(1.5f, groundSlashWidth));
            this.groundImpactStyle = (groundImpactStyle == null || groundImpactStyle.isEmpty())
                    ? "cleave_crater" : groundImpactStyle.toLowerCase(java.util.Locale.ROOT);
            this.fissureDurationTicks = Math.max(0, Math.min(200, fissureDurationTicks));
            this.forwardWave = forwardWave;
            this.burstTexture = burstTexture;
            this.lightningTexture = lightningTexture;
        }
    }

    public static final class SkillSpec {
        public final float maxEnergy;
        public final int segments;
        public final float passivePerSec;
        public final float decayPerSec;
        public final int decayDelayTicks;
        public final int readyDecayDelayTicks;
        public final float gainOnLeftSwing;
        public final float gainOnHit;
        public final float gainOnKill;
        public final int triggerDelayTicks;
        public final int cooldownTicks;
        public final float aoeRadius;
        public final float aoeDamageMultiplier;
        public final float aoeKnockback;
        public final float aoeHealPerHit;
        public final float aoeMaxHeal;
        @Nullable public final ResourceLocation sound;
        public final String readyHintKey;
        public final String triggerHintKey;
        @Nullable public final HudSpec hud;
        public final VfxSpec vfx;

        public SkillSpec(float maxEnergy, int segments, float passivePerSec,
                         float decayPerSec, int decayDelayTicks, int readyDecayDelayTicks,
                         float gainOnLeftSwing, float gainOnHit, float gainOnKill,
                         int triggerDelayTicks, int cooldownTicks, float aoeRadius,
                         float aoeDamageMultiplier, float aoeKnockback,
                         float aoeHealPerHit, float aoeMaxHeal,
                         @Nullable ResourceLocation sound,
                         String readyHintKey, String triggerHintKey,
                         @Nullable HudSpec hud, VfxSpec vfx) {
            this.maxEnergy = Math.max(1.0f, maxEnergy);
            this.segments = Math.max(1, segments);
            this.passivePerSec = Math.max(0.0f, passivePerSec);
            this.decayPerSec = Math.max(0.0f, decayPerSec);
            this.decayDelayTicks = Math.max(0, Math.min(400, decayDelayTicks));
            this.readyDecayDelayTicks = readyDecayDelayTicks < 0
                    ? this.decayDelayTicks
                    : Math.max(0, Math.min(600, readyDecayDelayTicks));
            this.gainOnLeftSwing = Math.max(0.0f, gainOnLeftSwing);
            this.gainOnHit = Math.max(0.0f, gainOnHit);
            this.gainOnKill = Math.max(0.0f, gainOnKill);
            this.triggerDelayTicks = Math.max(0, Math.min(60, triggerDelayTicks));
            this.cooldownTicks = Math.max(4, cooldownTicks);
            this.aoeRadius = Math.max(1.0f, Math.min(16.0f, aoeRadius));
            this.aoeDamageMultiplier = Math.max(0.5f, aoeDamageMultiplier);
            this.aoeKnockback = Math.max(0.0f, aoeKnockback);
            this.aoeHealPerHit = Math.max(0.0f, aoeHealPerHit);
            this.aoeMaxHeal = Math.max(0.0f, aoeMaxHeal);
            this.sound = sound;
            this.readyHintKey = readyHintKey == null ? "" : readyHintKey;
            this.triggerHintKey = triggerHintKey == null ? "" : triggerHintKey;
            this.hud = hud;
            this.vfx = vfx;
        }
    }

    private static final Map<ResourceLocation, SkillSpec> SPECS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, WhirlwindSpec> WHIRLWINDS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, RushSpec> RUSH_SPECS = new ConcurrentHashMap<>();

    private MeleeSkillRegistry() {}

    public static void clear() {
        SPECS.clear();
        WHIRLWINDS.clear();
        RUSH_SPECS.clear();
    }

    public static void parseAndRegister(@Nullable ResourceLocation id, @Nullable JsonObject root) {
        if (id == null || root == null) return;
        if (root.has(WHIRLWIND_JSON_KEY) && root.get(WHIRLWIND_JSON_KEY).isJsonObject()) {
            JsonObject w = root.getAsJsonObject(WHIRLWIND_JSON_KEY);
            WHIRLWINDS.put(id, new WhirlwindSpec(
                    optInt(w, "delay_ticks", 10),
                    optInt(w, "cooldown_ticks", 26),
                    optFloat(w, "speed", 0.90f),
                    optInt(w, "life_ticks", 36),
                    optFloat(w, "hit_radius", 2.0f),
                    optFloat(w, "damage", 16.0f),
                    optFloat(w, "knockback", 0.55f),
                    optInt(w, "hit_interval_ticks", 6),
                    optFloat(w, "lifesteal_ratio", 0.12f),
                    optFloat(w, "max_heal_per_hit", 2.5f),
                    optFloat(w, "visual_radius", 0.95f),
                    optFloatArr(w, "color", 3, new float[]{0.22f, 0.92f, 1.0f}),
                    optFloatArr(w, "core_color", 3, new float[]{0.85f, 0.98f, 1.0f}),
                    optResource(w, "sound"),
                    normalizeTexture(optResource(w, "burst_texture")),
                    normalizeTexture(optResource(w, "lightning_texture"))
            ));
        } else {
            WHIRLWINDS.remove(id);
        }
        if (root.has(RUSH_JSON_KEY) && root.get(RUSH_JSON_KEY).isJsonObject()) {
            try {
                RUSH_SPECS.put(id, parseRushSpec(id, root.getAsJsonObject(RUSH_JSON_KEY)));
            } catch (Throwable ignored) {
                RUSH_SPECS.remove(id);
            }
        } else {
            RUSH_SPECS.remove(id);
        }
        if (!root.has(JSON_KEY) || !root.get(JSON_KEY).isJsonObject()) {
            SPECS.remove(id);
            return;
        }
        JsonObject obj = root.getAsJsonObject(JSON_KEY);
        float maxEnergy = optFloat(obj, "max_energy", 100f);
        int segments = optInt(obj, "segments", 3);
        float passivePerSec = optFloat(obj, "passive_per_sec", 0f);
        float decayPerSec = optFloat(obj, "decay_per_sec", 0f);
        int decayDelayTicks = optInt(obj, "decay_delay_ticks", 24);
        int readyDecayDelayTicks = optInt(obj, "ready_decay_delay_ticks", -1);
        float gainOnLeftSwing = optFloat(obj, "gain_on_left_swing", 0f);
        float gainOnHit = optFloat(obj, "gain_on_hit", 15f);
        float gainOnKill = optFloat(obj, "gain_on_kill", 25f);
        int triggerDelayTicks = optInt(obj, "trigger_delay_ticks", 10);
        int cooldownTicks = optInt(obj, "cooldown_ticks", 28);
        float aoeRadius = optFloat(obj, "aoe_radius", 6.0f);
        float aoeDamageMultiplier = optFloat(obj, "aoe_damage_multiplier", 3.0f);
        float aoeKnockback = optFloat(obj, "aoe_knockback", 1.5f);
        float aoeHealPerHit = optFloat(obj, "aoe_heal_per_hit", 0f);
        float aoeMaxHeal = optFloat(obj, "aoe_max_heal", 0f);
        ResourceLocation sound = optResource(obj, "sound");
        String readyHintKey = optString(obj, "ready_hint_key", "");
        String triggerHintKey = optString(obj, "trigger_hint_key", "");

        HudSpec hud = null;
        if (obj.has("hud") && obj.get("hud").isJsonObject()) {
            JsonObject h = obj.getAsJsonObject("hud");
            ResourceLocation tex = normalizeTexture(optResource(h, "texture"));
            if (tex != null) {
                hud = new HudSpec(
                        tex,
                        optInt(h, "tex_w", 256),
                        optInt(h, "tex_h", 256),
                        optString(h, "anchor", "center"),
                        optFloat(h, "scale", 0.55f),
                        optInt(h, "offset_x", 0),
                        optInt(h, "offset_y", 38),
                        optIntArr(h, "bg_rect", 4, new int[]{0, 0, 0, 0}),
                        optIntArr(h, "fill_rect", 4, new int[]{0, 0, 0, 0}),
                        optIntArr(h, "fill_offset", 2, new int[]{0, 0}),
                        optIntArr(h, "ready_frame_rect", 4, new int[]{0, 0, 0, 0}),
                        optIntArr(h, "flash_frame_rect", 4, new int[]{0, 0, 0, 0}),
                        optIntArr(h, "frame_offset", 2, new int[]{0, 0}),
                        optIntArr(h, "prompt_rect", 4, new int[]{0, 0, 0, 0}),
                        optIntArr(h, "prompt_offset", 2, new int[]{0, 0})
                );
            }
        }

        VfxSpec vfx;
        if (obj.has("vfx") && obj.get("vfx").isJsonObject()) {
            JsonObject v = obj.getAsJsonObject("vfx");
            vfx = new VfxSpec(
                    optFloatArr(v, "ring_color", 3, new float[]{0.22f, 0.90f, 1.0f}),
                    optFloatArr(v, "core_color", 3, new float[]{1.0f, 0.88f, 0.42f}),
                    optFloat(v, "ring_radius", aoeRadius),
                    optInt(v, "duration_ticks", 16),
                    optFloat(v, "impact_forward_offset", 2.2f),
                    optFloat(v, "ground_crack_radius", 2.4f),
                    optInt(v, "ground_crack_count", 8),
                    optFloat(v, "ground_slash_length", 3.8f),
                    optFloat(v, "ground_slash_width", 0.48f),
                    optString(v, "ground_impact_style", "cleave_crater"),
                    optInt(v, "fissure_duration_ticks", 48),
                    optBool(v, "forward_wave", true),
                    normalizeTexture(optResource(v, "burst_texture")),
                    normalizeTexture(optResource(v, "lightning_texture"))
            );
        } else {
            vfx = new VfxSpec(
                    new float[]{0.22f, 0.90f, 1.0f},
                    new float[]{1.0f, 0.88f, 0.42f},
                    aoeRadius, 16, 2.2f, 2.4f, 8, 3.8f, 0.48f, "cleave_crater",
                    48, true, null, null
            );
        }

        SPECS.put(id, new SkillSpec(
                maxEnergy, segments, passivePerSec, decayPerSec, decayDelayTicks, readyDecayDelayTicks,
                gainOnLeftSwing, gainOnHit, gainOnKill,
                triggerDelayTicks, cooldownTicks, aoeRadius, aoeDamageMultiplier, aoeKnockback,
                aoeHealPerHit, aoeMaxHeal, sound, readyHintKey, triggerHintKey, hud, vfx
        ));
    }

    @Nullable
    public static SkillSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : SPECS.get(id);
    }

    @Nullable
    public static WhirlwindSpec getWhirlwind(@Nullable ResourceLocation id) {
        return id == null ? null : WHIRLWINDS.get(id);
    }

    @Nullable
    public static RushSpec getRush(@Nullable ResourceLocation id) {
        return id == null ? null : RUSH_SPECS.get(id);
    }

    private static RushSpec parseRushSpec(ResourceLocation id, JsonObject r) {
        RushHudSpec hud = null;
        if (r.has("hud") && r.get("hud").isJsonObject()) {
            JsonObject h = r.getAsJsonObject("hud");
            hud = new RushHudSpec(
                    normalizeTexture(optResource(h, "icon")),
                    optString(h, "ready_key", "taczmeshloader.hud.melee_rush_ready")
            );
        }
        int vfxColor = 0x38D6FF;
        int vfxCoreColor = 0xE8F8FF;
        int vfxDuration = 12;
        Map<String, Integer> skinColors = new java.util.LinkedHashMap<>();
        if (r.has("vfx") && r.get("vfx").isJsonObject()) {
            JsonObject v = r.getAsJsonObject("vfx");
            Integer parsedMain = com.example.taczmeshloader.client.TmlSkinAddonRegistry.parseColorRgb(v.get("color"));
            if (parsedMain != null) vfxColor = parsedMain;
            Integer parsedCore = com.example.taczmeshloader.client.TmlSkinAddonRegistry.parseColorRgb(v.get("core_color"));
            if (parsedCore != null) vfxCoreColor = parsedCore;
            vfxDuration = optInt(v, "duration_ticks", 12);
            if (v.has("skin_colors") && v.get("skin_colors").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : v.getAsJsonObject("skin_colors").entrySet()) {
                    Integer sc = com.example.taczmeshloader.client.TmlSkinAddonRegistry.parseColorRgb(e.getValue());
                    if (sc != null && e.getKey() != null && !e.getKey().isBlank()) {
                        skinColors.put(e.getKey(), sc);
                    }
                }
            }
        }
        RushVfxSpec vfx = new RushVfxSpec(vfxColor, vfxCoreColor, skinColors, vfxDuration);
        return new RushSpec(
                id,
                optInt(r, "cooldown_ticks", 100),
                optInt(r, "pre_delay_ticks", 0),
                optInt(r, "duration_ticks", 6),
                optInt(r, "end_ticks", 5),
                optDouble(r, "speed", 1.65),
                optDouble(r, "upward_boost", 0.08),
                optDouble(r, "max_distance", 9.5),
                optFloat(r, "damage", 32.0f),
                optFloat(r, "pvp_damage_scale", 0.25f),
                optFloat(r, "knockback", 0.7f),
                optDouble(r, "hit_width", 2.0),
                optDouble(r, "hit_height", 2.0),
                optDouble(r, "hit_forward", 2.2),
                optString(r, "animation_input", "melee_rush"),
                optResource(r, "sound"),
                hud,
                vfx
        );
    }

    private static double optDouble(JsonObject obj, String key, double def) {
        if (!obj.has(key)) return def;
        JsonElement e = obj.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsDouble() : def;
    }

    private static double clampDouble(double val, double min, double max, double fallback) {
        if (!Double.isFinite(val)) return fallback;
        return Math.max(min, Math.min(max, val));
    }

    private static float clampFloat(float val, float min, float max, float fallback) {
        if (!Float.isFinite(val)) return fallback;
        return Math.max(min, Math.min(max, val));
    }

    @Nullable
    private static ResourceLocation normalizeTexture(@Nullable ResourceLocation rl) {
        if (rl == null) return null;
        String p = rl.getPath();
        if (!p.startsWith("textures/")) p = "textures/" + p;
        if (!p.endsWith(".png")) p += ".png";
        return ResourceLocation.fromNamespaceAndPath(rl.getNamespace(), p);
    }

    private static float optFloat(JsonObject obj, String key, float def) {
        if (!obj.has(key)) return def;
        JsonElement e = obj.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsFloat() : def;
    }

    private static int optInt(JsonObject obj, String key, int def) {
        if (!obj.has(key)) return def;
        JsonElement e = obj.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) ? e.getAsInt() : def;
    }

    private static boolean optBool(JsonObject obj, String key, boolean def) {
        if (!obj.has(key)) return def;
        JsonElement e = obj.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) ? e.getAsBoolean() : def;
    }

    private static String optString(JsonObject obj, String key, String def) {
        if (!obj.has(key)) return def;
        JsonElement e = obj.get(key);
        return (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) ? e.getAsString().trim() : def;
    }

    @Nullable
    private static ResourceLocation optResource(JsonObject obj, String key) {
        String raw = optString(obj, key, "");
        return raw.isEmpty() ? null : ResourceLocation.tryParse(raw);
    }

    private static int[] optIntArr(JsonObject obj, String key, int len, int[] def) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return def;
        JsonArray arr = obj.getAsJsonArray(key);
        if (arr.size() < len) return def;
        int[] out = new int[len];
        for (int i = 0; i < len; i++) {
            out[i] = arr.get(i).isJsonPrimitive() ? arr.get(i).getAsInt() : def[i];
        }
        return out;
    }

    private static float[] optFloatArr(JsonObject obj, String key, int len, float[] def) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return def;
        JsonArray arr = obj.getAsJsonArray(key);
        if (arr.size() < len) return def;
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            out[i] = arr.get(i).isJsonPrimitive() ? arr.get(i).getAsFloat() : def[i];
        }
        return out;
    }
}
