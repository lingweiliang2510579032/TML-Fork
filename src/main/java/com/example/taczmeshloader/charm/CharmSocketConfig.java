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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-weapon socket configuration parsed from a weapon geo JSON's {@code extras.charm_socket}
 * and optional {@code extras.doll_socket} objects, plus universal fallback bone resolution
 * and runtime {@link CharmTransform} merging.
 */
public final class CharmSocketConfig {

    private static final int MAX_GEO_BYTES = 128 * 1024 * 1024;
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

    private static final Set<String> SECONDARY_BODY_BONE_NAMES = Set.of(
            "main", "chassis", "frame", "lower"
    );

    private static final List<String> LOCATOR_CHAIN_PRIORITY = List.of(
            "muzzle_pos", "muzzle_flash", "grip_pos", "laser_pos",
            "scope_pos", "stock_pos", "sight_pos", "rail_pos",
            "iron_view", "gun_default", "body", "gun_body", "receiver"
    );

    private static final String[] SKIP_CHAIN_TOKENS = {
            "positioning", "muzzle", "scope", "grip", "laser", "stock", "flash", "slide", "bolt",
            "barrel", "mag", "bullet", "shell", "sight", "rail", "iron", "idle", "refit", "view",
            "camera", "hand_pos", "lefthand", "righthand", "group", "deco", "trigger", "hammer",
            "bipod", "bayonet", "carry", "adapter", "mount", "pos", "thirdperson", "fixed", "ground",
            "root", "constraint", "foregrip", "handguard", "suppressor", "silencer", "muzzle_brake",
            "compensator", "optic", "red_dot", "holo", "charging", "eject", "dust_cover", "safety",
            "selector", "sling", "strap", "ring", "pin", "screw", "cap", "cover", "latch", "release",
            "catch", "lever", "button", "switch", "knob", "dial", "lens", "glass", "reticle", "light", "fx", "vfx"
    };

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

    private static final class SocketSpec {
        final ResolvedSocket base;
        final Map<String, SkinOverride> skinOverrides;
        final Set<String> referencedBones;

