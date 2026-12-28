package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.client.TmlGunpackScanner;
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.util.TmlDebug;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dual-side registry for generic weapon charms &amp; dolls ({@code tml/charms/*.json}).
 *
 * <p>Supports universal charm mounting on any TaCZ gun or LRTactical melee weapon by
 * default (unless {@code extras.charm_socket.disabled == true} is explicitly declared),
 * while preserving {@link #hasExplicitSocket} queries for diagnostics.</p>
 */
@Mod.EventBusSubscriber(modid = TacZMeshLoaderMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CharmCatalog {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String CHARM_FOLDER = "tml/charms";
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ASSET_BYTES = 16 * 1024 * 1024;

    private static volatile Map<ResourceLocation, CharmDefinition> commonRegistry = Collections.emptyMap();
    private static volatile Map<ResourceLocation, CharmDefinition> clientRegistry = Collections.emptyMap();
    private static volatile Path cachedPacksRoot = null;
    private static volatile Set<ResourceLocation> charmSupportedWeapons = Collections.emptySet();
    private static volatile Set<ResourceLocation> charmSupportedDisplays = Collections.emptySet();
    private static volatile Set<ResourceLocation> clientCharmSupportedDisplays = Collections.emptySet();
    private static volatile Set<ResourceLocation> disabledWeapons = Collections.emptySet();
    private static volatile Set<ResourceLocation> disabledDisplays = Collections.emptySet();
    private static volatile Set<ResourceLocation> clientDisabledDisplays = Collections.emptySet();
    private static volatile Map<ResourceLocation, ResourceLocation> weaponToDisplayMap = Collections.emptyMap();
    private static final Set<ResourceLocation> testCharmSlotSupport = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> testCharmSlotDisabled = ConcurrentHashMap.newKeySet();
    private static volatile boolean commonLoaded = false;
    private static volatile boolean clientLoaded = false;
    private static final Object INIT_LOCK = new Object();

    private CharmCatalog() {}

    @SubscribeEvent
    public static void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener((ResourceManagerReloadListener) CharmCatalog::reloadCommon);
    }

    @Mod.EventBusSubscriber(modid = TacZMeshLoaderMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class ClientEvents {
        private ClientEvents() {}

        @SubscribeEvent
        public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener(new SimplePreparableReloadListener<PreparedClientReload>() {
                @Override
                protected PreparedClientReload prepare(ResourceManager rm, ProfilerFiller profiler) {
                    PreparedGunpackScan gpScan = prepareGunpackScan(defaultTaczDir());
                    Map<ResourceLocation, CharmDefinition> defs = new LinkedHashMap<>(gpScan.definitions);
                    layerFromResourceManager(rm, defs);
                    ClientDisplayScan clientDisplayScan = scanClientCharmDisplays(rm);
                    return new PreparedClientReload(
                            gpScan,
                            Collections.unmodifiableMap(sortByKey(defs)),
                            Collections.unmodifiableSet(clientDisplayScan.supported()),
                            Collections.unmodifiableSet(clientDisplayScan.disabled())
                    );
                }

                @Override
                protected void apply(PreparedClientReload prepared, ResourceManager rm, ProfilerFiller profiler) {
                    commitGunpackScan(prepared.gunpackScan);
                    clientRegistry = prepared.definitions;
                    clientCharmSupportedDisplays = prepared.clientDisplaySlots;
                    clientDisabledDisplays = prepared.clientDisabledDisplays;
                    clientLoaded = true;
                    CharmSocketConfig.clearCache();
                    CharmRenderer.clearCaches();
                    WeaponCharmItem.clearClientIconCache();
                    if (TmlDebug.ENABLED) {
                        LOGGER.info("[TML CharmCatalog] Client charm catalog loaded: {} entries, {} client slot displays",
                                clientRegistry.size(), clientCharmSupportedDisplays.size());
                    }
                }
            });
        }
    }

    public static boolean exists(@Nullable ResourceLocation id) {
        return get(id) != null;
    }

    public static void registerTestSlotSupport(@Nullable ResourceLocation weaponId) {
        if (weaponId != null) {
            testCharmSlotDisabled.remove(weaponId);
            testCharmSlotSupport.add(weaponId);
        }
    }

    public static void registerTestSlotDisabled(@Nullable ResourceLocation weaponId) {
        if (weaponId != null) {
            testCharmSlotSupport.remove(weaponId);
            testCharmSlotDisabled.add(weaponId);
        }
    }

    public static void clearTestSlotSupport() {
        testCharmSlotSupport.clear();
        testCharmSlotDisabled.clear();
    }

    /**
     * Universal charm slot check: returns {@code true} for any valid weapon unless
     * {@code extras.charm_socket.disabled == true} is explicitly declared.
     */
    public static boolean supportsCharmSlot(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        ensureInitialized();
        if (weaponId == null) {
            return false;
        }
        if (testCharmSlotDisabled.contains(weaponId) || disabledWeapons.contains(weaponId)) {
            return false;
        }
        ResourceLocation effectiveDisp = displayId;
        if (effectiveDisp == null || "tacz:default".equals(effectiveDisp.toString())) {
            effectiveDisp = weaponToDisplayMap.get(weaponId);
        }
        if (effectiveDisp != null
                && (clientDisabledDisplays.contains(effectiveDisp) || disabledDisplays.contains(effectiveDisp))) {
            return false;
        }
        return true;
    }

    /** Returns {@code true} only if this weapon/display explicitly declared a {@code charm_socket}. */
    public static boolean hasExplicitSocket(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        ensureInitialized();
        if (weaponId != null && (testCharmSlotSupport.contains(weaponId) || charmSupportedWeapons.contains(weaponId))) {
            return true;
        }
        ResourceLocation effectiveDisp = displayId;
        if (effectiveDisp == null || "tacz:default".equals(effectiveDisp.toString())) {
            effectiveDisp = weaponId != null ? weaponToDisplayMap.get(weaponId) : null;
        }
        return effectiveDisp != null
                && (clientCharmSupportedDisplays.contains(effectiveDisp) || charmSupportedDisplays.contains(effectiveDisp));
    }

    @Nullable
    public static CharmDefinition get(@Nullable ResourceLocation id) {
        if (id == null) return null;
        ensureInitialized();
        if (FMLEnvironment.dist == Dist.CLIENT && clientLoaded) {
            CharmDefinition def = clientRegistry.get(id);
            if (def != null) return def;
        }
        return commonRegistry.get(id);
    }

    public static Collection<CharmDefinition> all() {
        ensureInitialized();
        if (FMLEnvironment.dist == Dist.CLIENT && clientLoaded) {
            if (clientRegistry.isEmpty()) return commonRegistry.values();
            if (commonRegistry.isEmpty()) return clientRegistry.values();
            Map<ResourceLocation, CharmDefinition> merged = new LinkedHashMap<>(commonRegistry);
            merged.putAll(clientRegistry);
            return Collections.unmodifiableCollection(merged.values());
        }
        return commonRegistry.values();
    }

    public static void ensureInitialized() {
        if (commonLoaded || cachedPacksRoot != null) return;
        synchronized (INIT_LOCK) {
            if (!commonLoaded && cachedPacksRoot == null) {
                Map<ResourceLocation, CharmDefinition> map = scanGunpacks(defaultTaczDir());
                commonRegistry = Collections.unmodifiableMap(sortByKey(map));
                commonLoaded = true;
            }
        }
    }

    public static void reloadCommon(@Nullable ResourceManager rm) {
        Map<ResourceLocation, CharmDefinition> map = scanGunpacks(defaultTaczDir());
        if (rm != null) {
            layerFromResourceManager(rm, map);
        }
        commonRegistry = Collections.unmodifiableMap(sortByKey(map));
        commonLoaded = true;
        if (TmlDebug.ENABLED) {
            LOGGER.info("[TML CharmCatalog] Server/common charm catalog loaded: {} entries", commonRegistry.size());
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static void reloadClient(@Nullable ResourceManager rm) {
        Map<ResourceLocation, CharmDefinition> map = scanGunpacks(defaultTaczDir());
        Set<ResourceLocation> clientDisplaySlots = Collections.emptySet();
        Set<ResourceLocation> clientDisabled = Collections.emptySet();
        if (rm != null) {
            layerFromResourceManager(rm, map);
            ClientDisplayScan scan = scanClientCharmDisplays(rm);
            clientDisplaySlots = scan.supported();
            clientDisabled = scan.disabled();
        }
        clientRegistry = Collections.unmodifiableMap(sortByKey(map));
        clientCharmSupportedDisplays = Collections.unmodifiableSet(clientDisplaySlots);
        clientDisabledDisplays = Collections.unmodifiableSet(clientDisabled);
        clientLoaded = true;
        CharmSocketConfig.clearCache();
        CharmRenderer.clearCaches();
        WeaponCharmItem.clearClientIconCache();
        if (TmlDebug.ENABLED) {
            LOGGER.info("[TML CharmCatalog] Client charm catalog loaded: {} entries, {} client slot displays",
                    clientRegistry.size(), clientCharmSupportedDisplays.size());
        }
    }

    /** Replaces common catalog entries directly (intended for headless unit tests). */
    public static void setTestDefinitions(Collection<CharmDefinition> defs) {
        Map<ResourceLocation, CharmDefinition> map = new LinkedHashMap<>();
        if (defs != null) {
            for (CharmDefinition def : defs) {
                if (def != null && def.id() != null) {
                    map.put(def.id(), def);
                }
            }
        }
        commonRegistry = Collections.unmodifiableMap(sortByKey(map));
        commonLoaded = true;
        clientRegistry = Collections.emptyMap();
        clientLoaded = false;
    }

    @Nullable
    public static Path defaultTaczDir() {
        try {
            return FMLPaths.GAMEDIR.get().resolve("tacz");
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Map<ResourceLocation, CharmDefinition> scanGunpacks(@Nullable Path taczDir) {
        PreparedGunpackScan prepared = prepareGunpackScan(taczDir);
        commitGunpackScan(prepared);
        return prepared.definitions;
    }

    private static PreparedGunpackScan prepareGunpackScan(@Nullable Path taczDir) {
        ScanAcc acc = new ScanAcc();
        if (taczDir == null || !Files.isDirectory(taczDir) || Files.isSymbolicLink(taczDir)) {
            return buildPreparedScan(null, acc);
        }

        TmlGunpackScanner.DirectorySnapshot snapshot = TmlGunpackScanner.scanDirectory(taczDir);
        for (TmlGunpackScanner.PackSnapshot pack : snapshot.packsTopological) {
            if (pack.isZip && !pack.fileName.endsWith(".zip")) {
                continue;
            }
            for (Map.Entry<ResourceLocation, String> e : pack.charmJsons.entrySet()) {
                try {
                    CharmDefinition def = CharmDefinition.parse(e.getKey(), e.getValue());
                    if (def != null) acc.definitions.put(e.getKey(), def);
                } catch (Exception ignored) {
                }
            }
            for (Map.Entry<ResourceLocation, String> e : pack.displayJsons.entrySet()) {
                DisplaySocketInfo info = parseDisplaySocketInfo(e.getValue());
                if (info != null) {
                    if (info.disabled) acc.directDisabledDisplays.add(e.getKey());
                    else if (info.directCharmSocket) acc.directDisplayCharmSlots.add(e.getKey());
                    if (info.geoPath != null) acc.displayToGeo.put(e.getKey(), info.geoPath);
                }
            }
            for (TmlGunpackScanner.IndexJsonEntry idx : pack.indexEntries.values()) {
                ResourceLocation dispId = parseIndexDisplay(idx.rawJson());
                if (idx.melee()) {
                    acc.weaponToDisplay.put(idx.weaponId(), dispId != null ? dispId : idx.weaponId());
                } else if (dispId != null) {
                    acc.weaponToDisplay.put(idx.weaponId(), dispId);
                }
            }
            for (Map.Entry<ResourceLocation, JsonObject> geoEntry : pack.geoExtras.entrySet()) {
                if (!geoEntry.getKey().getPath().startsWith("geo_models/")) continue;
                if (isCharmDisabledInExtras(geoEntry.getValue())) {
                    acc.disabledGeos.add(geoEntry.getKey());
                } else if (hasCharmSocketInExtras(geoEntry.getValue())) {
                    acc.socketedGeos.add(geoEntry.getKey());
                }
            }
        }
        return buildPreparedScan(snapshot.root, acc);
    }

    private static PreparedGunpackScan buildPreparedScan(@Nullable Path root, ScanAcc acc) {
        Set<ResourceLocation> dispDisabled = new LinkedHashSet<>(acc.directDisabledDisplays);
        for (Map.Entry<ResourceLocation, ResourceLocation> e : acc.displayToGeo.entrySet()) {
            if (acc.disabledGeos.contains(e.getValue())) {
                dispDisabled.add(e.getKey());
            }
        }
        Set<ResourceLocation> dispSupport = new LinkedHashSet<>(acc.directDisplayCharmSlots);
        for (Map.Entry<ResourceLocation, ResourceLocation> e : acc.displayToGeo.entrySet()) {
            if (!dispDisabled.contains(e.getKey()) && acc.socketedGeos.contains(e.getValue())) {
                dispSupport.add(e.getKey());
            }
        }
        dispSupport.removeAll(dispDisabled);

        Set<ResourceLocation> weaponDisabled = new LinkedHashSet<>();
        Set<ResourceLocation> weaponSupport = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, ResourceLocation> e : acc.weaponToDisplay.entrySet()) {
            if (dispDisabled.contains(e.getValue())) {
                weaponDisabled.add(e.getKey());
            } else if (dispSupport.contains(e.getValue())) {
                weaponSupport.add(e.getKey());
            }
        }
        return new PreparedGunpackScan(
                root,
                acc.definitions,
                Collections.unmodifiableSet(dispSupport),
                Collections.unmodifiableSet(weaponSupport),
                Collections.unmodifiableSet(dispDisabled),
                Collections.unmodifiableSet(weaponDisabled),
                Collections.unmodifiableMap(new LinkedHashMap<>(acc.weaponToDisplay))
        );
    }

    private static void commitGunpackScan(PreparedGunpackScan prepared) {
        charmSupportedDisplays = prepared.dispSupport;
        charmSupportedWeapons = prepared.weaponSupport;
        disabledDisplays = prepared.dispDisabled;
        disabledWeapons = prepared.weaponDisabled;
        weaponToDisplayMap = prepared.weaponToDisplay;
        cachedPacksRoot = prepared.root;
    }

    @Nullable
    public static byte[] readTaczAssetBytes(ResourceLocation assetLoc) {
        return readTaczAssetBytes(defaultTaczDir(), assetLoc);
    }

    @Nullable
    public static byte[] readTaczAssetBytes(@Nullable Path taczDir, @Nullable ResourceLocation assetLoc) {
        if (assetLoc == null || taczDir == null || !Files.isDirectory(taczDir) || Files.isSymbolicLink(taczDir)) {
            return null;
        }
        TmlGunpackScanner.DirectorySnapshot snapshot = TmlGunpackScanner.scanDirectory(taczDir);
        if (cachedPacksRoot == null && snapshot.root != null) {
            commitGunpackScan(prepareGunpackScan(taczDir));
        }
        return snapshot.readAssetBytes(assetLoc, MAX_ASSET_BYTES);
    }

    private static void layerFromResourceManager(ResourceManager rm, Map<ResourceLocation, CharmDefinition> out) {
        try {
            Map<ResourceLocation, Resource> found = rm.listResources(
                    CHARM_FOLDER,
                    rl -> rl.getPath().endsWith(".json")
            );
            List<Map.Entry<ResourceLocation, Resource>> sorted = new ArrayList<>(found.entrySet());
            sorted.sort(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)));
            for (Map.Entry<ResourceLocation, Resource> entry : sorted) {
                ResourceLocation fileLoc = entry.getKey();
                ResourceLocation charmId = deriveIdFromResourceLocation(fileLoc);
                if (charmId == null) continue;
                try (InputStream is = entry.getValue().open()) {
                    byte[] bytes = readLimited(is, MAX_JSON_BYTES);
                    if (bytes == null) continue;
                    String raw = new String(bytes, StandardCharsets.UTF_8);
                    CharmDefinition def = CharmDefinition.parse(charmId, raw);
                    if (def != null) {
                        out.put(charmId, def);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[TML CharmCatalog] Invalid charm JSON '{}': {}", fileLoc, e.getMessage());
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[TML CharmCatalog] Failed listing ResourceManager '{}': {}", CHARM_FOLDER, e.getMessage());
        }
    }

    @Nullable
    static ResourceLocation deriveIdFromResourceLocation(ResourceLocation fileLoc) {
        String path = fileLoc.getPath();
        String prefix = CHARM_FOLDER + "/";
        if (!path.startsWith(prefix) || !path.endsWith(".json")) return null;
        String rel = path.substring(prefix.length(), path.length() - ".json".length());
        if (rel.isEmpty() || rel.contains("..")) return null;
        return ResourceLocation.tryBuild(fileLoc.getNamespace(), rel);
    }

    private static ClientDisplayScan scanClientCharmDisplays(ResourceManager rm) {
        Set<ResourceLocation> supportedSet = new LinkedHashSet<>();
        Set<ResourceLocation> disabledSet = new LinkedHashSet<>();
        Map<ResourceLocation, Integer> geoStatusCache = new HashMap<>();
        for (String sub : new String[]{"display/guns", "display/melee"}) {
            Map<ResourceLocation, Resource> displays;
            try {
                displays = rm.listResources(sub, rl -> rl.getPath().endsWith(".json"));
            } catch (Throwable ignored) {
                continue;
            }
            for (Map.Entry<ResourceLocation, Resource> entry : displays.entrySet()) {
                ResourceLocation fileLoc = entry.getKey();
                ResourceLocation dispId = stripSubdirId(fileLoc, sub);
                if (dispId == null) continue;
                try (InputStream is = entry.getValue().open()) {
                    byte[] bytes = readLimited(is, MAX_JSON_BYTES);
                    if (bytes == null) continue;
                    DisplaySocketInfo info = parseDisplaySocketInfo(new String(bytes, StandardCharsets.UTF_8));
                    if (info == null) continue;
                    if (info.disabled) {
                        disabledSet.add(dispId);
                    } else if (info.directCharmSocket) {
                        supportedSet.add(dispId);
                    } else if (info.geoPath != null) {
                        int status = geoStatusCache.computeIfAbsent(info.geoPath, geo -> {
                            Optional<Resource> geoRes = rm.getResource(geo);
                            if (geoRes.isEmpty()) return 0;
                            try (InputStream gis = geoRes.get().open()) {
                                JsonObject extras = TmlGunpackScanner.extractGeoExtras(gis);
                                if (isCharmDisabledInExtras(extras)) return -1;
                                return hasCharmSocketInExtras(extras) ? 1 : 0;
                            } catch (Throwable ignored) {
                                return 0;
                            }
                        });
                        if (status < 0) disabledSet.add(dispId);
                        else if (status > 0) supportedSet.add(dispId);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        supportedSet.removeAll(disabledSet);
        return new ClientDisplayScan(supportedSet, disabledSet);
    }

    @Nullable
    private static ResourceLocation stripSubdirId(ResourceLocation fileLoc, String dir) {
        String prefix = dir + "/";
        String path = fileLoc.getPath();
        if (!path.startsWith(prefix) || !path.endsWith(".json")) return null;
        String rel = path.substring(prefix.length(), path.length() - ".json".length());
        if (rel.isEmpty() || rel.contains("..")) return null;
        return ResourceLocation.tryBuild(fileLoc.getNamespace(), rel);
    }

    @Nullable
    private static ResourceLocation parseIndexDisplay(String raw) {
        try {
            JsonElement el = JsonParser.parseString(CharmDefinition.stripJsonComments(raw));
            if (!el.isJsonObject()) return null;
            String disp = CharmDefinition.optString(el.getAsJsonObject(), "display");
            return disp != null ? ResourceLocation.tryParse(disp) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static DisplaySocketInfo parseDisplaySocketInfo(String raw) {
        try {
            JsonElement el = JsonParser.parseString(CharmDefinition.stripJsonComments(raw));
            if (!el.isJsonObject()) return null;
            JsonObject obj = el.getAsJsonObject();
            String modelRaw = CharmDefinition.optString(obj, "model");
            ResourceLocation modelId = modelRaw != null ? ResourceLocation.tryParse(modelRaw) : null;
            ResourceLocation geoPath = KillFxDefinition.normalizeWeaponGeoPath(modelId);
            boolean disabled = false;
            boolean direct = false;
            if (obj.has("charm_socket") && obj.get("charm_socket").isJsonObject()) {
                JsonObject cs = obj.getAsJsonObject("charm_socket");
                disabled = CharmDefinition.optBoolean(cs, "disabled", false);
                direct = !disabled && CharmDefinition.optString(cs, "bone") != null;
            }
            if (geoPath == null && !direct && !disabled) return null;
            return new DisplaySocketInfo(geoPath, direct, disabled);
        } catch (Exception ignored) {
            return null;
        }
    }

    static boolean isCharmDisabledInExtras(@Nullable JsonObject extras) {
        if (extras == null || !extras.has("charm_socket") || !extras.get("charm_socket").isJsonObject()) {
            return false;
        }
        return CharmDefinition.optBoolean(extras.getAsJsonObject("charm_socket"), "disabled", false);
    }

    static boolean hasCharmSocketInExtras(@Nullable JsonObject extras) {
        if (extras == null) return false;
        if (isCharmDisabledInExtras(extras)) return false;
        if (extras.has("charm_socket") && extras.get("charm_socket").isJsonObject()) {
            if (CharmDefinition.optString(extras.getAsJsonObject("charm_socket"), "bone") != null) {
                return true;
            }
        }
        if (extras.has("doll_socket") && extras.get("doll_socket").isJsonObject()) {
            return CharmDefinition.optString(extras.getAsJsonObject("doll_socket"), "bone") != null;
        }
        return false;
    }

    static boolean hasCharmSocketStreaming(InputStream is) {
        return hasCharmSocketInExtras(TmlGunpackScanner.extractGeoExtras(is));
    }

    @Nullable
    private static byte[] readLimited(InputStream is, int maxBytes) throws IOException {
        byte[] buf = is.readNBytes(maxBytes + 1);
        return buf.length > maxBytes ? null : buf;
    }

    private static Map<ResourceLocation, CharmDefinition> sortByKey(Map<ResourceLocation, CharmDefinition> map) {
        if (map.size() <= 1) return map;
        Map<ResourceLocation, CharmDefinition> sorted = new LinkedHashMap<>();
        map.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    private record DisplaySocketInfo(@Nullable ResourceLocation geoPath, boolean directCharmSocket, boolean disabled) {}

    private record ClientDisplayScan(Set<ResourceLocation> supported, Set<ResourceLocation> disabled) {}

    private record PreparedGunpackScan(
            @Nullable Path root,
            Map<ResourceLocation, CharmDefinition> definitions,
            Set<ResourceLocation> dispSupport,
            Set<ResourceLocation> weaponSupport,
            Set<ResourceLocation> dispDisabled,
            Set<ResourceLocation> weaponDisabled,
            Map<ResourceLocation, ResourceLocation> weaponToDisplay
    ) {}

    private record PreparedClientReload(
            PreparedGunpackScan gunpackScan,
            Map<ResourceLocation, CharmDefinition> definitions,
            Set<ResourceLocation> clientDisplaySlots,
            Set<ResourceLocation> clientDisabledDisplays
    ) {}

    private static final class ScanAcc {
        final Map<ResourceLocation, CharmDefinition> definitions = new LinkedHashMap<>();
        final Map<ResourceLocation, ResourceLocation> weaponToDisplay = new LinkedHashMap<>();
        final Map<ResourceLocation, ResourceLocation> displayToGeo = new LinkedHashMap<>();
        final Set<ResourceLocation> directDisplayCharmSlots = new LinkedHashSet<>();
        final Set<ResourceLocation> directDisabledDisplays = new LinkedHashSet<>();
        final Set<ResourceLocation> socketedGeos = new LinkedHashSet<>();
        final Set<ResourceLocation> disabledGeos = new LinkedHashSet<>();
    }
}
