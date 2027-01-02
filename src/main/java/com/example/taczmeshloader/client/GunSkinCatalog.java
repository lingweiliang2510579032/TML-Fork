package com.example.taczmeshloader.client;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.gunext.GunExtConfig;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.lrtactical.LrPolyMeshModel;
import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.example.taczmeshloader.util.TmlItemData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.client.resource.pojo.display.gun.GunDisplay;
import com.tacz.guns.client.resource.ClientAssetsManager;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Client-side weapon skin catalog reading top-level {@code extras.skins} from gun/melee geo JSONs
 * via streaming {@link JsonReader} so large {@code poly_mesh} geometry files are skipped cleanly.
 */
@OnlyIn(Dist.CLIENT)
public final class GunSkinCatalog {

    private GunSkinCatalog() {}

    public static final class Info {
        public final List<String> ids;
        public final Map<String, String> names;
        public final Map<String, ResourceLocation> icons;
        public final Map<String, ResourceLocation> slots;
        public final Map<String, Integer> sorts;
        public String nbtKey;
        public String group;
        public int weaponSort;

        public Info() {
            this.ids = new ArrayList<>();
            this.names = new HashMap<>();
            this.icons = new HashMap<>();
            this.slots = new HashMap<>();
            this.sorts = new HashMap<>();
            this.nbtKey = "MeshSkin";
            this.group = "";
            this.weaponSort = 0;
        }

        private Info(
                List<String> ids,
                Map<String, String> names,
                String nbtKey,
                Map<String, ResourceLocation> icons,
                Map<String, ResourceLocation> slots,
                Map<String, Integer> sorts,
                String group,
                int weaponSort
        ) {
            this.ids = ids;
            this.names = names;
            this.nbtKey = nbtKey;
            this.icons = icons;
            this.slots = slots;
            this.sorts = sorts;
            this.group = group;
            this.weaponSort = weaponSort;
        }
    }

