package com.example.taczmeshloader.charm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local client preset store ({@code config/taczmeshloader/charm_presets.json}) remembering
 * customized mount transforms per {@code (weaponId, skinId, mountType)} so equipping another
 * charm or doll on the same weapon can immediately reuse the player's tuned mount pose.
 */
@OnlyIn(Dist.CLIENT)
public final class CharmPresetStore {

    private static final int CURRENT_FORMAT_VERSION = 2;
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, CharmTransform> PRESETS = new ConcurrentHashMap<>();
    private static volatile boolean loaded = false;
    private static final Object IO_LOCK = new Object();

    private CharmPresetStore() {}

    @Nullable
    public static CharmTransform getPreset(
            @Nullable ResourceLocation weaponId,
            @Nullable String skinId,
            @Nullable String mountType
    ) {
        if (weaponId == null) return null;
        ensureLoaded();
        String normMount = normalizeMount(mountType);
        String normSkin = normalizeSkin(skinId);
        if (!normSkin.isEmpty()) {
            CharmTransform exact = PRESETS.get(buildKey(weaponId, normSkin, normMount));
            if (exact != null) return exact;
        }
        return PRESETS.get(buildKey(weaponId, "", normMount));
    }

    public static void savePreset(
            @Nullable ResourceLocation weaponId,
            @Nullable String skinId,
            @Nullable String mountType,
            @Nullable CharmTransform transform
    ) {
        if (weaponId == null || transform == null) return;
        ensureLoaded();
        CharmTransform clean = transform.sanitize();
        String normMount = normalizeMount(mountType);
        String normSkin = normalizeSkin(skinId);
        PRESETS.put(buildKey(weaponId, normSkin, normMount), clean);
        if (!normSkin.isEmpty()) {
            PRESETS.putIfAbsent(buildKey(weaponId, "", normMount), clean);
        }
        flushToDisk();
    }

    public static void clearPreset(
            @Nullable ResourceLocation weaponId,
            @Nullable String skinId,
            @Nullable String mountType
    ) {
        if (weaponId == null) return;
        ensureLoaded();
        String normMount = normalizeMount(mountType);
        String normSkin = normalizeSkin(skinId);
        boolean removed = PRESETS.remove(buildKey(weaponId, normSkin, normMount)) != null;
        if (normSkin.isEmpty()) {
            removed |= PRESETS.remove(buildKey(weaponId, "", normMount)) != null;
        }
        if (removed) {
            flushToDisk();
        }
    }

    private static String buildKey(ResourceLocation weaponId, String skinId, String mountType) {
        return weaponId + "|" + skinId + "|" + mountType;
    }

    private static String normalizeSkin(@Nullable String skinId) {
        return skinId == null ? "" : skinId.trim();
    }

    private static String normalizeMount(@Nullable String mountType) {
        return CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(mountType)
                ? CharmDefinition.MOUNT_DOLL
                : CharmDefinition.MOUNT_PENDANT;
    }

    private static void ensureLoaded() {
        if (loaded) return;
        synchronized (IO_LOCK) {
            if (loaded) return;
            loaded = true;
            Path path = presetFilePath();
            if (path == null || !Files.isRegularFile(path)) {
                return;
            }
            try {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                if (text.isBlank()) return;
                JsonElement el = JsonParser.parseString(text);
                if (!el.isJsonObject()) return;
                JsonObject root = el.getAsJsonObject();
                int fmtVer = root.has("format_version") && root.get("format_version").isJsonPrimitive()
                        ? root.get("format_version").getAsInt()
                        : 1;
                JsonObject entries = root.has("presets") && root.get("presets").isJsonObject()
                        ? root.getAsJsonObject("presets")
                        : root;
                boolean migrated = false;
                for (Map.Entry<String, JsonElement> e : entries.entrySet()) {
                    if (!e.getValue().isJsonObject()) continue;
                    CharmTransform t = parseJson(e.getValue().getAsJsonObject());
                    if (t != null) {
                        if (fmtVer < CURRENT_FORMAT_VERSION && CharmSocketConfig.isLegacyStationaryBone(t.bone())) {
                            t = t.withBone("");
                            migrated = true;
                        }
                        PRESETS.put(e.getKey(), t);
                    }
                }
                if (migrated) {
                    flushToDisk();
                }
            } catch (Exception e) {
                LOGGER.warn("[TML CharmPresetStore] Failed reading presets: {}", e.getMessage());
            }
        }
    }

    private static void flushToDisk() {
        synchronized (IO_LOCK) {
            Path path = presetFilePath();
            if (path == null) return;
            try {
                Files.createDirectories(path.getParent());
                JsonObject root = new JsonObject();
                root.addProperty("format_version", CURRENT_FORMAT_VERSION);
                JsonObject entries = new JsonObject();
                for (Map.Entry<String, CharmTransform> e : PRESETS.entrySet()) {
                    entries.add(e.getKey(), toJson(e.getValue()));
                }
                root.add("presets", entries);

                Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
                Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                LOGGER.warn("[TML CharmPresetStore] Failed saving presets: {}", e.getMessage());
            }
        }
    }

    @Nullable
    private static Path presetFilePath() {
        try {
            return FMLPaths.CONFIGDIR.get().resolve("taczmeshloader").resolve("charm_presets.json");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static JsonObject toJson(CharmTransform t) {
        CharmTransform s = t.sanitize();
        JsonObject o = new JsonObject();
        o.addProperty("bone", s.bone());
        o.addProperty("ox", round4(s.offsetX()));
        o.addProperty("oy", round4(s.offsetY()));
        o.addProperty("oz", round4(s.offsetZ()));
        o.addProperty("rx", round2(s.rotXDeg()));
        o.addProperty("ry", round2(s.rotYDeg()));
        o.addProperty("rz", round2(s.rotZDeg()));
        o.addProperty("scale", round4(s.scale()));
        o.addProperty("phys", s.physicsMode());
        o.addProperty("hide_ads", s.hideInAds());
        return o;
    }

    @Nullable
    private static CharmTransform parseJson(JsonObject o) {
        try {
            String bone = CharmDefinition.optString(o, "bone");
            float ox = CharmDefinition.optFloat(o, "ox", 0f);
            float oy = CharmDefinition.optFloat(o, "oy", 0f);
            float oz = CharmDefinition.optFloat(o, "oz", 0f);
            float rx = CharmDefinition.optFloat(o, "rx", 0f);
            float ry = CharmDefinition.optFloat(o, "ry", 0f);
            float rz = CharmDefinition.optFloat(o, "rz", 0f);
            float sc = CharmDefinition.optFloat(o, "scale", 1.0f);
            byte phys = (byte) Math.round(CharmDefinition.optFloat(o, "phys", CharmTransform.PHYS_AUTO));
            boolean hideAds = CharmDefinition.optBoolean(o, "hide_ads", false);
            return new CharmTransform(bone == null ? "" : bone, ox, oy, oz, rx, ry, rz, sc, phys, hideAds).sanitize();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static float round4(float v) {
        return Math.round(v * 10000f) / 10000f;
    }

    private static float round2(float v) {
        return Math.round(v * 100f) / 100f;
    }
}
