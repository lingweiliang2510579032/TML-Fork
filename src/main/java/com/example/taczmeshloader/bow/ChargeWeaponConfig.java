package com.example.taczmeshloader.bow;

import com.example.taczmeshloader.util.TmlItemData;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Data-driven configuration for charge-draw multi-ammo weapons (e.g., compound bows).
 * Parsed lazily from {@code GunData.getScriptParam().get("tml_charge_weapon")} (raw Gson-parsed
 * {@link Map}, avoiding LuaJ's {@code LuaUserdata} wrapping of nested JSON objects).
 * Zero weapon, skin, or ammo identifiers are hardcoded in TML.
 */
public final class ChargeWeaponConfig {

    public static final String ROOT_KEY = "tml_charge_weapon";
    private static final Logger LOGGER = LogUtils.getLogger();

    public enum EffectType {
        NORMAL,
        PENETRATE,
        EXPLOSION,
        BURN,
        ICE,
        VENOM;

        public static EffectType parse(String raw) {
            if (raw == null || raw.isEmpty()) return NORMAL;
            return switch (raw.toLowerCase(Locale.ROOT).trim()) {
                case "penetrate", "runthrough", "pierce" -> PENETRATE;
                case "explosion", "explode", "boom" -> EXPLOSION;
                case "burn", "flame", "fire" -> BURN;
                case "ice", "freeze", "frost" -> ICE;
                case "venom", "poison", "acid" -> VENOM;
                default -> NORMAL;
            };
        }

        public static EffectType fromOrdinal(int ord) {
            EffectType[] vals = values();
            return (ord >= 0 && ord < vals.length) ? vals[ord] : NORMAL;
        }
    }

    public static final class EffectSpec {
        public final EffectType type;
        public final float radius;
        public final float freezeRadius;
        public final int delayTicks;
        public final int durationTicks;
        public final int tickInterval;
        public final float aoeDamage;
        public final float tickDamage;
        public final float burstDamage;
        public final float knockback;
        public final int fireSeconds;
        public final int slowAmplifier;
        public final int freezeTicks;
        public final int poisonTicks;
        public final int poisonAmplifier;
        public final float bonusPierceDamage;

        public EffectSpec(EffectType type, float radius, float freezeRadius, int delayTicks, int durationTicks,
                          int tickInterval, float aoeDamage, float tickDamage, float burstDamage, float knockback,
                          int fireSeconds, int slowAmplifier, int freezeTicks, int poisonTicks, int poisonAmplifier,
                          float bonusPierceDamage) {
            this.type = type;
            this.radius = radius;
            this.freezeRadius = freezeRadius;
            this.delayTicks = delayTicks;
            this.durationTicks = durationTicks;
            this.tickInterval = Math.max(1, tickInterval);
            this.aoeDamage = aoeDamage;
            this.tickDamage = tickDamage;
            this.burstDamage = burstDamage;
            this.knockback = knockback;
            this.fireSeconds = fireSeconds;
            this.slowAmplifier = slowAmplifier;
            this.freezeTicks = freezeTicks;
            this.poisonTicks = poisonTicks;
            this.poisonAmplifier = poisonAmplifier;
            this.bonusPierceDamage = bonusPierceDamage;
        }
    }

    public static final class AmmoSpec {
        public final ResourceLocation id;
        public final String nameKey;
        public final int hudColor;
        public final String arrowVariant;
        public final float damageScale;
        public final float speedScale;
        public final float gravityScale;
        public final int pierce;
        public final float armorIgnore;
        public final int tracerColor;
        @Nullable public final ResourceLocation shootSound;
        @Nullable public final ResourceLocation impactSound;
        public final String trailParticle;
        public final EffectSpec effect;
        public final boolean recoverable;
        public final int maxRecoverCount;
        public final int maxRecoverPerShot;
        public final int recoverLifetimeTicks;
        public final boolean recoverFromEntities;
        public final boolean enableTracer;

        public AmmoSpec(ResourceLocation id, String nameKey, int hudColor, String arrowVariant,
                        float damageScale, float speedScale, float gravityScale, int pierce, float armorIgnore,
                        int tracerColor, @Nullable ResourceLocation shootSound, @Nullable ResourceLocation impactSound,
                        String trailParticle, EffectSpec effect,
                        boolean recoverable, int maxRecoverCount, int maxRecoverPerShot,
                        int recoverLifetimeTicks, boolean recoverFromEntities, boolean enableTracer) {
            this.id = id;
            this.nameKey = nameKey;
            this.hudColor = hudColor;
            this.arrowVariant = arrowVariant;
            this.damageScale = damageScale;
            this.speedScale = speedScale;
            this.gravityScale = gravityScale;
            this.pierce = Math.max(1, pierce);
            this.armorIgnore = Math.max(0f, Math.min(1f, armorIgnore));
            this.tracerColor = tracerColor;
            this.shootSound = shootSound;
            this.impactSound = impactSound;
            this.trailParticle = trailParticle;
            this.effect = effect;
            this.recoverable = recoverable;
            this.maxRecoverCount = Math.max(0, maxRecoverCount);
            this.maxRecoverPerShot = Math.max(1, maxRecoverPerShot);
            this.recoverLifetimeTicks = Math.max(40, recoverLifetimeTicks);
            this.recoverFromEntities = recoverFromEntities;
            this.enableTracer = enableTracer;
        }
    }

    public static final class SkinSpec {
        public final String id;
        public final float chargeTimeSec;
        public final float cooldownSec;
        public final int shotCount;
        public final float spreadDeg;
        public final boolean horizontalFan;
        public final boolean consumePerArrow;
        public final float damageScale;
        @Nullable public final ResourceLocation equipSoundOverride;
        @Nullable public final ResourceLocation shootSoundOverride;
        @Nullable public final ResourceLocation chargeSoundOverride;
        @Nullable public final ResourceLocation reloadSoundOverride;

        public SkinSpec(String id, float chargeTimeSec, float cooldownSec, int shotCount, float spreadDeg,
                        boolean horizontalFan, boolean consumePerArrow, float damageScale,
                        @Nullable ResourceLocation equipSoundOverride, @Nullable ResourceLocation shootSoundOverride,
                        @Nullable ResourceLocation chargeSoundOverride, @Nullable ResourceLocation reloadSoundOverride) {
            this.id = id;
            this.chargeTimeSec = Math.max(0.05f, chargeTimeSec);
            this.cooldownSec = Math.max(0.05f, cooldownSec);
            this.shotCount = Math.max(1, Math.min(9, shotCount));
            this.spreadDeg = Math.max(0f, spreadDeg);
            this.horizontalFan = horizontalFan;
            this.consumePerArrow = consumePerArrow;
            this.damageScale = Math.max(0.05f, damageScale);
            this.equipSoundOverride = equipSoundOverride;
            this.shootSoundOverride = shootSoundOverride;
            this.chargeSoundOverride = chargeSoundOverride;
            this.reloadSoundOverride = reloadSoundOverride;
        }
    }

    public final String skinNbtKey;
    public final String ammoNbtKey;
    public final float chargeTimeSec;
    public final float minChargeRatio;
    public final float cooldownSec;
    public final float switchCooldownSec;
    public final float damageMin;
    public final float damageMax;
    public final float headshotMultiplier;
    public final float speedMin;
    public final float speedMax;
    public final float gravityMin;
    public final float gravityMax;
    public final float spreadMin;
    public final float spreadMax;
    public final float chargeCurveMidX;
    public final float chargeCurveMidY;
    public final String hudChargeStyle;
    public final int hudArcColor;
    public final boolean hudCrosshairBars;
    @Nullable public final ResourceLocation soundCharge;
    @Nullable public final ResourceLocation soundChargeAim;
    @Nullable public final ResourceLocation soundFullCharge;
    @Nullable public final ResourceLocation soundSwitchAmmo;
    @Nullable public final ResourceLocation soundReload;
    @Nullable public final ResourceLocation soundEquip;
    public final SkinSpec defaultSkin;
    public final Map<String, SkinSpec> skins;
    public final List<AmmoSpec> ammoTypes;
    public final Map<ResourceLocation, AmmoSpec> ammoById;

    private static final Object CACHE_LOCK = new Object();
    private static final Map<GunData, ChargeWeaponConfig> PARSE_CACHE = new WeakHashMap<>();
    private static final ChargeWeaponConfig ABSENT_SENTINEL = new ChargeWeaponConfig();
    @Nullable private static Map<ResourceLocation, Integer> AMMO_MAX_RECOVER_CACHE = null;

    private ChargeWeaponConfig() {
        this.skinNbtKey = "MeshSkin";
        this.ammoNbtKey = "TmlActiveAmmo";
        this.chargeTimeSec = 0.7f;
        this.minChargeRatio = 0.12f;
        this.cooldownSec = 0.30f;
        this.switchCooldownSec = 0.38f;
        this.damageMin = 7f;
        this.damageMax = 34f;
        this.headshotMultiplier = 2.2f;
        this.speedMin = 1.1f;
        this.speedMax = 4.5f;
        this.gravityMin = 0.060f;
        this.gravityMax = 0.013f;
        this.spreadMin = 1.5f;
        this.spreadMax = 0.06f;
        this.chargeCurveMidX = -1f;
        this.chargeCurveMidY = -1f;
        this.hudChargeStyle = "bar";
        this.hudArcColor = 0x30FCE2;
        this.hudCrosshairBars = false;
        this.soundCharge = null;
        this.soundChargeAim = null;
        this.soundFullCharge = null;
        this.soundSwitchAmmo = null;
        this.soundReload = null;
        this.soundEquip = null;
        this.defaultSkin = new SkinSpec("base", 0.7f, 0.30f, 1, 0f, true, true, 1f, null, null, null, null);
        this.skins = Map.of();
        this.ammoTypes = List.of();
        this.ammoById = Map.of();
    }

    private ChargeWeaponConfig(Map<?, ?> root) {
        this.skinNbtKey = optString(root, "skin_nbt_key", "MeshSkin");
        this.ammoNbtKey = optString(root, "ammo_nbt_key", "TmlActiveAmmo");
        this.chargeTimeSec = Math.max(0.05f, optFloat(root, "charge_time_sec", 0.70f));
        this.minChargeRatio = Math.max(0.01f, Math.min(1.0f, optFloat(root, "min_charge_ratio", 0.12f)));
        this.cooldownSec = Math.max(0.05f, optFloat(root, "cooldown_sec", 0.30f));
        this.switchCooldownSec = Math.max(0.05f, optFloat(root, "switch_cooldown_sec", 0.38f));

        Map<?, ?> dmg = optMap(root, "damage_curve");
        this.damageMin = optFloat(dmg, "min", 7.0f);
        this.damageMax = optFloat(dmg, "max", 34.0f);
        this.headshotMultiplier = optFloat(dmg, "headshot_multiplier", 2.2f);

        Map<?, ?> spd = optMap(root, "speed_curve");
        this.speedMin = optFloat(spd, "min", 1.1f);
        this.speedMax = optFloat(spd, "max", 4.5f);

        Map<?, ?> grav = optMap(root, "gravity_curve");
        this.gravityMin = optFloat(grav, "min", 0.060f);
        this.gravityMax = optFloat(grav, "max", 0.013f);

        Map<?, ?> spr = optMap(root, "spread_curve");
        this.spreadMin = optFloat(spr, "min", 1.5f);
        this.spreadMax = optFloat(spr, "max", 0.06f);

        this.chargeCurveMidX = optFloat(root, "charge_curve_mid_x", -1f);
        this.chargeCurveMidY = optFloat(root, "charge_curve_mid_y", -1f);
        this.hudChargeStyle = optString(root, "hud_charge_style", "bar").toLowerCase(Locale.ROOT).trim();
        this.hudArcColor = parseColor(optString(root, "hud_arc_color", "#30FCE2"), 0x30FCE2);
        this.hudCrosshairBars = optBool(root, "hud_crosshair_bars", false);

        Map<?, ?> snd = optMap(root, "sounds");
        this.soundCharge = parseRl(optString(snd, "charge", ""));
        this.soundChargeAim = parseRl(optString(snd, "charge_aim", ""));
        this.soundFullCharge = parseRl(optString(snd, "full_charge", ""));
        this.soundSwitchAmmo = parseRl(optString(snd, "switch_ammo", ""));
        this.soundReload = parseRl(optString(snd, "reload", ""));
        this.soundEquip = parseRl(optString(snd, "equip", ""));

        this.defaultSkin = new SkinSpec("base", chargeTimeSec, cooldownSec, 1, 0f, true, true, 1.0f,
                null, null, null, null);

        Map<String, SkinSpec> skinMap = new LinkedHashMap<>();
        Map<?, ?> skinsTbl = optMap(root, "skins");
        if (skinsTbl != null) {
            for (Map.Entry<?, ?> e : skinsTbl.entrySet()) {
                if (!(e.getKey() instanceof String sid) || !(e.getValue() instanceof Map<?, ?> st)) continue;
                Map<?, ?> so = optMap(st, "sound_override");
                String fanMode = optString(st, "fan_mode", "horizontal");
                skinMap.put(sid, new SkinSpec(
                        sid,
                        optFloat(st, "charge_time_sec", this.chargeTimeSec),
                        optFloat(st, "cooldown_sec", this.cooldownSec),
                        optInt(st, "shot_count", 1),
                        optFloat(st, "spread_deg", 0f),
                        !"cone".equalsIgnoreCase(fanMode),
                        optBool(st, "consume_per_arrow", true),
                        optFloat(st, "damage_scale", 1.0f),
                        parseRl(optString(so, "equip", "")),
                        parseRl(optString(so, "shoot", "")),
                        parseRl(optString(so, "charge", "")),
                        parseRl(optString(so, "reload", ""))
                ));
            }
        }
        this.skins = Collections.unmodifiableMap(skinMap);

        List<AmmoSpec> ammos = new ArrayList<>();
        Map<ResourceLocation, AmmoSpec> byId = new LinkedHashMap<>();
        List<?> ammoList = optList(root, "ammo_types");
        if (ammoList != null) {
            for (Object entry : ammoList) {
                if (!(entry instanceof Map<?, ?> at)) continue;
                ResourceLocation id = parseRl(optString(at, "id", ""));
                if (id == null) continue;
                Map<?, ?> eff = optMap(at, "effect");
                EffectSpec effectSpec = new EffectSpec(
                        EffectType.parse(optString(eff, "type", "normal")),
                        optFloat(eff, "radius", 3.8f),
                        optFloat(eff, "freeze_radius", 2.0f),
                        optInt(eff, "delay_ticks", 8),
                        optInt(eff, "duration_ticks", 100),
                        optInt(eff, "tick_interval", 10),
                        optFloat(eff, "aoe_damage", 20.0f),
                        optFloat(eff, "tick_damage", 3.0f),
                        optFloat(eff, "burst_damage", 6.0f),
                        optFloat(eff, "knockback", 0.7f),
                        optInt(eff, "fire_seconds", 5),
                        optInt(eff, "slow_amplifier", 3),
                        optInt(eff, "freeze_ticks", 180),
                        optInt(eff, "poison_ticks", 100),
                        optInt(eff, "poison_amplifier", 1),
                        optFloat(eff, "bonus_pierce_damage", 0.15f)
                );
                int hudCol = parseColor(optString(at, "hud_color", "#E8ECF2"), 0xE8ECF2);
                int tracerCol = parseColor(optString(at, "tracer_color", "#E8ECF2"), hudCol);
                AmmoSpec spec = new AmmoSpec(
                        id,
                        optString(at, "name_key", id.toString()),
                        hudCol,
                        optString(at, "arrow_variant", "normal"),
                        optFloat(at, "damage_scale", 1.0f),
                        optFloat(at, "speed_scale", 1.0f),
                        optFloat(at, "gravity_scale", 1.0f),
                        optInt(at, "pierce", 1),
                        optFloat(at, "armor_ignore", 0.15f),
                        tracerCol,
                        parseRl(optString(at, "shoot_sound", "")),
                        parseRl(optString(at, "impact_sound", "")),
                        optString(at, "trail_particle", "minecraft:crit"),
                        effectSpec,
                        optBool(at, "recoverable", false),
                        optInt(at, "max_recover_count", 0),
                        optInt(at, "max_recover_per_shot", 1),
                        optInt(at, "recover_lifetime_ticks", 1200),
                        optBool(at, "recover_from_entities", true),
                        optBool(at, "enable_tracer", false)
                );
                ammos.add(spec);
                byId.put(id, spec);
            }
        }
        this.ammoTypes = Collections.unmodifiableList(ammos);
        this.ammoById = Collections.unmodifiableMap(byId);
    }

    @Nullable
    public static ChargeWeaponConfig of(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return null;
        ResourceLocation gunId = gun.getGunId(stack);
        if (gunId == null) return null;
        return ofGunId(gunId);
    }

    @Nullable
    public static ChargeWeaponConfig ofGunId(@Nullable ResourceLocation gunId) {
        if (gunId == null) return null;
        CommonGunIndex index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        if (index == null) return null;
        GunData gunData = index.getGunData();
        if (gunData == null) return null;
        synchronized (CACHE_LOCK) {
            ChargeWeaponConfig cached = PARSE_CACHE.get(gunData);
            if (cached != null) {
                return cached == ABSENT_SENTINEL ? null : cached;
            }
        }
        Map<String, Object> rawParam = gunData.getScriptParam();
        Object sectionObj = (rawParam != null) ? rawParam.get(ROOT_KEY) : null;
        ChargeWeaponConfig parsed = (sectionObj instanceof Map<?, ?> sectionMap)
                ? new ChargeWeaponConfig(sectionMap)
                : ABSENT_SENTINEL;
        if (parsed != ABSENT_SENTINEL && parsed.ammoTypes.isEmpty()) {
            parsed = ABSENT_SENTINEL;
        }
        synchronized (CACHE_LOCK) {
            PARSE_CACHE.put(gunData, parsed);
        }
        if (parsed != ABSENT_SENTINEL) {
            LOGGER.info("[TML ChargeWeapon] Loaded config for {}: {} ammo types, {} skins (charge={}s, cooldown={}s)",
                    gunId, parsed.ammoTypes.size(), parsed.skins.size(), parsed.chargeTimeSec, parsed.cooldownSec);
        }
        return parsed == ABSENT_SENTINEL ? null : parsed;
    }

    public static void clearCache() {
        synchronized (CACHE_LOCK) {
            PARSE_CACHE.clear();
            AMMO_MAX_RECOVER_CACHE = null;
        }
    }

    /**
     * Looks up the configured {@code max_recover_count} for any recoverable charge-weapon ammo ID
     * across loaded gun indexes (purely data-driven; returns {@code 0} for non-recoverable ammo).
     */
    public static int lookupMaxRecoverCount(@Nullable ResourceLocation ammoId) {
        if (ammoId == null) return 0;
        synchronized (CACHE_LOCK) {
            if (AMMO_MAX_RECOVER_CACHE == null) {
                Map<ResourceLocation, Integer> map = new LinkedHashMap<>();
                try {
                    var entries = TimelessAPI.getAllCommonGunIndex();
                    if (entries.isEmpty()) return 0;
                    for (Map.Entry<ResourceLocation, CommonGunIndex> entry : entries) {
                        ChargeWeaponConfig cfg = ofGunId(entry.getKey());
                        if (cfg == null) continue;
                        for (AmmoSpec spec : cfg.ammoTypes) {
                            if (spec.recoverable && spec.maxRecoverCount > 0) {
                                map.merge(spec.id, spec.maxRecoverCount, Math::max);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    return 0;
                }
                AMMO_MAX_RECOVER_CACHE = map;
            }
            return AMMO_MAX_RECOVER_CACHE.getOrDefault(ammoId, 0);
        }
    }

    public String activeSkinId(ItemStack stack) {
        CompoundTag tag = TmlItemData.getTag(stack);
        if (tag != null && tag.contains(skinNbtKey)) {
            String s = tag.getString(skinNbtKey);
            if (s != null && !s.isEmpty()) return s;
        }
        return "base";
    }

    public SkinSpec resolveSkin(ItemStack stack) {
        String id = activeSkinId(stack);
        SkinSpec spec = skins.get(id);
        return spec != null ? spec : defaultSkin;
    }

    public AmmoSpec resolveActiveAmmo(ItemStack stack) {
        CompoundTag tag = TmlItemData.getTag(stack);
        if (tag != null && tag.contains(ammoNbtKey)) {
            ResourceLocation saved = parseRl(tag.getString(ammoNbtKey));
            if (saved != null) {
                AmmoSpec found = ammoById.get(saved);
                if (found != null) return found;
            }
        }
        return ammoTypes.get(0);
    }

    public void writeActiveAmmo(ItemStack stack, ResourceLocation ammoId) {
        if (stack == null || stack.isEmpty() || ammoId == null) return;
        TmlItemData.updateTag(stack, tag -> tag.putString(ammoNbtKey, ammoId.toString()));
    }

    public float lerp(float min, float max, float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return min + (max - min) * c;
    }

    /**
     * Evaluates the configured charge power curve for raw charge ratio {@code t in [0, 1]}.
     * Uses the optional piecewise mid-point {@code (charge_curve_mid_x, charge_curve_mid_y)} when
     * configured, otherwise falls back to {@link #bowPowerCurve}.
     */
    public float evaluateChargeCurve(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        if (chargeCurveMidX > 0.01f && chargeCurveMidX < 0.99f
                && chargeCurveMidY >= 0f && chargeCurveMidY <= 1f) {
            if (c <= chargeCurveMidX) {
                return (c / chargeCurveMidX) * chargeCurveMidY;
            }
            return chargeCurveMidY + ((c - chargeCurveMidX) / (1.0f - chargeCurveMidX)) * (1.0f - chargeCurveMidY);
        }
        return bowPowerCurve(c);
    }

    /** Vanilla Minecraft Bow power curve: {@code (t^2 + 2t) / 3}, clamped to {@code [0, 1]}. */
    public static float bowPowerCurve(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return (c * c + c * 2.0f) / 3.0f;
    }

    @Nullable
    private static Map<?, ?> optMap(@Nullable Map<?, ?> m, String key) {
        if (m == null) return null;
        Object v = m.get(key);
        return (v instanceof Map<?, ?> sub) ? sub : null;
    }

    @Nullable
    private static List<?> optList(@Nullable Map<?, ?> m, String key) {
        if (m == null) return null;
        Object v = m.get(key);
        return (v instanceof List<?> list) ? list : null;
    }

    private static String optString(@Nullable Map<?, ?> m, String key, String def) {
        if (m == null) return def;
        Object v = m.get(key);
        return (v instanceof String s) ? s : def;
    }

    private static float optFloat(@Nullable Map<?, ?> m, String key, float def) {
        if (m == null) return def;
        Object v = m.get(key);
        if (v instanceof Number n) {
            float f = n.floatValue();
            return Float.isFinite(f) ? f : def;
        }
        return def;
    }

    private static int optInt(@Nullable Map<?, ?> m, String key, int def) {
        if (m == null) return def;
        Object v = m.get(key);
        return (v instanceof Number n) ? n.intValue() : def;
    }

    private static boolean optBool(@Nullable Map<?, ?> m, String key, boolean def) {
        if (m == null) return def;
        Object v = m.get(key);
        return (v instanceof Boolean b) ? b : def;
    }

    @Nullable
    public static ResourceLocation parseRl(@Nullable String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        return ResourceLocation.tryParse(trimmed);
    }

    private static int parseColor(@Nullable String raw, int fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1);
        else if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        try {
            return Integer.parseInt(s, 16) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