        SocketSpec(ResolvedSocket base, Map<String, SkinOverride> skinOverrides) {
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

        ResolvedSocket resolveForSkin(@Nullable String skinId) {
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
    }

    @Nullable
    private final SocketSpec pendantSpec;
    @Nullable
    private final SocketSpec dollSpec;
    private final boolean disabled;
    private final Set<String> referencedBones;

    private CharmSocketConfig(
            @Nullable SocketSpec pendantSpec,
            @Nullable SocketSpec dollSpec,
            boolean disabled
    ) {
        this.pendantSpec = pendantSpec;
        this.dollSpec = dollSpec;
        this.disabled = disabled;
        LinkedHashSet<String> bones = new LinkedHashSet<>();
        if (pendantSpec != null) bones.addAll(pendantSpec.referencedBones);
        if (dollSpec != null) bones.addAll(dollSpec.referencedBones);
        this.referencedBones = Collections.unmodifiableSet(bones);
    }

    public boolean isDisabled() {
        return disabled;
    }

    @Nullable
    public ResolvedSocket base() {
        return pendantSpec != null ? pendantSpec.base : (dollSpec != null ? dollSpec.base : null);
    }

    @Nullable
    public ResolvedSocket dollBase() {
        return dollSpec != null ? dollSpec.base : null;
    }

    public Set<String> allReferencedBones() {
        return referencedBones;
    }

    @Nullable
    public ResolvedSocket resolveForSkin(@Nullable String skinId) {
        return resolveForSkin(skinId, CharmDefinition.MOUNT_PENDANT);
    }

    @Nullable
    public ResolvedSocket resolveForSkin(@Nullable String skinId, @Nullable String mountType) {
        if (disabled) return null;
        boolean wantDoll = CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(mountType);
        SocketSpec primary = wantDoll && dollSpec != null ? dollSpec : pendantSpec;
        if (primary == null) {
            primary = dollSpec;
        }
        return primary != null ? primary.resolveForSkin(skinId) : null;
    }

    /**
     * Resolves the effective mount socket for any weapon (explicit socket, universal fallback
     * bone, and optional per-gun player {@link CharmTransform} override).
     *
     * @return resolved socket, or {@code null} only when {@code weaponCfg} explicitly sets {@code disabled: true}
     */
    @Nullable
    public static ResolvedSocket resolveEffectiveSocket(
            @Nullable CharmSocketConfig weaponCfg,
            @Nullable Collection<String> availableBones,
            @Nullable String activeSkinId,
            @Nullable String mountType,
            @Nullable CharmTransform override
    ) {
        return resolveEffectiveSocket(weaponCfg, availableBones, null, activeSkinId, mountType, override);
    }

    /**
     * Resolves the effective mount socket for any weapon (explicit socket, hierarchy-aware
     * universal fallback bone, and optional per-gun player {@link CharmTransform} override).
     *
     * @return resolved socket, or {@code null} only when {@code weaponCfg} explicitly sets {@code disabled: true}
     */
    @Nullable
    public static ResolvedSocket resolveEffectiveSocket(
            @Nullable CharmSocketConfig weaponCfg,
            @Nullable Collection<String> availableBones,
            @Nullable Map<String, String> parentMap,
            @Nullable String activeSkinId,
            @Nullable String mountType,
            @Nullable CharmTransform override
    ) {
        if (weaponCfg != null && weaponCfg.isDisabled()) {
            return null;
        }
        boolean isDoll = CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(mountType);
        ResolvedSocket base = weaponCfg != null ? weaponCfg.resolveForSkin(activeSkinId, mountType) : null;
        if (base == null) {
            String fallbackBone = pickFallbackBone(availableBones, parentMap);
            if (fallbackBone == null || fallbackBone.isEmpty()) {
                return null;
            }
            if (isDoll) {
                base = new ResolvedSocket(fallbackBone, 0.07f, -0.14f, 0.0f, 0f, 0f, 0f, 1.0f);
            } else {
                base = new ResolvedSocket(fallbackBone, 0.09f, -0.05f, 0.0f, 0f, 0f, 0f, 1.0f);
            }
        } else if (availableBones != null && !availableBones.isEmpty() && !availableBones.contains(base.bone())) {
            String fallbackBone = pickFallbackBone(availableBones, parentMap);
            if (fallbackBone != null && !fallbackBone.isEmpty()) {
                base = new ResolvedSocket(
                        fallbackBone,
                        base.offsetX(), base.offsetY(), base.offsetZ(),
                        base.rotXDeg(), base.rotYDeg(), base.rotZDeg(),
                        base.scale()
                );
            }
        }

        if (override == null) {
            return base;
        }
        CharmTransform clean = override.sanitize();
        String chosenBone = base.bone();
        if (!clean.bone().isEmpty()) {
            if (availableBones == null || availableBones.isEmpty() || availableBones.contains(clean.bone())) {
                chosenBone = clean.bone();
            }
        }
        return new ResolvedSocket(
                chosenBone,
                clean.offsetX(),
                clean.offsetY(),
                clean.offsetZ(),
                clean.rotXDeg(),
                clean.rotYDeg(),
                clean.rotZDeg(),
                clean.scale()
        );
    }

    /** Picks a stable structural bone from any gun/melee skeleton when no socket was authored. */
    @Nullable
    public static String pickFallbackBone(@Nullable Collection<String> availableBones) {
        return pickFallbackBone(availableBones, null);
    }

    /**
     * Picks an animated structural body bone from any weapon skeleton using parent hierarchy
     * and canonical locator chains, avoiding stationary {@code root}/helper bones whenever possible.
     */
    @Nullable
    public static String pickFallbackBone(
            @Nullable Collection<String> availableBones,
            @Nullable Map<String, String> parentMap
    ) {
        if (availableBones == null || availableBones.isEmpty()) {
            return null;
        }

        Map<String, String> lowerMap = new HashMap<>(availableBones.size() * 2);
        for (String b : availableBones) {
            if (b != null && !b.isEmpty()) {
                lowerMap.putIfAbsent(b.toLowerCase(Locale.ROOT), b);
            }
        }
        if (lowerMap.isEmpty()) {
            return null;
        }

        if (parentMap != null && !parentMap.isEmpty()) {
            Map<String, String> exactParents = new HashMap<>(parentMap.size() * 2);
            for (Map.Entry<String, String> e : parentMap.entrySet()) {
                String c = e.getKey();
                String p = e.getValue();
                if (c != null && !c.isEmpty() && p != null && !p.isEmpty()) {
                    exactParents.put(c, p);
                }
            }

            ArrayList<String> chain = new ArrayList<>(12);
            Set<String> seen = new HashSet<>(12);
            for (String locator : LOCATOR_CHAIN_PRIORITY) {
                String start = lowerMap.get(locator);
                if (start == null) continue;

                chain.clear();
                seen.clear();
                String cur = start;
                while (cur != null && seen.add(cur)) {
                    chain.add(cur);
                    cur = resolveParent(exactParents, lowerMap, cur);
                }
                if (chain.isEmpty()) continue;

                String topLower = chain.get(chain.size() - 1).toLowerCase(Locale.ROOT);
                if ("view".equals(topLower) || "views".equals(topLower)
                        || "camera".equals(topLower) || "positioning".equals(topLower)) {
                    continue;
                }

                String startLower = start.toLowerCase(Locale.ROOT);
                int startIdx = (startLower.endsWith("_pos")
                        || "muzzle_flash".equals(startLower)
                        || "iron_view".equals(startLower)
                        || isUtilityBoneName(start)) ? 1 : 0;

                for (int i = startIdx; i < chain.size(); i++) {
                    String node = chain.get(i);
                    String nl = node.toLowerCase(Locale.ROOT);
                    if ("root".equals(nl) || isUtilityBoneName(node)) continue;
                    if (BODY_BONE_NAMES.contains(nl)
                            || nl.endsWith("_body")
                            || nl.endsWith("_default_gun")
                            || nl.endsWith("_gun")) {
                        return node;
                    }
                }

                for (int i = startIdx; i < chain.size(); i++) {
                    String node = chain.get(i);
                    String nl = node.toLowerCase(Locale.ROOT);
                    if (!"root".equals(nl) && !isUtilityBoneName(node) && SECONDARY_BODY_BONE_NAMES.contains(nl)) {
                        return node;
                    }
                }

                for (int i = startIdx; i < chain.size(); i++) {
                    String node = chain.get(i);
                    if (!isSkipChainBone(node) && !isUtilityBoneName(node)) {
                        return node;
                    }
                }

                for (int i = chain.size() - 1; i >= startIdx; i--) {
                    String node = chain.get(i);
                    String nl = node.toLowerCase(Locale.ROOT);
                    if (!"root".equals(nl)
                            && !nl.startsWith("positioning")
                            && !isUtilityBoneName(node)) {
                        return node;
                    }
                }
            }
        }

        for (String target : FALLBACK_BONE_PRIORITY) {
            String found = lowerMap.get(target);
            if (found != null) {
                return found;
            }
        }
        for (String candidate : availableBones) {
            if (candidate == null || candidate.isEmpty() || isUtilityBoneName(candidate)) continue;
            String cl = candidate.toLowerCase(Locale.ROOT);
            if (cl.endsWith("_body") || cl.endsWith("_default_gun") || cl.endsWith("_gun")) {
                return candidate;
            }
        }

        if (parentMap != null && !parentMap.isEmpty()) {
            Map<String, List<String>> childrenOf = new HashMap<>();
            for (String b : availableBones) {
                if (b == null || b.isEmpty()) continue;
                String p = parentMap.get(b);
                if (p == null) {
                    String exactB = lowerMap.get(b.toLowerCase(Locale.ROOT));
                    p = exactB != null ? parentMap.get(exactB) : null;
                }
                if (p != null && !p.isEmpty()) {
                    childrenOf.computeIfAbsent(p.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(b);
                }
            }
            List<String> rootChildren = childrenOf.get("root");
            if (rootChildren != null && !rootChildren.isEmpty()) {
                String bestChild = null;
                int bestDesc = -1;
                for (String child : rootChildren) {
                    if (isUtilityBoneName(child)) continue;
                    int desc = countDescendants(child, childrenOf);
                    if (desc > bestDesc) {
                        bestDesc = desc;
                        bestChild = child;
                    }
                }
                if (bestChild != null) {
                    return bestChild;
                }
            }
        }

        for (String candidate : availableBones) {
            if (candidate != null && !candidate.isEmpty() && !isUtilityBoneName(candidate)) {
                return candidate;
            }
        }
        String rootFallback = lowerMap.get("root");
        if (rootFallback != null) {
            return rootFallback;
        }
        for (String candidate : availableBones) {
            if (candidate != null && !candidate.isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    @Nullable
    private static String resolveParent(
            Map<String, String> exactParents,
            Map<String, String> lowerMap,
            String boneName
    ) {
        String p = exactParents.get(boneName);
        if (p == null) {
            return null;
        }
        String exact = lowerMap.get(p.toLowerCase(Locale.ROOT));
        return exact != null ? exact : p;
    }

    private static int countDescendants(String start, Map<String, List<String>> childrenOf) {
        Set<String> visited = new HashSet<>();
        ArrayList<String> stack = new ArrayList<>(8);
        stack.add(start);
        visited.add(start);
        int count = 0;
        while (!stack.isEmpty()) {
            String cur = stack.remove(stack.size() - 1);
            List<String> kids = childrenOf.get(cur.toLowerCase(Locale.ROOT));
            if (kids == null) continue;
            for (String kid : kids) {
                if (visited.add(kid)) {
                    count++;
                    stack.add(kid);
                }
            }
        }
        return count;
    }

    private static boolean isSkipChainBone(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if ("root".equals(lower) || "positioning".equals(lower)) {
            return true;
        }
        for (String tok : SKIP_CHAIN_TOKENS) {
            if (lower.equals(tok)
                    || lower.startsWith(tok + "_")
                    || lower.endsWith("_" + tok)
                    || lower.contains("_" + tok + "_")) {
                return true;
            }
        }
        return false;
    }

    /** Returns {@code true} for legacy non-body bones that should auto-migrate on old saved transforms/presets. */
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
        if (name == null || name.isEmpty()) return true;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("root")
                || lower.equals("views")
                || lower.equals("view")
                || lower.equals("camera")
                || lower.equals("constraint")
                || lower.equals("positioning")
                || lower.equals("thirdperson_hand")
                || lower.equals("fixed")
                || lower.equals("ground")
                || lower.equals("hand_pos")
                || lower.equals("lefthand_pos")
                || lower.equals("righthand_pos")
                || lower.startsWith("idle_view")
                || lower.startsWith("iron_view")
                || lower.startsWith("refit_")
                || lower.startsWith("lefthand")
                || lower.startsWith("righthand")
                || lower.startsWith("muzzle")
                || lower.startsWith("shell")
                || lower.startsWith("positioning")
                || lower.startsWith("thirdperson")
                || lower.startsWith("camera")
                || lower.startsWith("constraint")
                || lower.startsWith("view");
    }

    @Nullable
    public static CharmSocketConfig fromGeo(@Nullable JsonObject rawGeoRoot) {
        if (rawGeoRoot == null) return null;
        if (!rawGeoRoot.has("extras") || !rawGeoRoot.get("extras").isJsonObject()) return null;
        return fromExtras(rawGeoRoot.getAsJsonObject("extras"));
    }

    @Nullable
    public static CharmSocketConfig fromExtras(@Nullable JsonObject extras) {
        if (extras == null) return null;
        boolean disabled = false;
        SocketSpec pendantSpec = null;
        SocketSpec dollSpec = null;
        if (extras.has("charm_socket") && extras.get("charm_socket").isJsonObject()) {
            JsonObject cs = extras.getAsJsonObject("charm_socket");
            disabled = CharmDefinition.optBoolean(cs, "disabled", false);
            if (!disabled) {
                pendantSpec = parseSocketSpec(cs);
            }
        }
        if (!disabled && extras.has("doll_socket") && extras.get("doll_socket").isJsonObject()) {
            dollSpec = parseSocketSpec(extras.getAsJsonObject("doll_socket"));
        }
        if (!disabled && pendantSpec == null && dollSpec == null) {
            return null;
        }
        return new CharmSocketConfig(pendantSpec, dollSpec, disabled);
    }

    @Nullable
    private static SocketSpec parseSocketSpec(JsonObject cs) {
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
        return new SocketSpec(base, overrides);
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
