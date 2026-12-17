package com.example.taczmeshloader.charm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.display.gun.GunDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-weapon charm/doll socket config and hierarchy-aware fallback bone resolver (MC 1.21.1 NeoForge).
 */
public final class CharmSocketConfig {

    private static final int MAX_GEO_BYTES = 16 * 1024 * 1024;
    private static final Map<ResourceLocation, Optional<CharmSocketConfig>> GEO_CACHE = new ConcurrentHashMap<>();

    private static final List<String> FALLBACK_BONE_PRIORITY = List.of(
            "body", "gun_body", "receiver", "gun", "gun_default",
            "default_gun", "defualt_gun", "blade_body", "pillow_body",
            "knife_body", "melee_body", "weapon", "weapon_body", "weapon_bone",
            "gun_and_righthand", "right_and_gun", "b_main", "b_root", "main_b_root",
            "main", "right_weapon", "left_weapon"
    );

    private static final Set<String> BODY_BONE_NAMES = Set.of(
            "body", "gun_body", "receiver", "gun", "gun_default",
            "default_gun", "defualt_gun", "blade_body", "pillow_body",
            "knife_body", "melee_body", "weapon", "weapon_body", "weapon_bone",
            "gun_and_righthand", "right_and_gun", "b_main", "b_root", "main_b_root"
    );

    private static final Set<String> LOCATOR_CHAIN_PRIORITY = Set.of(
            "muzzle_pos", "muzzle_flash", "grip_pos", "laser_pos",
            "scope_pos", "stock_pos", "sight_pos", "rail_pos",
            "iron_view", "gun_default", "body", "gun_body", "receiver"
    );

    private static final String[] UTILITY_TOKENS = {
            "positioning", "muzzle", "scope", "grip", "laser", "stock", "flash",
            "iron_view", "refit", "view", "camera", "hand_pos", "lefthand", "righthand",
            "constraint", "thirdperson", "fixed", "ground"
    };

    public record ResolvedSocket(
            String bone,
            float offsetX, float offsetY, float offsetZ,
            float rotXDeg, float rotYDeg, float rotZDeg,
            float scale
    ) {}

    @Nullable private final ResolvedSocket charmSocket;
    @Nullable private final ResolvedSocket dollSocket;
    private final boolean disabled;
    private final Set<String> allReferenced;

    private CharmSocketConfig(@Nullable ResolvedSocket charmSocket, @Nullable ResolvedSocket dollSocket, boolean disabled) {
        this.charmSocket = charmSocket;
        this.dollSocket = dollSocket;
        this.disabled = disabled;
        LinkedHashSet<String> bones = new LinkedHashSet<>();
        if (charmSocket != null && !charmSocket.bone().isEmpty()) bones.add(charmSocket.bone());
        if (dollSocket != null && !dollSocket.bone().isEmpty()) bones.add(dollSocket.bone());
        this.allReferenced = Collections.unmodifiableSet(bones);
    }

    public boolean isDisabled() { return disabled; }
    public Set<String> allReferencedBones() { return allReferenced; }

    public static void clearCache() {
        GEO_CACHE.clear();
    }

    @Nullable
    public ResolvedSocket resolveForMountType(@Nullable String mountType) {
        if (CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(mountType)) {
            return dollSocket != null ? dollSocket : charmSocket;
        }
        return charmSocket;
    }

    @Nullable
    public static CharmSocketConfig fromGeo(@Nullable JsonObject rawGeoJson) {
        if (rawGeoJson == null) return null;
        JsonObject extras = rawGeoJson.has("extras") && rawGeoJson.get("extras").isJsonObject()
                ? rawGeoJson.getAsJsonObject("extras") : null;
        if (extras == null) return null;
        boolean disabled = false;
        ResolvedSocket charm = null;
        ResolvedSocket doll = null;
        if (extras.has("charm_socket") && extras.get("charm_socket").isJsonObject()) {
            JsonObject cs = extras.getAsJsonObject("charm_socket");
            disabled = cs.has("disabled") && cs.get("disabled").getAsBoolean();
            charm = parseSocket(cs);
        }
        if (extras.has("doll_socket") && extras.get("doll_socket").isJsonObject()) {
            doll = parseSocket(extras.getAsJsonObject("doll_socket"));
        }
        if (charm == null && doll == null && !disabled) return null;
        return new CharmSocketConfig(charm, doll, disabled);
    }

    @Nullable
    private static ResolvedSocket parseSocket(JsonObject obj) {
        String bone = obj.has("bone") ? obj.get("bone").getAsString().trim() : "";
        if (bone.isEmpty()) return null;
        float[] off = readVec3(obj, "offset", 0f);
        float[] rot = readVec3(obj, "rotation", 0f);
        float scale = obj.has("scale") ? obj.get("scale").getAsFloat() : 1.0f;
        return new ResolvedSocket(bone, off[0], off[1], off[2], rot[0], rot[1], rot[2], scale);
    }

    private static float[] readVec3(JsonObject obj, String key, float def) {
        float[] out = {def, def, def};
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return out;
        JsonArray arr = obj.getAsJsonArray(key);
        for (int i = 0; i < Math.min(3, arr.size()); i++) {
            out[i] = arr.get(i).getAsFloat();
        }
        return out;
    }