    public static final Info EMPTY_INFO = new Info(
            List.of(), Map.of(), "MeshSkin", Map.of(), Map.of(), Map.of(), "", 0);
    private static final ResourceLocation NO_GEO =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "__no_geo__");
    private static final AtomicInteger CATALOG_VERSION = new AtomicInteger(1);

    private static final Map<ResourceLocation, Info> CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, ResourceLocation> DISPLAY_GEO = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, ResourceLocation> MELEE_GEO = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Info> WEAPON_INFO_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Boolean> RESOURCE_EXISTS_CACHE = new ConcurrentHashMap<>();

    private static volatile Map<ResourceLocation, ResourceLocation> PRELOADED_GUN_DISPLAY_GEO = Map.of();
    private static volatile Map<ResourceLocation, ResourceLocation> PRELOADED_MELEE_DISPLAY_GEO = Map.of();
    private static volatile Map<ResourceLocation, ResourceLocation> PRELOADED_WEAPON_DISPLAY = Map.of();
    private static volatile Map<ResourceLocation, Info> PRELOADED_GEO_SKINS = Map.of();
    private static volatile List<ItemStack> CACHED_TAB_CARDS = null;
    private static volatile int CACHED_TAB_VERSION = -1;

    private record PreparedScan(
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays,
            Map<ResourceLocation, ResourceLocation> weaponDisplays,
            Map<ResourceLocation, Info> geoSkins
    ) {}

    public static int version() {
        return CATALOG_VERSION.get();
    }

    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<PreparedScan>() {
            @Override
            protected PreparedScan prepare(ResourceManager rm, ProfilerFiller profiler) {
                Map<ResourceLocation, ResourceLocation> gunDisplays = new HashMap<>();
                Map<ResourceLocation, ResourceLocation> meleeDisplays = new HashMap<>();
                Map<ResourceLocation, ResourceLocation> weaponDisplays = new HashMap<>();
                Map<ResourceLocation, Info> geoSkins = new HashMap<>();

                scanResourceManagerDisplays(rm, gunDisplays, meleeDisplays);
                scanGunpacksForIndexAndDisplays(defaultTaczDir(), gunDisplays, meleeDisplays, weaponDisplays, geoSkins);
                TmlSkinAddonRegistry.reloadFromResources(rm);
                for (ResourceLocation geo : gunDisplays.values()) {
                    geoSkins.computeIfAbsent(geo, g -> loadGeoSkinsFromManager(rm, g));
                }
                for (ResourceLocation geo : meleeDisplays.values()) {
                    geoSkins.computeIfAbsent(geo, g -> loadGeoSkinsFromManager(rm, g));
                }
                for (ResourceLocation addonGeo : TmlSkinAddonRegistry.allTargetGeos()) {
                    Info base = geoSkins.get(addonGeo);
                    Info merged = mergeAddonSkins(addonGeo, base);
                    if (merged != null) geoSkins.put(addonGeo, merged);
                }

                return new PreparedScan(
                        Collections.unmodifiableMap(gunDisplays),
                        Collections.unmodifiableMap(meleeDisplays),
                        Collections.unmodifiableMap(weaponDisplays),
                        Collections.unmodifiableMap(geoSkins)
                );
            }

            @Override
            protected void apply(PreparedScan prepared, ResourceManager rm, ProfilerFiller profiler) {
                PRELOADED_GUN_DISPLAY_GEO = prepared.gunDisplays;
                PRELOADED_MELEE_DISPLAY_GEO = prepared.meleeDisplays;
                PRELOADED_WEAPON_DISPLAY = prepared.weaponDisplays;
                PRELOADED_GEO_SKINS = prepared.geoSkins;
                invalidate();
            }
        });
    }

    public static void rememberDisplayGeo(@Nullable ResourceLocation displayId, @Nullable ResourceLocation geo) {
        if (displayId != null && geo != null) {
            DISPLAY_GEO.put(displayId, geo);
        }
    }

    public static void rememberGeoSkins(@Nullable ResourceLocation geo, @Nullable JsonObject extras) {
        if (geo == null) return;
        Info base = toCachedInfo(extras);
        Info merged = mergeAddonSkins(geo, base);
        CACHE.put(geo, merged != null ? merged : base);
        CATALOG_VERSION.incrementAndGet();
    }

    @Nullable
    private static Info mergeAddonSkins(ResourceLocation geo, @Nullable Info base) {
        List<TmlSkinAddonRegistry.AddonManifest> addons = TmlSkinAddonRegistry.findAddonsForGeo(geo);
        if (addons.isEmpty()) return base;
        Info out = new Info();
        if (base != null && base != EMPTY_INFO) {
            out.ids.addAll(base.ids);
            out.names.putAll(base.names);
            out.icons.putAll(base.icons);
            out.slots.putAll(base.slots);
            out.sorts.putAll(base.sorts);
            out.nbtKey = base.nbtKey;
            out.group = base.group;
            out.weaponSort = base.weaponSort;
        }
        boolean added = false;
        for (TmlSkinAddonRegistry.AddonManifest m : addons) {
            for (TmlSkinAddonRegistry.AddonSkinEntry s : m.skins) {
                if (s.id == null || s.id.isBlank() || out.ids.contains(s.id)) continue;
                out.ids.add(s.id);
                out.names.put(s.id, (s.name != null && !s.name.isBlank()) ? s.name : s.id);
                if (s.iconFile != null) out.icons.put(s.id, s.iconFile);
                if (s.slotFile != null) out.slots.put(s.id, s.slotFile);
                if (s.sort != null) out.sorts.put(s.id, s.sort);
                added = true;
            }
        }
        return added ? out : base;
    }

    public static void invalidate() {
        CACHE.clear();
        DISPLAY_GEO.values().removeIf(NO_GEO::equals);
        MELEE_GEO.clear();
        WEAPON_INFO_CACHE.clear();
        RESOURCE_EXISTS_CACHE.clear();
        CACHED_TAB_CARDS = null;
        CACHED_TAB_VERSION = -1;
        CATALOG_VERSION.incrementAndGet();
        SkinCardItem.clearClientIconCache();
    }

    public static List<ItemStack> allSkinCards() {
        int ver = CATALOG_VERSION.get();
        List<ItemStack> existing = CACHED_TAB_CARDS;
        if (existing != null && CACHED_TAB_VERSION == ver) {
            return existing;
        }
        record CardEntry(ResourceLocation weaponId, String skinId, String group, int weaponSort, int skinSort) {}
        List<CardEntry> entries = new ArrayList<>();
        Map<ResourceLocation, ResourceLocation> seenWeapons = new LinkedHashMap<>(PRELOADED_WEAPON_DISPLAY);
        try {
            for (var entry : TimelessAPI.getAllClientGunIndex()) {
                var defDisp = entry.getValue().getDefaultDisplay();
                ResourceLocation dispId = (defDisp instanceof GunDisplayIdAccess access) ? access.taczmeshloader$displayId() : null;
                seenWeapons.putIfAbsent(entry.getKey(), dispId);
            }
        } catch (Throwable ignored) {
        }
        if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
            LrtBridge.collectMeleeWeaponIds(seenWeapons);
        }

        for (Map.Entry<ResourceLocation, ResourceLocation> e : seenWeapons.entrySet()) {
            ResourceLocation weaponId = e.getKey();
            if (GunExtConfig.isHiddenInCreative(weaponId)) continue;
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")
                    && MeleeModeRegistry.isHiddenInCreative(weaponId)) {
                continue;
            }
            ResourceLocation dispId = e.getValue();
            Info info = resolveInfoForWeaponAndDisplay(weaponId, dispId);
            if (info.ids.size() < 2) continue;
            String group = info.group.isEmpty() ? weaponId.getNamespace() : info.group;
            for (int i = 1; i < info.ids.size(); i++) {
                String sid = info.ids.get(i);
                int sort = info.sorts.getOrDefault(sid, i);
                entries.add(new CardEntry(weaponId, sid, group, info.weaponSort, sort));
            }
        }
        entries.sort(Comparator
                .comparing(CardEntry::group)
                .thenComparingInt(CardEntry::weaponSort)
                .thenComparing(e -> e.weaponId.toString())
                .thenComparingInt(CardEntry::skinSort)
                .thenComparing(CardEntry::skinId));

        List<ItemStack> out = new ArrayList<>(entries.size());
        for (CardEntry ce : entries) {
            out.add(SkinCardItem.create(ce.weaponId, ce.skinId, 1));
        }
        CACHED_TAB_CARDS = out;
        CACHED_TAB_VERSION = ver;
        return out;
    }

    private static Info resolveInfoForWeaponAndDisplay(ResourceLocation weaponId, @Nullable ResourceLocation dispId) {
        if (dispId != null) {
            ResourceLocation gunGeo = PRELOADED_GUN_DISPLAY_GEO.getOrDefault(dispId, DISPLAY_GEO.get(dispId));
            if (gunGeo != null && !NO_GEO.equals(gunGeo)) {
                Info info = load(gunGeo);
                if (!info.ids.isEmpty()) return info;
            }
            ResourceLocation meleeGeo = PRELOADED_MELEE_DISPLAY_GEO.getOrDefault(dispId, MELEE_GEO.get(dispId));
            if (meleeGeo != null && !NO_GEO.equals(meleeGeo)) {
                Info info = load(meleeGeo);
                if (!info.ids.isEmpty()) return info;
            }
        }
        return ofGun(weaponId);
    }

    public static boolean modelBelongsTo(@Nullable ResourceLocation modelGeo, @Nullable ItemStack held) {
        if (modelGeo == null) return true;
        if (held == null || held.isEmpty()) return false;
        ResourceLocation main = geoOfStack(held);
        if (main != null && main.equals(modelGeo)) return true;
        ResourceLocation baseGeo = baseGeoOfStack(held);
        if (baseGeo != null && baseGeo.equals(modelGeo)) return true;
        IGun gun = IGun.getIGunOrNull(held);
        if (gun == null) return false;
        try {
            ResourceLocation dispId = gun.getGunDisplayId(held);
            GunDisplay pojo = dispId == null ? null : ClientAssetsManager.INSTANCE.getGunDisplay(dispId);
            if (pojo != null && pojo.getGunLod() != null && pojo.getGunLod().getModelLocation() != null) {
                ResourceLocation lm = pojo.getGunLod().getModelLocation();
                ResourceLocation lodGeo = ResourceLocation.fromNamespaceAndPath(
                        lm.getNamespace(), "geo_models/" + lm.getPath() + ".json");
                return lodGeo.equals(modelGeo);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Nullable
    public static ResourceLocation geoOfStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) return geoOf(stack, gun);
        if (SkinWeapon.isMelee(stack)) {
            ResourceLocation direct = LrtBridge.directMeleeModelGeo(stack);
            if (direct != null) return direct;
            ResourceLocation lookupId = LrtBridge.meleeDisplayLookupId(stack);
            if (lookupId != null) {
                ResourceLocation cached = MELEE_GEO.get(lookupId);
                if (cached != null) return NO_GEO.equals(cached) ? null : cached;
                ResourceLocation pre = PRELOADED_MELEE_DISPLAY_GEO.get(lookupId);
                if (pre != null) {
                    MELEE_GEO.put(lookupId, pre);
                    return pre;
                }
                String model = readStringField(ResourceLocation.fromNamespaceAndPath(
                        lookupId.getNamespace(), "display/melee/" + lookupId.getPath() + ".json"), "model");
                ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                ResourceLocation resolved = modelId != null
                        ? ResourceLocation.fromNamespaceAndPath(modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json")
                        : NO_GEO;
                MELEE_GEO.put(lookupId, resolved);
                return NO_GEO.equals(resolved) ? null : resolved;
            }
        }
        return null;
    }

    @Nullable
    public static ResourceLocation baseGeoOfStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return null;
        try {
            var instance = AddonGunDisplayRouter.getBaseGunDisplay(stack).orElse(null);
            if (instance instanceof GunDisplayIdAccess access) {
                ResourceLocation geo = resolveGunDisplayGeo(access.taczmeshloader$displayId());
                if (geo != null) return geo;
            }
        } catch (Throwable ignored) {
        }
        try {
            ResourceLocation displayId = gun.getGunDisplayId(stack);
            if (displayId != null && !"tacz:default".equals(displayId.toString())) {
                return resolveGunDisplayGeo(displayId);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static Info forStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return EMPTY_INFO;
        IGun gun = IGun.getIGunOrNull(stack);
        ResourceLocation geo = (gun != null) ? baseGeoOfStack(stack) : null;
        if (geo == null) geo = geoOfStack(stack);
        if (geo == null) return EMPTY_INFO;
        return load(geo);
    }

    @Nullable
    public static Info refittable(@Nullable ItemStack weaponStack) {
        if (weaponStack == null || weaponStack.isEmpty() || SkinWeapon.id(weaponStack) == null) return null;
        try {
            Info info = forStack(weaponStack);
            return info.ids.size() >= 2 ? info : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static Info ofGun(@Nullable ResourceLocation gunId) {
        if (gunId == null) return EMPTY_INFO;
        Info cached = WEAPON_INFO_CACHE.get(gunId);
        if (cached != null) return cached;
        try {
            boolean loadedReady = !TimelessAPI.getAllClientGunIndex().isEmpty();
            if (TimelessAPI.getClientGunIndex(gunId).isPresent()) {
                ItemStack stack = GunItemBuilder.create().setId(gunId).build();
                Info resolved = stack.isEmpty() ? EMPTY_INFO : forStack(stack);
                WEAPON_INFO_CACHE.put(gunId, resolved);
                return resolved;
            }
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                loadedReady = loadedReady || LrtBridge.hasMeleeIndexes();
                ItemStack meleeStack = LrtBridge.createMeleeStack(gunId);
                if (meleeStack != null) {
                    Info resolved = forStack(meleeStack);
                    WEAPON_INFO_CACHE.put(gunId, resolved);
                    return resolved;
                }
            }
            ResourceLocation preDisp = PRELOADED_WEAPON_DISPLAY.get(gunId);
            if (preDisp != null) {
                ResourceLocation g = PRELOADED_GUN_DISPLAY_GEO.getOrDefault(preDisp, PRELOADED_MELEE_DISPLAY_GEO.get(preDisp));
                if (g != null && !NO_GEO.equals(g)) {
                    Info resolved = load(g);
                    if (!resolved.ids.isEmpty()) {
                        WEAPON_INFO_CACHE.put(gunId, resolved);
                        return resolved;
                    }
                }
            }
            if (loadedReady) {
                WEAPON_INFO_CACHE.put(gunId, EMPTY_INFO);
            }
            return EMPTY_INFO;
        } catch (Throwable t) {
            return EMPTY_INFO;
        }
    }

    public static String skinName(@Nullable ResourceLocation gunId, @Nullable String skinId) {
        if (skinId == null || skinId.isEmpty()) return "";
        return ofGun(gunId).names.getOrDefault(skinId, skinId);
    }

    public static String gunName(@Nullable ResourceLocation gunId) {
        if (gunId == null) return "";
        try {
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                String meleeName = LrtBridge.meleeLocalizedName(gunId);
                if (meleeName != null) return meleeName;
                String thrName = LrtBridge.throwableLocalizedName(gunId);
                if (thrName != null) return thrName;
            }
            return TimelessAPI.getClientGunIndex(gunId).map(index -> {
                String key = index.getName();
                if (key == null || key.isEmpty()) return gunId.toString();
                String localized = Component.translatable(key).getString();
                return localized.isEmpty() || localized.equals(key) ? gunId.toString() : localized;
            }).orElse(gunId.toString());
        } catch (Throwable t) {
            return gunId.toString();
        }
    }

    public static String nbtKeyOfGun(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) return "MeshSkin";
        try {
            return forStack(gunStack).nbtKey;
        } catch (Throwable t) {
            return "MeshSkin";
        }
    }

    @Nullable
    public static ResourceLocation skinIcon(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
        if (weaponId == null || skinId == null || skinId.isEmpty()) return null;
        return ofGun(weaponId).icons.get(skinId);
    }

    @Nullable
    public static ResourceLocation skinSlot(@Nullable ResourceLocation weaponId, @Nullable String skinId) {
        if (weaponId == null || skinId == null || skinId.isEmpty()) return null;
        return ofGun(weaponId).slots.get(skinId);
    }

    @Nullable
    public static ResourceLocation skinSlotForStack(@Nullable ItemStack weaponStack) {
        CompoundTag tag = TmlItemData.getTag(weaponStack);
        if (weaponStack == null || weaponStack.isEmpty() || tag == null) return null;
        try {
            Info info = refittable(weaponStack);
            if (info == null || info.slots.isEmpty()) return null;
            String skin = tag.getString(info.nbtKey);
            if (skin.isEmpty() || (!info.ids.isEmpty() && skin.equals(info.ids.get(0)))) return null;
            return info.slots.get(skin);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean clientResourceExists(@Nullable ResourceLocation loc) {
        if (loc == null) return false;
        Boolean cached = RESOURCE_EXISTS_CACHE.get(loc);
        if (cached != null) return cached;
        boolean exists = false;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                exists = mc.getResourceManager().getResource(loc).isPresent();
            }
        } catch (Throwable ignored) {
        }
        RESOURCE_EXISTS_CACHE.put(loc, exists);
        return exists;
    }

    @Nullable
    public static ResourceLocation weaponSlotFallback(@Nullable ResourceLocation weaponId) {
        if (weaponId == null) return null;
        try {
            if (TimelessAPI.getClientGunIndex(weaponId).isPresent()) {
                ItemStack stack = GunItemBuilder.create().setId(weaponId).build();
                if (!stack.isEmpty()) {
                    var disp = TimelessAPI.getGunDisplay(stack).orElse(null);
                    if (disp != null && disp.getSlotTexture() != null) {
                        return disp.getSlotTexture();
                    }
                }
            }
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                ResourceLocation meleeSlot = LrtBridge.meleeSlotTexture(weaponId);
                if (meleeSlot != null) return meleeSlot;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Nullable
    public static ResourceLocation normalizeTextureLocation(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String path = rl.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        String low = path.toLowerCase(Locale.ROOT);
        if (!low.endsWith(".png") && !low.endsWith(".jpg") && !low.endsWith(".jpeg")) {
            path = path + ".png";
        }
        return ResourceLocation.tryBuild(rl.getNamespace(), path);
    }

    public static void fillSkinsElement(@Nullable JsonElement skinsEl, Info info) {
        if (skinsEl == null || !skinsEl.isJsonArray()) return;
        JsonArray arr = skinsEl.getAsJsonArray();
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !o.get("id").isJsonPrimitive()) continue;
            String id = o.get("id").getAsString().trim();
            if (id.isEmpty()) continue;
            info.ids.add(id);
            info.names.put(id, o.has("name") && o.get("name").isJsonPrimitive() ? o.get("name").getAsString() : id);
            if (o.has("icon") && o.get("icon").isJsonPrimitive()) {
                ResourceLocation iconLoc = normalizeTextureLocation(o.get("icon").getAsString());
                if (iconLoc != null) info.icons.put(id, iconLoc);
            }
            if (o.has("slot") && o.get("slot").isJsonPrimitive()) {
                ResourceLocation slotLoc = normalizeTextureLocation(o.get("slot").getAsString());
                if (slotLoc != null) info.slots.put(id, slotLoc);
            }
            if (o.has("sort") && o.get("sort").isJsonPrimitive()) {
                try {
                    info.sorts.put(id, o.get("sort").getAsInt());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void fillSkinInfo(@Nullable JsonObject extras, Info info) {
        if (extras == null) return;
        if (extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()) {
            String key = extras.get("skin_nbt_key").getAsString().trim();
            if (!key.isEmpty()) info.nbtKey = key;
        }
        if (extras.has("skin_group") && extras.get("skin_group").isJsonPrimitive()) {
            info.group = extras.get("skin_group").getAsString().trim();
        }
        if (extras.has("skin_sort") && extras.get("skin_sort").isJsonPrimitive()) {
            try {
                info.weaponSort = extras.get("skin_sort").getAsInt();
            } catch (Exception ignored) {
            }
        }
        fillSkinsElement(extras.get("skins"), info);
    }

    private static Info toCachedInfo(@Nullable JsonObject extras) {
        if (extras == null) return EMPTY_INFO;
        Info info = new Info();
        try {
            fillSkinInfo(extras, info);
        } catch (RuntimeException ignored) {
        }
        return (info.ids.isEmpty() && "MeshSkin".equals(info.nbtKey)) ? EMPTY_INFO : info;
    }

    private static Info load(ResourceLocation geo) {
        Info cached = CACHE.get(geo);
        if (cached != null) return cached;
        Info preloaded = PRELOADED_GEO_SKINS.get(geo);
        if (preloaded != null) {
            CACHE.put(geo, preloaded);
            return preloaded;
        }
        Info info = EMPTY_INFO;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                Optional<Resource> res = mc.getResourceManager().getResource(geo);
                if (res.isPresent()) {
                    try (Reader r = new InputStreamReader(res.get().open(), StandardCharsets.UTF_8)) {
                        Info parsed = new Info();
                        readSkinInfo(r, parsed);
                        info = (parsed.ids.isEmpty() && "MeshSkin".equals(parsed.nbtKey)) ? EMPTY_INFO : parsed;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (info == EMPTY_INFO) {
            byte[] fallback = CharmCatalog.readTaczAssetBytes(geo);
            if (fallback != null) {
                try (Reader r = new InputStreamReader(new ByteArrayInputStream(fallback), StandardCharsets.UTF_8)) {
                    Info parsed = new Info();
                    readSkinInfo(r, parsed);
                    info = (parsed.ids.isEmpty() && "MeshSkin".equals(parsed.nbtKey)) ? EMPTY_INFO : parsed;
                } catch (Throwable ignored) {
                }
            }
        }
        Info merged = mergeAddonSkins(geo, info);
        if (merged != null) info = merged;
        CACHE.put(geo, info);
        return info;
    }

    static void readSkinInfo(Reader input, Info info) throws IOException {
        JsonReader reader = new JsonReader(input);
        reader.setLenient(true);
        JsonObject extras = null;
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName();
            if (!"extras".equals(field)) {
                reader.skipValue();
                continue;
            }
            extras = null;
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue();
                continue;
            }
            extras = new JsonObject();
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if ("skins".equals(key)
                        || "skin_nbt_key".equals(key)
                        || "skin_group".equals(key)
                        || "skin_sort".equals(key)) {
                    extras.add(key, JsonParser.parseReader(reader));
                } else {
                    reader.skipValue();
                }
            }
            reader.endObject();
        }
        reader.endObject();
        fillSkinInfo(extras, info);
    }

    @Nullable
    private static ResourceLocation geoOf(ItemStack stack, IGun gun) {
        try {
            var instance = TimelessAPI.getGunDisplay(stack).orElse(null);
            if (instance instanceof GunDisplayIdAccess access) {
                ResourceLocation geo = resolveGunDisplayGeo(access.taczmeshloader$displayId());
                if (geo != null) return geo;
            }
        } catch (Throwable ignored) {
        }
        try {
            ResourceLocation displayId = gun.getGunDisplayId(stack);
            if (displayId != null && !"tacz:default".equals(displayId.toString())) {
                return resolveGunDisplayGeo(displayId);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Nullable
    private static ResourceLocation resolveGunDisplayGeo(@Nullable ResourceLocation displayId) {
        if (displayId == null) return null;
        ResourceLocation geo = DISPLAY_GEO.get(displayId);
        if (geo != null) return NO_GEO.equals(geo) ? null : geo;
        ResourceLocation preloaded = PRELOADED_GUN_DISPLAY_GEO.get(displayId);
        if (preloaded != null) {
            DISPLAY_GEO.put(displayId, preloaded);
            return preloaded;
        }
        String model = readStringField(ResourceLocation.fromNamespaceAndPath(
                displayId.getNamespace(), "display/guns/" + displayId.getPath() + ".json"), "model");
        ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
        ResourceLocation resolved = modelId != null
                ? ResourceLocation.fromNamespaceAndPath(modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json")
                : NO_GEO;
        DISPLAY_GEO.put(displayId, resolved);
        return NO_GEO.equals(resolved) ? null : resolved;
    }

    private static Info loadGeoSkinsFromManager(ResourceManager rm, ResourceLocation geo) {
        try {
            Optional<Resource> res = rm.getResource(geo);
            if (res.isEmpty()) return EMPTY_INFO;
            try (Reader r = new InputStreamReader(res.get().open(), StandardCharsets.UTF_8)) {
                Info parsed = new Info();
                readSkinInfo(r, parsed);
                return (parsed.ids.isEmpty() && "MeshSkin".equals(parsed.nbtKey)) ? EMPTY_INFO : parsed;
            }
        } catch (Throwable ignored) {
            return EMPTY_INFO;
        }
    }

    private static void scanResourceManagerDisplays(
            ResourceManager rm,
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays
    ) {
        scanRmDisplayDir(rm, "display/guns", gunDisplays);
        scanRmDisplayDir(rm, "display/melee", meleeDisplays);
    }

    private static void scanRmDisplayDir(
            ResourceManager rm,
            String dir,
            Map<ResourceLocation, ResourceLocation> out
    ) {
        try {
            Map<ResourceLocation, Resource> found = rm.listResources(dir, rl -> rl.getPath().endsWith(".json"));
            String prefix = dir + "/";
            for (Map.Entry<ResourceLocation, Resource> e : found.entrySet()) {
                String path = e.getKey().getPath();
                if (!path.startsWith(prefix) || !path.endsWith(".json")) continue;
                String stem = path.substring(prefix.length(), path.length() - 5);
                ResourceLocation dispId = ResourceLocation.tryBuild(e.getKey().getNamespace(), stem);
                if (dispId == null) continue;
                try (InputStream is = e.getValue().open()) {
                    String model = readStringFieldFromStream(is, "model");
                    ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                    if (modelId != null) {
                        out.put(dispId, ResourceLocation.fromNamespaceAndPath(
                                modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json"));
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void scanGunpacksForIndexAndDisplays(
            Path taczDir,
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays,
            Map<ResourceLocation, ResourceLocation> weaponDisplays,
            Map<ResourceLocation, Info> geoSkins
    ) {
        if (taczDir == null || !Files.isDirectory(taczDir)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(taczDir)) {
            for (Path entry : stream) {
                try {
                    if (Files.isDirectory(entry)) {
                        scanDirPack(entry, gunDisplays, meleeDisplays, weaponDisplays, geoSkins);
                    } else if (entry.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                        scanZipPack(entry, gunDisplays, meleeDisplays, weaponDisplays, geoSkins);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void scanDirPack(
            Path packDir,
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays,
            Map<ResourceLocation, ResourceLocation> weaponDisplays,
            Map<ResourceLocation, Info> geoSkins
    ) throws IOException {
        Path assets = packDir.resolve("assets");
        if (Files.isDirectory(assets)) {
            try (DirectoryStream<Path> nsStream = Files.newDirectoryStream(assets)) {
                for (Path nsDir : nsStream) {
                    if (!Files.isDirectory(nsDir)) continue;
                    String ns = nsDir.getFileName().toString();
                    scanDisplayFolder(ns, nsDir.resolve("display/guns"), gunDisplays);
                    scanDisplayFolder(ns, nsDir.resolve("display/melee"), meleeDisplays);
                    Path geoDir = nsDir.resolve("geo_models");
                    if (Files.isDirectory(geoDir)) {
                        try (var walk = Files.walk(geoDir)) {
                            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).forEach(p -> {
                                String rel = nsDir.relativize(p).toString().replace('\\', '/');
                                ResourceLocation geoId = ResourceLocation.tryBuild(ns, rel);
                                if (geoId == null || geoSkins.containsKey(geoId)) return;
                                try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                                    Info info = new Info();
                                    readSkinInfo(r, info);
                                    if (!info.ids.isEmpty()) geoSkins.put(geoId, info);
                                } catch (Throwable ignored) {
                                }
                            });
                        }
                    }
                }
            }
        }
        Path data = packDir.resolve("data");
        if (Files.isDirectory(data)) {
            try (DirectoryStream<Path> nsStream = Files.newDirectoryStream(data)) {
                for (Path nsDir : nsStream) {
                    if (!Files.isDirectory(nsDir)) continue;
                    String ns = nsDir.getFileName().toString();
                    scanIndexFolder(ns, nsDir.resolve("index/guns"), weaponDisplays, false);
                    scanIndexFolder(ns, nsDir.resolve("index/melee"), weaponDisplays, true);
                }
            }
        }
    }

    private static void scanDisplayFolder(String ns, Path dir, Map<ResourceLocation, ResourceLocation> out) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).forEach(p -> {
                String rel = dir.relativize(p).toString().replace('\\', '/');
                String stem = rel.substring(0, rel.length() - 5);
                ResourceLocation dispId = ResourceLocation.tryBuild(ns, stem);
                if (dispId == null) return;
                try (InputStream is = Files.newInputStream(p)) {
                    String model = readStringFieldFromStream(is, "model");
                    ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                    if (modelId != null) {
                        out.putIfAbsent(dispId, ResourceLocation.fromNamespaceAndPath(
                                modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json"));
                    }
                } catch (Throwable ignored) {
                }
            });
        }
    }

    private static void scanIndexFolder(String ns, Path dir, Map<ResourceLocation, ResourceLocation> out, boolean melee) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).forEach(p -> {
                String rel = dir.relativize(p).toString().replace('\\', '/');
                String stem = rel.substring(0, rel.length() - 5);
                ResourceLocation wid = ResourceLocation.tryBuild(ns, stem);
                if (wid == null) return;
                try (InputStream is = Files.newInputStream(p)) {
                    String disp = readStringFieldFromStream(is, "display");
                    ResourceLocation dispId = disp == null ? null : ResourceLocation.tryParse(disp);
                    if (dispId != null) out.putIfAbsent(wid, dispId);
                    else if (melee) out.putIfAbsent(wid, wid);
                } catch (Throwable ignored) {
                }
            });
        }
    }

    private static void scanZipPack(
            Path zipPath,
            Map<ResourceLocation, ResourceLocation> gunDisplays,
            Map<ResourceLocation, ResourceLocation> meleeDisplays,
            Map<ResourceLocation, ResourceLocation> weaponDisplays,
            Map<ResourceLocation, Info> geoSkins
    ) {
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName().replace('\\', '/');
                if (!name.endsWith(".json")) continue;
                if (name.startsWith("assets/")) {
                    int slash = name.indexOf('/', 7);
                    if (slash < 0) continue;
                    String ns = name.substring(7, slash);
                    String rest = name.substring(slash + 1);
                    if (rest.startsWith("display/guns/")) {
                        String stem = rest.substring("display/guns/".length(), rest.length() - 5);
                        ResourceLocation dispId = ResourceLocation.tryBuild(ns, stem);
                        if (dispId != null) {
                            try (InputStream is = zf.getInputStream(ze)) {
                                String model = readStringFieldFromStream(is, "model");
                                ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                                if (modelId != null) {
                                    gunDisplays.putIfAbsent(dispId, ResourceLocation.fromNamespaceAndPath(
                                            modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json"));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    } else if (rest.startsWith("display/melee/")) {
                        String stem = rest.substring("display/melee/".length(), rest.length() - 5);
                        ResourceLocation dispId = ResourceLocation.tryBuild(ns, stem);
                        if (dispId != null) {
                            try (InputStream is = zf.getInputStream(ze)) {
                                String model = readStringFieldFromStream(is, "model");
                                ResourceLocation modelId = model == null ? null : ResourceLocation.tryParse(model);
                                if (modelId != null) {
                                    meleeDisplays.putIfAbsent(dispId, ResourceLocation.fromNamespaceAndPath(
                                            modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json"));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    } else if (rest.startsWith("geo_models/")) {
                        ResourceLocation geoId = ResourceLocation.tryBuild(ns, rest);
                        if (geoId != null && !geoSkins.containsKey(geoId)) {
                            try (Reader r = new InputStreamReader(zf.getInputStream(ze), StandardCharsets.UTF_8)) {
                                Info info = new Info();
                                readSkinInfo(r, info);
                                if (!info.ids.isEmpty()) geoSkins.put(geoId, info);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } else if (name.startsWith("data/")) {
                    int slash = name.indexOf('/', 5);
                    if (slash < 0) continue;
                    String ns = name.substring(5, slash);
                    String rest = name.substring(slash + 1);
                    boolean isGun = rest.startsWith("index/guns/");
                    boolean isMelee = rest.startsWith("index/melee/");
                    if (!isGun && !isMelee) continue;
                    String pfx = isGun ? "index/guns/" : "index/melee/";
                    String stem = rest.substring(pfx.length(), rest.length() - 5);
                    ResourceLocation wid = ResourceLocation.tryBuild(ns, stem);
                    if (wid != null) {
                        try (InputStream is = zf.getInputStream(ze)) {
                            String disp = readStringFieldFromStream(is, "display");
                            ResourceLocation dispId = disp == null ? null : ResourceLocation.tryParse(disp);
                            if (dispId != null) weaponDisplays.putIfAbsent(wid, dispId);
                            else if (isMelee) weaponDisplays.putIfAbsent(wid, wid);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Path defaultTaczDir() {
        try {
            return FMLPaths.GAMEDIR.get().resolve("tacz");
        } catch (Throwable ignored) {
            return Path.of("tacz");
        }
    }

    @Nullable
    private static String readStringField(ResourceLocation json, String field) {
        try {
            var res = Minecraft.getInstance().getResourceManager().getResource(json);
            if (res.isPresent()) {
                try (InputStream is = res.get().open()) {
                    return readStringFieldFromStream(is, field);
                }
            }
        } catch (Throwable ignored) {
        }
        byte[] bytes = CharmCatalog.readTaczAssetBytes(json);
        if (bytes != null) {
            try {
                return readStringFieldFromStream(new ByteArrayInputStream(bytes), field);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    @Nullable
    private static String readStringFieldFromStream(InputStream is, String field) throws IOException {
        byte[] bytes = is.readNBytes(2 * 1024 * 1024);
        String text = stripComments(new String(bytes, StandardCharsets.UTF_8));
        JsonReader reader = new JsonReader(new StringReaderHelper(text));
        reader.setLenient(true);
        JsonElement el = JsonParser.parseReader(reader);
        if (!el.isJsonObject()) return null;
        JsonObject root = el.getAsJsonObject();
        return root.has(field) && root.get(field).isJsonPrimitive() ? root.get(field).getAsString() : null;
    }

    private static final class StringReaderHelper extends java.io.StringReader {
        StringReaderHelper(String s) { super(s); }
    }

    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inStr = false, inLine = false, inBlock = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (inLine) {
                if (c == '\n') { inLine = false; out.append(c); }
                continue;
            }
            if (inBlock) {
                if (c == '*' && next == '/') { inBlock = false; i++; }
                continue;
            }
            if (inStr) {
                out.append(c);
                if (c == '\\') {
                    if (i + 1 < text.length()) out.append(text.charAt(++i));
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') { inStr = true; out.append(c); continue; }
            if (c == '/' && next == '/') { inLine = true; i++; continue; }
            if (c == '/' && next == '*') { inBlock = true; i++; continue; }
            out.append(c);
        }
        return out.toString();
    }

    private static final class LrtBridge {
        static void collectMeleeWeaponIds(Map<ResourceLocation, ResourceLocation> out) {
            try {
                for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                    out.putIfAbsent(index.getId(), index.getId());
                }
            } catch (Throwable ignored) {
            }
        }

        @Nullable
        static ResourceLocation meleeSlotTexture(ResourceLocation weaponId) {
            try {
                for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                    if (weaponId.equals(index.getId())) {
                        var disp = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(index.createItemStack()).orElse(null);
                        return disp != null ? disp.getSlotTexture() : null;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        @Nullable
        static ResourceLocation directMeleeModelGeo(ItemStack stack) {
            try {
                var display = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
                if (display != null && display.getModel() instanceof LrPolyMeshModel model) {
                    return model.geoLocation();
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        @Nullable
        static ResourceLocation meleeDisplayLookupId(ItemStack stack) {
            try {
                var display = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
                ResourceLocation lookupId = display != null && display.getId() != null ? display.getId() : null;
                if (lookupId == null) {
                    var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                    if (melee != null) {
                        ResourceLocation dispId = melee.getDisplayId(stack);
                        if (dispId != null && !me.xjqsh.lrtactical.api.item.IMeleeWeapon.EMPTY.equals(dispId)) {
                            lookupId = dispId;
                        }
                    }
                    if (lookupId == null) {
                        lookupId = SkinWeapon.id(stack);
                    }
                }
                return lookupId;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static boolean hasMeleeIndexes() {
            try {
                return !me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes().isEmpty();
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Nullable
        static ItemStack createMeleeStack(ResourceLocation gunId) {
            try {
                for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                    if (gunId.equals(index.getId())) {
                        return index.createItemStack();
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        @Nullable
        static String meleeLocalizedName(ResourceLocation gunId) {
            try {
                for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeIndexes()) {
                    if (gunId.equals(index.getId())) {
                        return Component.translatable(index.getName()).getString();
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        @Nullable
        static String throwableLocalizedName(ResourceLocation id) {
            try {
                for (var index : me.xjqsh.lrtactical.api.LrTacticalAPI.getThrowableIndexes()) {
                    if (id.equals(index.getId())) {
                        return Component.translatable(index.getDescriptionId()).getString();
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }
}
