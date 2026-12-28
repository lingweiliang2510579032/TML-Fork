package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.client.GunDisplayIdAccess;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.TmlGunpackScanner;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.util.TmlDebug;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Common-safe registry for Kill Icon definitions ({@code tml/killicons/*.json})
 * and weapon/display/geo {@code killicon_slot} bindings.
 * Delegates {@code <gameDir>/tacz/*} scanning to {@link TmlGunpackScanner} and prepares
 * client overlays off-thread via {@link SimplePreparableReloadListener}.
 */
public final class KillIconRegistry {

    public static final String KILLICON_DIR = "tml/killicons";
    public static final String NBT_KILLICON_OVERRIDE = "TmlKillIconId";

    private static final Logger LOG = LogManager.getLogger("TmlKillIcon");
    private static final String JSON_EXT = ".json";
    private static final int MAX_META_BYTES = 2 * 1024 * 1024;
    private static final String PREFIX = KILLICON_DIR + "/";

    private static volatile Map<ResourceLocation, KillIconDefinition> gunpackDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillIconDefinition> datapackDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillIconDefinition> clientOverlayDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, ResourceLocation> weaponToDisplay = Collections.emptyMap();
    private static volatile Set<ResourceLocation> weaponSlotSupport = Collections.emptySet();
    private static volatile Set<ResourceLocation> displaySlotSupport = Collections.emptySet();
    private static volatile Set<ResourceLocation> clientOverlayDisplaySlotSupport = Collections.emptySet();
    private static final Map<ResourceLocation, KillIconDefinition> testInjectedDefinitions = new ConcurrentHashMap<>();
    private static final Set<ResourceLocation> testSlotSupport = ConcurrentHashMap.newKeySet();
    private static final Map<ResourceLocation, Boolean> CLIENT_GEO_SLOT_CACHE = new ConcurrentHashMap<>();

    private KillIconRegistry() {}

    public static void clearAll() {
        gunpackDefinitions = Collections.emptyMap();
        datapackDefinitions = Collections.emptyMap();
        clientOverlayDefinitions = Collections.emptyMap();
        weaponToDisplay = Collections.emptyMap();
        weaponSlotSupport = Collections.emptySet();
        displaySlotSupport = Collections.emptySet();
        clientOverlayDisplaySlotSupport = Collections.emptySet();
        testInjectedDefinitions.clear();
        testSlotSupport.clear();
        CLIENT_GEO_SLOT_CACHE.clear();
    }

    public static void clearServerDatapacks() {
        datapackDefinitions = Collections.emptyMap();
    }

    public static void registerForTest(KillIconDefinition def) {
        if (def != null) testInjectedDefinitions.put(def.id, def);
    }

    public static void registerTestSlotSupport(@Nullable ResourceLocation weaponId) {
        if (weaponId != null) testSlotSupport.add(weaponId);
    }

    public static boolean isTestOverrideAllowed(@Nullable String nbtOverrideIconId) {
        if (nbtOverrideIconId == null || nbtOverrideIconId.isBlank()) return false;
        ResourceLocation id = ResourceLocation.tryParse(nbtOverrideIconId.trim());
        return id != null && testInjectedDefinitions.containsKey(id);
    }

    public static boolean supportsKillIconSlot(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        if (weaponId != null && (testSlotSupport.contains(weaponId) || weaponSlotSupport.contains(weaponId))) {
            return true;
        }
        ResourceLocation effectiveDisp = displayId;
        if (effectiveDisp == null || "tacz:default".equals(effectiveDisp.toString())) {
            effectiveDisp = weaponId != null ? weaponToDisplay.get(weaponId) : null;
        }
        return effectiveDisp != null
                && (clientOverlayDisplaySlotSupport.contains(effectiveDisp) || displaySlotSupport.contains(effectiveDisp));
    }

    public static boolean supportsKillIconSlotClient(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || FMLEnvironment.dist != Dist.CLIENT) return false;
        return ClientSlotLookup.supports(stack);
    }

    @Nullable
    public static KillIconDefinition getDefinition(@Nullable ResourceLocation id) {
        if (id == null) return null;
        KillIconDefinition test = testInjectedDefinitions.get(id);
        if (test != null) return test;
        KillIconDefinition client = clientOverlayDefinitions.get(id);
        if (client != null) return client;
        KillIconDefinition data = datapackDefinitions.get(id);
        if (data != null) return data;
        return gunpackDefinitions.get(id);
    }

    public static Map<ResourceLocation, KillIconDefinition> allDefinitions() {
        Map<ResourceLocation, KillIconDefinition> merged = new LinkedHashMap<>(gunpackDefinitions);
        merged.putAll(datapackDefinitions);
        merged.putAll(clientOverlayDefinitions);
        merged.putAll(testInjectedDefinitions);
        return Collections.unmodifiableMap(merged);
    }

    public static void reloadFromGunpacks() {
        try {
            Path taczDir = FMLPaths.GAMEDIR.get().resolve("tacz");
            reloadFromDirectory(taczDir);
        } catch (Throwable t) {
            LOG.warn("[KillIcon] Failed to resolve gameDir/tacz directory: {}", t.toString());
        }
    }

    public static void reloadFromDirectory(Path taczDir) {
        ScanAccumulator acc = new ScanAccumulator();
        if (taczDir == null || !Files.isDirectory(taczDir, LinkOption.NOFOLLOW_LINKS)) {
            applyGunpackScan(acc);
            return;
        }
        TmlGunpackScanner.DirectorySnapshot snapshot = TmlGunpackScanner.scanDirectory(taczDir);
        for (TmlGunpackScanner.PackSnapshot pack : snapshot.packsByName) {
            if (!pack.modDependenciesSatisfied) continue;
            for (Map.Entry<ResourceLocation, String> e : pack.killIconJsons.entrySet()) {
                KillIconDefinition def = KillIconDefinition.parse(e.getKey(), e.getValue());
                if (def != null) acc.definitions.put(e.getKey(), def);
            }
            for (Map.Entry<ResourceLocation, String> e : pack.displayJsons.entrySet()) {
                DisplayEntry disp = parseDisplayJson(e.getValue());
                if (disp != null) acc.displays.put(e.getKey(), disp);
            }
            for (Map.Entry<ResourceLocation, String> e : pack.throwableDisplayJsons.entrySet()) {
                DisplayEntry disp = parseDisplayJson(e.getValue());
                if (disp != null) acc.displays.putIfAbsent(e.getKey(), disp);
            }
            for (TmlGunpackScanner.IndexJsonEntry idx : pack.indexEntries.values()) {
                ResourceLocation dispId = parseIndexDisplayId(idx.rawJson());
                if (dispId != null) {
                    acc.weaponToDisplay.put(idx.weaponId(), dispId);
                } else if (idx.melee()) {
                    acc.weaponToDisplay.put(idx.weaponId(), idx.weaponId());
                }
            }
            for (Map.Entry<ResourceLocation, String> thrIdx : pack.throwableIndexJsons.entrySet()) {
                ResourceLocation dispId = parseIndexDisplayId(thrIdx.getValue());
                acc.weaponToDisplay.putIfAbsent(thrIdx.getKey(), dispId != null ? dispId : thrIdx.getKey());
            }
            for (Map.Entry<ResourceLocation, JsonObject> geoEntry : pack.geoExtras.entrySet()) {
                if (parseGeoSlotSupportObject(geoEntry.getValue())) {
                    acc.geoSlotSupport.put(geoEntry.getKey(), Boolean.TRUE);
                }
            }
        }
        applyGunpackScan(acc);
        if (TmlDebug.ENABLED) {
            LOG.info("[KillIcon] Loaded {} definitions, {} slot displays, {} slot weapons from gunpacks",
                    gunpackDefinitions.size(), displaySlotSupport.size(), weaponSlotSupport.size());
        }
    }

    public static void reloadServerDatapack(ResourceManager manager) {
        if (manager == null) return;
        Map<ResourceLocation, KillIconDefinition> next = scanResourceDefinitions(manager);
        datapackDefinitions = Collections.unmodifiableMap(next);
        if (TmlDebug.ENABLED) {
            LOG.info("[KillIcon] Loaded {} server datapack killicon definitions", next.size());
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static PreparableReloadListener createClientReloadListener() {
        return new SimplePreparableReloadListener<PreparedClientOverlay>() {
            @Override
            protected PreparedClientOverlay prepare(ResourceManager manager, ProfilerFiller profiler) {
                Map<ResourceLocation, KillIconDefinition> defs = scanResourceDefinitions(manager);
                Set<ResourceLocation> dispSlots = scanClientDisplays(manager);
                return new PreparedClientOverlay(
                        Collections.unmodifiableMap(defs),
                        Collections.unmodifiableSet(dispSlots)
                );
            }

            @Override
            protected void apply(PreparedClientOverlay prepared, ResourceManager manager, ProfilerFiller profiler) {
                CLIENT_GEO_SLOT_CACHE.clear();
                KillIconCardItem.clearClientIconCache();
                KillIconHudOverlay.clear();
                clientOverlayDefinitions = prepared.definitions;
                clientOverlayDisplaySlotSupport = prepared.slotSupport;
                if (TmlDebug.ENABLED) {
                    LOG.info("[KillIcon] Client overlay loaded {} definitions, {} slot displays",
                            prepared.definitions.size(), prepared.slotSupport.size());
                }
            }
        };
    }

    private static Map<ResourceLocation, KillIconDefinition> scanResourceDefinitions(ResourceManager manager) {
        Map<ResourceLocation, KillIconDefinition> out = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> found;
        try {
            found = manager.listResources(KILLICON_DIR, rl -> rl.getPath().endsWith(JSON_EXT));
        } catch (Throwable t) {
            LOG.warn("[KillIcon] Failed listing resources under {}: {}", KILLICON_DIR, t.toString());
            return out;
        }
        List<Map.Entry<ResourceLocation, Resource>> entries = new ArrayList<>(found.entrySet());
        entries.sort(Comparator.comparing(e -> e.getKey().toString()));
        for (Map.Entry<ResourceLocation, Resource> entry : entries) {
            ResourceLocation fileId = entry.getKey();
            ResourceLocation defId = toKillIconId(fileId);
            if (defId == null) continue;
            try (InputStream is = entry.getValue().open()) {
                String raw = TmlGunpackScanner.readBoundedUtf8(is, MAX_META_BYTES);
                if (raw == null) continue;
                KillIconDefinition parsed = KillIconDefinition.parse(defId, raw);
                if (parsed != null) out.put(defId, parsed);
            } catch (Throwable t) {
                LOG.warn("[KillIcon] Invalid killicon JSON {}: {}", fileId, t.toString());
            }
        }
        return out;
    }

    @OnlyIn(Dist.CLIENT)
    private static Set<ResourceLocation> scanClientDisplays(ResourceManager manager) {
        Map<ResourceLocation, Boolean> geoCache = new HashMap<>();
        Set<ResourceLocation> slotSupport = new LinkedHashSet<>();
        for (String sub : new String[]{"display/guns", "display/melee", "display/throwable"}) {
            Map<ResourceLocation, Resource> displays;
            try {
                displays = manager.listResources(sub, rl -> rl.getPath().endsWith(JSON_EXT));
            } catch (Throwable ignored) {
                continue;
            }
            for (Map.Entry<ResourceLocation, Resource> entry : displays.entrySet()) {
                ResourceLocation dispId = stripDisplayPrefix(entry.getKey(), sub);
                if (dispId == null) continue;
                try (InputStream is = entry.getValue().open()) {
                    String raw = TmlGunpackScanner.readBoundedUtf8(is, MAX_META_BYTES);
                    if (raw == null) continue;
                    DisplayEntry disp = parseDisplayJson(raw);
                    if (disp == null) continue;
                    if (resolveDisplaySlotSupport(disp, geoPath ->
                            geoCache.computeIfAbsent(geoPath, p -> readGeoSlotSupportFromManager(manager, p)))) {
                        slotSupport.add(dispId);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return slotSupport;
    }

    @OnlyIn(Dist.CLIENT)
    private static boolean readGeoSlotSupportFromManager(ResourceManager manager, ResourceLocation geoPath) {
        Optional<Resource> res = manager.getResource(geoPath);
        if (res.isEmpty()) return false;
        try (InputStream is = res.get().open()) {
            return parseGeoSlotSupportStreaming(is);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void applyGunpackScan(ScanAccumulator acc) {
        Set<ResourceLocation> nextDisplaySlotSupport = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, DisplayEntry> e : acc.displays.entrySet()) {
            if (resolveDisplaySlotSupport(e.getValue(), path -> acc.geoSlotSupport.getOrDefault(path, false))) {
                nextDisplaySlotSupport.add(e.getKey());
            }
        }
        Set<ResourceLocation> nextWeaponSlotSupport = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, ResourceLocation> e : acc.weaponToDisplay.entrySet()) {
            if (nextDisplaySlotSupport.contains(e.getValue())) {
                nextWeaponSlotSupport.add(e.getKey());
            }
        }
        gunpackDefinitions = Collections.unmodifiableMap(acc.definitions);
        weaponToDisplay = Collections.unmodifiableMap(new LinkedHashMap<>(acc.weaponToDisplay));
        displaySlotSupport = Collections.unmodifiableSet(nextDisplaySlotSupport);
        weaponSlotSupport = Collections.unmodifiableSet(nextWeaponSlotSupport);
    }

    private static boolean resolveDisplaySlotSupport(
            DisplayEntry disp,
            java.util.function.Function<ResourceLocation, Boolean> geoLookup) {
        if (disp.explicitSlot != null) {
            return disp.explicitSlot;
        }
        if (disp.modelId == null) return false;
        ResourceLocation geoPath = KillFxDefinition.normalizeWeaponGeoPath(disp.modelId);
        return geoPath != null && Boolean.TRUE.equals(geoLookup.apply(geoPath));
    }

    @Nullable
    private static ResourceLocation parseIndexDisplayId(String rawJson) {
        JsonObject obj = parseLenientObject(rawJson);
        if (obj == null || !obj.has("display")) return null;
        JsonElement el = obj.get("display");
        return (el != null && el.isJsonPrimitive()) ? ResourceLocation.tryParse(el.getAsString().trim()) : null;
    }

    @Nullable
    private static DisplayEntry parseDisplayJson(String rawJson) {
        JsonObject obj = parseLenientObject(rawJson);
        if (obj == null) return null;
        ResourceLocation modelId = null;
        if (obj.has("model") && obj.get("model").isJsonPrimitive()) {
            modelId = ResourceLocation.tryParse(obj.get("model").getAsString().trim());
        }
        Boolean explicitSlot = null;
        if (obj.has("killicon_slot")) {
            explicitSlot = parseSlotFlag(obj.get("killicon_slot"));
        } else if (obj.has("killicon")) {
            explicitSlot = parseSlotFlag(obj.get("killicon"));
        }
        if (modelId == null && explicitSlot == null) return null;
        return new DisplayEntry(modelId, explicitSlot);
    }

    @Nullable
    private static Boolean parseSlotFlag(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive()) {
            if (el.getAsJsonPrimitive().isBoolean()) return el.getAsBoolean();
            if (el.getAsJsonPrimitive().isString()) {
                String s = el.getAsString().trim().toLowerCase(Locale.ROOT);
                if (s.isEmpty()) return null;
                if ("false".equals(s) || "none".equals(s) || "disabled".equals(s)) return Boolean.FALSE;
                return Boolean.TRUE;
            }
        }
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("enabled") && o.get("enabled").isJsonPrimitive() && o.get("enabled").getAsJsonPrimitive().isBoolean()) {
                return o.get("enabled").getAsBoolean();
            }
            return Boolean.TRUE;
        }
        return null;
    }

    static boolean parseGeoSlotSupportObject(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("killicon_slot")) return false;
        return Boolean.TRUE.equals(parseSlotFlag(extras.get("killicon_slot")));
    }

    static boolean parseGeoSlotSupportStreaming(InputStream is) throws IOException {
        return parseGeoSlotSupportObject(TmlGunpackScanner.extractGeoExtras(is));
    }

    @Nullable
    private static JsonObject parseLenientObject(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return null;
        try {
            String clean = KillFxDefinition.stripJsonComments(rawJson);
            JsonReader reader = new JsonReader(new StringReader(clean));
            reader.setLenient(true);
            JsonElement el = JsonParser.parseReader(reader);
            return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static ResourceLocation toKillIconId(ResourceLocation resourceFileId) {
        String path = resourceFileId.getPath();
        if (!path.startsWith(PREFIX) || !path.endsWith(JSON_EXT)) return null;
        String stem = path.substring(PREFIX.length(), path.length() - JSON_EXT.length());
        return stem.isEmpty() ? null : ResourceLocation.tryBuild(resourceFileId.getNamespace(), stem);
    }

    @Nullable
    private static ResourceLocation stripDisplayPrefix(ResourceLocation fileId, String dir) {
        String prefix = dir + "/";
        String path = fileId.getPath();
        if (!path.startsWith(prefix) || !path.endsWith(JSON_EXT)) return null;
        String stem = path.substring(prefix.length(), path.length() - JSON_EXT.length());
        return stem.isEmpty() ? null : ResourceLocation.tryBuild(fileId.getNamespace(), stem);
    }

    private record DisplayEntry(@Nullable ResourceLocation modelId, @Nullable Boolean explicitSlot) {}

    private record PreparedClientOverlay(
            Map<ResourceLocation, KillIconDefinition> definitions,
            Set<ResourceLocation> slotSupport) {}

    private static final class ScanAccumulator {
        final Map<ResourceLocation, KillIconDefinition> definitions = new LinkedHashMap<>();
        final Map<ResourceLocation, ResourceLocation> weaponToDisplay = new LinkedHashMap<>();
        final Map<ResourceLocation, DisplayEntry> displays = new LinkedHashMap<>();
        final Map<ResourceLocation, Boolean> geoSlotSupport = new LinkedHashMap<>();
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientSlotLookup {
        private ClientSlotLookup() {}

        static boolean supports(ItemStack stack) {
            ResourceLocation weaponId = SkinWeapon.killIconWeaponId(stack);
            ResourceLocation displayId = resolveClientDisplayId(stack);
            if (supportsKillIconSlot(weaponId, displayId)) {
                return true;
            }
            ResourceLocation geo = SkinWeapon.isThrowable(stack)
                    ? resolveThrowableGeo(stack, weaponId, displayId)
                    : GunSkinCatalog.geoOfStack(stack);
            if (geo == null) return false;
            return CLIENT_GEO_SLOT_CACHE.computeIfAbsent(geo, ClientSlotLookup::readGeoSupportsSlot);
        }

        @Nullable
        private static ResourceLocation resolveThrowableGeo(
                ItemStack stack,
                @Nullable ResourceLocation weaponId,
                @Nullable ResourceLocation displayId
        ) {
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                ResourceLocation direct = LrtBridge.directThrowableModelGeo(stack);
                if (direct != null) return direct;
            }
            ResourceLocation lookupId = displayId != null ? displayId : weaponId;
            if (lookupId == null) return null;
            ResourceLocation dispLoc = new ResourceLocation(
                    lookupId.getNamespace(), "display/throwable/" + lookupId.getPath() + ".json");
            byte[] bytes = CharmCatalog.readTaczAssetBytes(dispLoc);
            if (bytes != null) {
                DisplayEntry disp = parseDisplayJson(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                if (disp != null && disp.modelId != null) {
                    return KillFxDefinition.normalizeWeaponGeoPath(disp.modelId);
                }
            }
            return null;
        }

        @Nullable
        private static ResourceLocation resolveClientDisplayId(ItemStack stack) {
            IGun gun = IGun.getIGunOrNull(stack);
            if (gun != null) {
                try {
                    var disp = TimelessAPI.getGunDisplay(stack).orElse(null);
                    if (disp instanceof GunDisplayIdAccess access) {
                        ResourceLocation resolved = access.taczmeshloader$displayId();
                        if (resolved != null) return resolved;
                    }
                } catch (Throwable ignored) {
                }
                return gun.getGunDisplayId(stack);
            }
            if (ModList.get() != null && ModList.get().isLoaded("lrtactical")) {
                return LrtBridge.resolveDisplayId(stack);
            }
            return null;
        }

        private static final class LrtBridge {
            @Nullable
            static ResourceLocation resolveDisplayId(ItemStack stack) {
                var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                if (melee != null) {
                    ResourceLocation id = melee.getDisplayId(stack);
                    if (id != null && !me.xjqsh.lrtactical.api.item.IMeleeWeapon.EMPTY.equals(id)) {
                        return id;
                    }
                }
                var thr = me.xjqsh.lrtactical.api.item.IThrowable.of(stack);
                if (thr != null) {
                    ResourceLocation id = thr.getDisplayId(stack);
                    if (id != null && !me.xjqsh.lrtactical.api.item.IThrowable.EMPTY.equals(id)) {
                        return id;
                    }
                    return thr.getId(stack);
                }
                return null;
            }

            @Nullable
            static ResourceLocation directThrowableModelGeo(ItemStack stack) {
                var display = me.xjqsh.lrtactical.api.LrTacticalAPI.getThrowableDisplay(stack).orElse(null);
                if (display != null && display.getModel() instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel model) {
                    return model.geoLocation();
                }
                return null;
            }
        }

        private static boolean readGeoSupportsSlot(ResourceLocation geoLoc) {
            try {
                Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(geoLoc);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open()) {
                        return parseGeoSlotSupportStreaming(is);
                    }
                }
            } catch (Throwable ignored) {
            }
            byte[] fallback = CharmCatalog.readTaczAssetBytes(geoLoc);
            if (fallback != null) {
                try (InputStream is = new ByteArrayInputStream(fallback)) {
                    return parseGeoSlotSupportStreaming(is);
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
    }
}