    @Nullable
    public static CharmSocketConfig forStack(@Nullable ItemStack gunStack) {
        if (FMLEnvironment.dist != Dist.CLIENT || gunStack == null || gunStack.isEmpty()) {
            return null;
        }
        return ClientLookup.forStack(gunStack);
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientLookup {
        @Nullable
        static CharmSocketConfig forStack(ItemStack gunStack) {
            try {
                Optional<ResourceLocation> geoOpt = TimelessAPI.getGunDisplay(gunStack)
                        .map(GunDisplayInstance::getDisplayId)
                        .map(ClientAssetsManager.INSTANCE::getGunDisplay)
                        .map(GunDisplay::getModelLocation);
                if (geoOpt.isEmpty()) return null;
                ResourceLocation modelId = geoOpt.get();
                ResourceLocation geoPath = ResourceLocation.fromNamespaceAndPath(
                        modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json");
                Optional<CharmSocketConfig> cached = GEO_CACHE.get(geoPath);
                if (cached != null) return cached.orElse(null);

                CharmSocketConfig parsed = null;
                Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(geoPath);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open()) {
                        String txt = CharmDefinition.stripJsonComments(
                                new String(is.readNBytes(MAX_GEO_BYTES), StandardCharsets.UTF_8));
                        JsonElement el = JsonParser.parseString(txt);
                        if (el.isJsonObject()) parsed = fromGeo(el.getAsJsonObject());
                    }
                }
                GEO_CACHE.put(geoPath, Optional.ofNullable(parsed));
                return parsed;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    public static boolean isLegacyStationaryBone(@Nullable String name) {
        if (name == null || name.isBlank()) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        return lower.equals("root")
                || lower.equals("thirdperson_hand")
                || lower.equals("fixed")
                || lower.equals("ground")
                || lower.equals("positioning");
    }

    public static boolean isUtilityBoneName(@Nullable String name) {
        if (name == null || name.isBlank()) return true;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String tok : UTILITY_TOKENS) {
            if (lower.contains(tok)) return true;
        }
        return false;
    }

    @Nullable
    public static ResolvedSocket resolveEffectiveSocket(
            @Nullable CharmSocketConfig cfg,
            @Nullable Collection<String> availableBones,
            @Nullable Map<String, String> parentMap,
            @Nullable String activeSkinId,
            @Nullable String mountType,
            @Nullable CharmTransform runtimeOverride
    ) {
        ResolvedSocket base = cfg != null ? cfg.resolveForMountType(mountType) : null;
        if (base == null && availableBones != null && !availableBones.isEmpty()) {
            String picked = pickFallbackBone(availableBones, parentMap);
            if (picked != null) {
                boolean isDoll = CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(mountType);
                base = new ResolvedSocket(picked, isDoll ? 0.07f : 0.09f, isDoll ? -0.14f : -0.05f, 0f, 0f, 0f, 0f, 1.0f);
            }
        }
        if (runtimeOverride != null) {
            String bone = !runtimeOverride.bone().isEmpty()
                    ? runtimeOverride.bone()
                    : (base != null ? base.bone() : pickFallbackBone(availableBones, parentMap));
            if (bone == null || bone.isEmpty()) return null;
            return new ResolvedSocket(
                    bone,
                    runtimeOverride.offsetX(), runtimeOverride.offsetY(), runtimeOverride.offsetZ(),
                    runtimeOverride.rotXDeg(), runtimeOverride.rotYDeg(), runtimeOverride.rotZDeg(),
                    runtimeOverride.scale()
            );
        }
        if (base == null) return null;
        if (availableBones != null && !availableBones.isEmpty() && !availableBones.contains(base.bone())) {
            String fallback = pickFallbackBone(availableBones, parentMap);
            if (fallback == null) return null;
            return new ResolvedSocket(fallback, base.offsetX(), base.offsetY(), base.offsetZ(),
                    base.rotXDeg(), base.rotYDeg(), base.rotZDeg(), base.scale());
        }
        return base;
    }

    @Nullable
    private static String pickFallbackBone(@Nullable Collection<String> availableBones, @Nullable Map<String, String> parentMap) {
        if (availableBones == null || availableBones.isEmpty()) return null;
        Map<String, String> lowerToActual = new HashMap<>(availableBones.size() * 2);
        for (String b : availableBones) {
            if (b != null && !b.isEmpty()) lowerToActual.putIfAbsent(b.toLowerCase(Locale.ROOT), b);
        }
        for (String pref : FALLBACK_BONE_PRIORITY) {
            String actual = lowerToActual.get(pref);
            if (actual != null) return actual;
        }
        if (parentMap != null && !parentMap.isEmpty()) {
            for (String loc : LOCATOR_CHAIN_PRIORITY) {
                String actual = lowerToActual.get(loc);
                String cur = actual;
                int depth = 0;
                while (cur != null && depth++ < 16) {
                    if (BODY_BONE_NAMES.contains(cur.toLowerCase(Locale.ROOT))) return cur;
                    cur = parentMap.get(cur);
                }
            }
        }
        for (String b : availableBones) {
            if (b != null && !isUtilityBoneName(b)) return b;
        }
        return availableBones.iterator().next();
    }
}
