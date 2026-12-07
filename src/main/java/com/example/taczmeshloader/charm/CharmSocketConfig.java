package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.TmlGunpackScanner;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-weapon socket configuration parsed from a weapon geo JSON's {@code extras.charm_socket} object.
 *
 * <p>Schema:
 * <pre>{@code
 * "extras": {
 *   "charm_socket": {
 *     "bone": "Charm_Socket",
 *     "offset": [0.0, 0.0, 0.0],
 *     "rotation_deg": [0.0, 0.0, 0.0],
 *     "scale": 1.0,
 *     "skin_overrides": {
 *       "<skin_id>": { "bone": "...", "offset": [...], "rotation_deg": [...], "scale": 1.0 }
 *     }
 *   }
 * }
 * }</pre>
 */
public final class CharmSocketConfig {

    private static final int MAX_GEO_BYTES = 128 * 1024 * 1024;
    private static final Map<ResourceLocation, Optional<CharmSocketConfig>> GEO_CACHE = new ConcurrentHashMap<>();

    public record ResolvedSocket(
            String bone,
            float offsetX,
            float offsetY,
            float offsetZ,
            float rotXDeg,
            float rotYDeg,
            float rotZDeg,
            float scale
    ) {}

    public record SkinOverride(
            @Nullable String bone,
            @Nullable float[] offset,
            @Nullable float[] rotationDeg,
            @Nullable Float scale
    ) {}

    private final ResolvedSocket base;
    private final Map<String, SkinOverride> skinOverrides;
    private final Set<String> referencedBones;

    private CharmSocketConfig(ResolvedSocket base, Map<String, SkinOverride> skinOverrides) {
        this.base = base;
        this.skinOverrides = Collections.unmodifiableMap(skinOverrides);
        LinkedHashSet<String> bones = new LinkedHashSet<>();
        bones.add(base.bone());
        for (SkinOverride ov : skinOverrides.values()) {
            if (ov.bone() != null && !ov.bone().isBlank()) {
                bones.add(ov.bone());
            }
        }
        this.referencedBones = Collections.unmodifiableSet(bones);
    }

    public ResolvedSocket base() {
        return base;
    }

    public Set<String> allReferencedBones() {
        return referencedBones;
    }

    public ResolvedSocket resolveForSkin(@Nullable String skinId) {
        if (skinId == null || skinId.isBlank() || skinOverrides.isEmpty()) {
            return base;
        }
        SkinOverride ov = skinOverrides.get(skinId);
        if (ov == null) {
            return base;
        }
        String bone = (ov.bone() != null && !ov.bone().isBlank()) ? ov.bone() : base.bone();
        float[] off = ov.offset();
        float ox = off != null && off.length >= 3 ? off[0] : base.offsetX();
        float oy = off != null && off.length >= 3 ? off[1] : base.offsetY();
        float oz = off != null && off.length >= 3 ? off[2] : base.offsetZ();
        float[] rot = ov.rotationDeg();
        float rx = rot != null && rot.length >= 3 ? rot[0] : base.rotXDeg();
        float ry = rot != null && rot.length >= 3 ? rot[1] : base.rotYDeg();
        float rz = rot != null && rot.length >= 3 ? rot[2] : base.rotZDeg();
        float sc = ov.scale() != null ? ov.scale() : base.scale();
        return new ResolvedSocket(bone, ox, oy, oz, rx, ry, rz, sc);
    }

    @Nullable
    public static CharmSocketConfig fromGeo(@Nullable JsonObject rawGeoRoot) {
        if (rawGeoRoot == null) return null;
        if (!rawGeoRoot.has("extras") || !rawGeoRoot.get("extras").isJsonObject()) return null;
        return fromExtras(rawGeoRoot.getAsJsonObject("extras"));
    }

    @Nullable
    public static CharmSocketConfig fromExtras(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("charm_socket") || !extras.get("charm_socket").isJsonObject()) {
            return null;
        }
        JsonObject cs = extras.getAsJsonObject("charm_socket");
        String bone = CharmDefinition.optString(cs, "bone");
        if (bone == null || bone.isBlank()) {
            return null;
        }
        float[] offset = readVec3(cs.get("offset"), new float[]{0f, 0f, 0f});
        float[] rotDeg = readVec3(cs.get("rotation_deg"), new float[]{0f, 0f, 0f});
        float scale = clampScale(CharmDefinition.optFloat(cs, "scale", 1.0f), 1.0f);

        Map<String, SkinOverride> overrides = new LinkedHashMap<>();
        if (cs.has("skin_overrides") && cs.get("skin_overrides").isJsonObject()) {
            JsonObject ovObj = cs.getAsJsonObject("skin_overrides");
            for (Map.Entry<String, JsonElement> entry : ovObj.entrySet()) {
                if (entry.getValue() == null || !entry.getValue().isJsonObject()) continue;
                JsonObject o = entry.getValue().getAsJsonObject();
                String ovBone = CharmDefinition.optString(o, "bone");
                float[] ovOffset = o.has("offset") ? readVec3(o.get("offset"), null) : null;
                float[] ovRot = o.has("rotation_deg") ? readVec3(o.get("rotation_deg"), null) : null;
                Float ovScale = o.has("scale")
                        ? clampScale(CharmDefinition.optFloat(o, "scale", scale), scale)
                        : null;
                overrides.put(entry.getKey(), new SkinOverride(ovBone, ovOffset, ovRot, ovScale));
            }
        }

        ResolvedSocket base = new ResolvedSocket(
                bone,
                offset[0], offset[1], offset[2],
                rotDeg[0], rotDeg[1], rotDeg[2],
                scale
        );
        return new CharmSocketConfig(base, overrides);
    }

    @Nullable
    public static CharmSocketConfig forStack(ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return null;
        if (FMLEnvironment.dist != Dist.CLIENT) return null;
        return ClientLookup.forStackClient(gunStack);
    }

    @Nullable
    public static CharmSocketConfig forGeoLocation(@Nullable ResourceLocation geoLoc) {
        if (geoLoc == null) return null;
        if (FMLEnvironment.dist != Dist.CLIENT) return null;
        return ClientLookup.forGeoLocationClient(geoLoc);
    }

    public static void clearCache() {
        GEO_CACHE.clear();
    }

    @Nullable
    private static float[] readVec3(@Nullable JsonElement el, @Nullable float[] fallback) {
        if (el == null || !el.isJsonArray()) return fallback;
        JsonArray arr = el.getAsJsonArray();
        if (arr.size() < 3) return fallback;
        try {
            float x = arr.get(0).getAsFloat();
            float y = arr.get(1).getAsFloat();
            float z = arr.get(2).getAsFloat();
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) return fallback;
            return new float[]{x, y, z};
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static float clampScale(float v, float fallback) {
        return Float.isFinite(v) && v > 0.001f && v <= 32.0f ? v : fallback;
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientLookup {
        private ClientLookup() {}

        @Nullable
        static CharmSocketConfig forStackClient(ItemStack gunStack) {
            ResourceLocation geo = GunSkinCatalog.geoOfStack(gunStack);
            return geo != null ? forGeoLocationClient(geo) : null;
        }

        @Nullable
        static CharmSocketConfig forGeoLocationClient(ResourceLocation geoLoc) {
            Optional<CharmSocketConfig> cached = GEO_CACHE.get(geoLoc);
            if (cached != null) return cached.orElse(null);

            CharmSocketConfig parsed = loadGeoSocket(geoLoc);
            GEO_CACHE.put(geoLoc, Optional.ofNullable(parsed));
            return parsed;
        }

        @Nullable
        private static CharmSocketConfig loadGeoSocket(ResourceLocation geoLoc) {
            ResourceLocation resolved = geoLoc.getPath().endsWith(".json")
                    ? geoLoc
                    : ResourceLocation.tryBuild(geoLoc.getNamespace(), "geo_models/" + geoLoc.getPath() + ".json");
            if (resolved == null) return null;

            JsonObject cachedExtras = TmlGunpackScanner.findCachedGeoExtras(resolved);
            if (cachedExtras == null && resolved != geoLoc) {
                cachedExtras = TmlGunpackScanner.findCachedGeoExtras(geoLoc);
            }
            if (cachedExtras != null) {
                return fromExtras(cachedExtras);
            }

            JsonObject streamedExtras = extractExtrasStreaming(resolved);
            if (streamedExtras == null && resolved != geoLoc) {
                streamedExtras = extractExtrasStreaming(geoLoc);
            }
            if (streamedExtras != null) {
                return fromExtras(streamedExtras);
            }

            String jsonText = readGeoText(resolved);
            if (jsonText == null && resolved != geoLoc) {
                jsonText = readGeoText(geoLoc);
            }
            if (jsonText == null || jsonText.isBlank()) return null;

            try {
                JsonElement rootEl = JsonParser.parseString(CharmDefinition.stripJsonComments(jsonText));
                if (!rootEl.isJsonObject()) return null;
                return fromGeo(rootEl.getAsJsonObject());
            } catch (Exception ignored) {
                return null;
            }
        }

        @Nullable
        private static JsonObject extractExtrasStreaming(ResourceLocation loc) {
            try {
                Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(loc);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open()) {
                        return TmlGunpackScanner.extractGeoExtras(is);
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }

        @Nullable
        private static String readGeoText(ResourceLocation loc) {
            try {
                Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(loc);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open()) {
                        byte[] bytes = is.readNBytes(MAX_GEO_BYTES + 1);
                        if (bytes.length <= MAX_GEO_BYTES) {
                            return new String(bytes, StandardCharsets.UTF_8);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            byte[] fallback = CharmCatalog.readTaczAssetBytes(loc);
            return fallback != null ? new String(fallback, StandardCharsets.UTF_8) : null;
        }
    }
}
