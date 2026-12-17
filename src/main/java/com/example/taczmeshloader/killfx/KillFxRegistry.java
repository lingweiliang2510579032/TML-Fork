package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.client.GunDisplayIdAccess;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.TmlGunpackScanner;
import com.example.taczmeshloader.item.SkinWeapon;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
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
 * Common-safe registry for KillFX definitions and weapon/display/geo bindings.
 * Delegates {@code <gameDir>/tacz/*} scanning to {@link TmlGunpackScanner} and prepares
 * client overlays off-thread via {@link SimplePreparableReloadListener}.
 */
public final class KillFxRegistry {

    public static final String KILLFX_DIR = "tml/killfx";
    public static final String NBT_KILLFX_OVERRIDE = "TmlKillFxId";
    public static final String DEFAULT_SKIN_NBT_KEY = "MeshSkin";

    private static final Logger LOG = LogManager.getLogger("TmlKillFx");
    private static final String JSON_EXT = ".json";
    private static final int MAX_META_BYTES = 2 * 1024 * 1024;
    private static final String PREFIX = KILLFX_DIR + "/";

    private static volatile Map<ResourceLocation, KillFxDefinition> gunpackDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillFxDefinition> datapackDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillFxDefinition> clientOverlayDefinitions = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillFxBinding> weaponBindings = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillFxBinding> displayBindings = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillFxBinding> clientOverlayDisplayBindings = Collections.emptyMap();
    private static volatile Map<ResourceLocation, ResourceLocation> weaponToDisplay = Collections.emptyMap();
    private static volatile Set<ResourceLocation> weaponSlotSupport = Collections.emptySet();
    private static volatile Set<ResourceLocation> displaySlotSupport = Collections.emptySet();
    private static volatile Set<ResourceLocation> clientOverlayDisplaySlotSupport = Collections.emptySet();
    private static final Map<ResourceLocation, KillFxDefinition> testInjectedDefinitions = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, KillFxBinding> testInjectedWeaponBindings = new ConcurrentHashMap<>();
    private static final Set<ResourceLocation> testSlotSupport = ConcurrentHashMap.newKeySet();
    private static final Map<ResourceLocation, Boolean> CLIENT_GEO_SLOT_CACHE = new ConcurrentHashMap<>();
    private static volatile Runnable clientReloadHook = () -> {};

    private KillFxRegistry() {}

    public static void setClientReloadHook(Runnable hook) {
        clientReloadHook = hook != null ? hook : () -> {};
    }

    /** Clears all cached definitions, bindings, and slot support state (used in tests or full resets). */
    public static void clearAll() {
        gunpackDefinitions = Collections.emptyMap();
        datapackDefinitions = Collections.emptyMap();
        clientOverlayDefinitions = Collections.emptyMap();
        weaponBindings = Collections.emptyMap();
        displayBindings = Collections.emptyMap();
        clientOverlayDisplayBindings = Collections.emptyMap();
        weaponToDisplay = Collections.emptyMap();
        weaponSlotSupport = Collections.emptySet();
        displaySlotSupport = Collections.emptySet();
        clientOverlayDisplaySlotSupport = Collections.emptySet();
        testInjectedDefinitions.clear();
        testInjectedWeaponBindings.clear();
        testSlotSupport.clear();
        CLIENT_GEO_SLOT_CACHE.clear();
    }

    public static void clearServerDatapacks() {
        datapackDefinitions = Collections.emptyMap();
    }

    public static void registerForTest(KillFxDefinition def) {
        if (def != null) testInjectedDefinitions.put(def.id, def);
    }

    public static void bindWeaponForTest(ResourceLocation weaponId, KillFxBinding binding) {
        if (weaponId != null && binding != null) testInjectedWeaponBindings.put(weaponId, binding);
    }

    public static void registerTestSlotSupport(@Nullable ResourceLocation weaponId) {
        if (weaponId != null) testSlotSupport.add(weaponId);
    }

    static boolean isTestOverrideAllowed(@Nullable String nbtOverrideEffectId) {
        if (nbtOverrideEffectId == null || nbtOverrideEffectId.isBlank()) return false;
        ResourceLocation id = ResourceLocation.tryParse(nbtOverrideEffectId.trim());
        return id != null && testInjectedDefinitions.containsKey(id);
    }

    public static boolean supportsKillFxSlot(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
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

    public static boolean supportsKillFxSlotClient(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || FMLEnvironment.dist != Dist.CLIENT) return false;
        return ClientSlotLookup.supports(stack);
    }

    @Nullable
    public static KillFxDefinition getDefinition(@Nullable ResourceLocation id) {
        if (id == null) return null;
        KillFxDefinition test = testInjectedDefinitions.get(id);
        if (test != null) return test;
        KillFxDefinition client = clientOverlayDefinitions.get(id);
        if (client != null) return client;
        KillFxDefinition data = datapackDefinitions.get(id);
        if (data != null) return data;
        return gunpackDefinitions.get(id);
    }

    public static Map<ResourceLocation, KillFxDefinition> allDefinitions() {
        Map<ResourceLocation, KillFxDefinition> merged = new LinkedHashMap<>(gunpackDefinitions);
        merged.putAll(datapackDefinitions);
        merged.putAll(clientOverlayDefinitions);
        merged.putAll(testInjectedDefinitions);
        return Collections.unmodifiableMap(merged);
    }

    public static String getSkinNbtKey(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        KillFxBinding binding = findBinding(weaponId, displayId);
        return (binding != null && !binding.skinNbtKey.isEmpty()) ? binding.skinNbtKey : DEFAULT_SKIN_NBT_KEY;
    }

    @Nullable
    public static ResolvedEffect resolveForWeapon(
            @Nullable ResourceLocation weaponId,
            @Nullable ResourceLocation displayId,
            @Nullable String skinId,
            @Nullable String nbtOverrideEffectId) {
        if (nbtOverrideEffectId == null || nbtOverrideEffectId.isBlank()) {
            return null;
        }
        ResourceLocation overrideId = ResourceLocation.tryParse(nbtOverrideEffectId.trim());
        KillFxDefinition def = getDefinition(overrideId);
        if (def == null) {
            return null;
        }
        return new ResolvedEffect(def, normalizeSkinId(skinId));
    }

    @Nullable
    private static KillFxBinding findBinding(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        if (weaponId != null) {
            KillFxBinding test = testInjectedWeaponBindings.get(weaponId);
            if (test != null) return test;
        }
        if (displayId != null) {
            KillFxBinding clientDisp = clientOverlayDisplayBindings.get(displayId);
            if (clientDisp != null) return clientDisp;
            KillFxBinding disp = displayBindings.get(displayId);
            if (disp != null) return disp;
        }
        if (weaponId != null) {
            return weaponBindings.get(weaponId);
        }
        return null;
    }

    /** Reloads definitions and weapon/display/geo bindings from {@code <gameDir>/tacz/*}. */
    public static void reloadFromGunpacks() {
        try {
            Path taczDir = FMLPaths.GAMEDIR.get().resolve("tacz");
            reloadFromDirectory(taczDir);
        } catch (Throwable t) {
            LOG.warn("[KillFx] Failed to resolve gameDir/tacz directory: {}", t.toString());
        }
    }

    /** Deterministic scan of a given gunpack root directory (directory and zip gunpacks). */
    public static void reloadFromDirectory(Path taczDir) {
        ScanAccumulator acc = new ScanAccumulator();
        if (taczDir == null || !Files.isDirectory(taczDir, LinkOption.NOFOLLOW_LINKS)) {
            applyGunpackScan(acc);
            return;
        }
        TmlGunpackScanner.DirectorySnapshot snapshot = TmlGunpackScanner.scanDirectory(taczDir);
        for (TmlGunpackScanner.PackSnapshot pack : snapshot.packsByName) {
            if (!pack.modDependenciesSatisfied) continue;
            for (Map.Entry<ResourceLocation, String> e : pack.killFxJsons.entrySet()) {
                KillFxDefinition def = KillFxDefinition.parse(e.getKey(), e.getValue());
                if (def != null) acc.definitions.put(e.getKey(), def);
            }
            for (Map.Entry<ResourceLocation, String> e : pack.displayJsons.entrySet()) {
                DisplayEntry disp = parseDisplayJson(e.getValue());
                if (disp != null) acc.displays.put(e.getKey(), disp);
            }
            for (TmlGunpackScanner.IndexJsonEntry idx : pack.indexEntries.values()) {
                ResourceLocation dispId = parseIndexDisplayId(idx.rawJson());
                if (dispId != null) {
                    acc.weaponToDisplay.put(idx.weaponId(), dispId);
                } else if (idx.melee()) {
                    acc.weaponToDisplay.put(idx.weaponId(), idx.weaponId());
                }
            }
            for (Map.Entry<ResourceLocation, JsonObject> geoEntry : pack.geoExtras.entrySet()) {
                GeoExtras parsed = parseGeoExtrasObject(geoEntry.getValue());
                if (parsed.hasAnyMetadata()) {
                    acc.geoExtras.put(geoEntry.getKey(), parsed);
                }
            }
        }
        applyGunpackScan(acc);
        if (TmlDebug.ENABLED) {
            LOG.info("[KillFx] Loaded {} definitions, {} weapon bindings, {} display bindings from gunpacks",
                    gunpackDefinitions.size(), weaponBindings.size(), displayBindings.size());
        }
    }

    public static void onAddReloadListeners(net.neoforged.neoforge.event.AddReloadListenerEvent event) {
        event.addListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) KillFxRegistry::reloadServerDatapack);
    }

    @OnlyIn(Dist.CLIENT)
    public static void onRegisterClientReloadListeners(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) {
        ClientSlotLookup.registerReload(event);
    }

    /** Convenience overload using TaCZ common gun index / LR Tactical metadata. */
    public static boolean isCompatible(@Nullable KillFxDefinition def, @Nullable ResourceLocation weaponId, @Nullable ItemStack weaponStack) {
        if (def == null || weaponId == null) return false;
        String weaponType = resolveWeaponType(weaponStack, weaponId);
        java.util.Set<String> tags = collectWeaponTags(weaponStack, weaponId);
        return KillFxLogic.isCompatible(def, weaponId, weaponType, tags);
    }

    @Nullable
    public static String resolveWeaponType(@Nullable ItemStack stack, @Nullable ResourceLocation weaponId) {
        if (stack != null && com.example.taczmeshloader.item.SkinWeapon.isMelee(stack)) {
            return "melee";
        }
        if (weaponId != null) {
            var idx = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(weaponId).orElse(null);
            if (idx != null && idx.getType() != null) {
                return idx.getType();
            }
        }
        return null;
    }

    public static java.util.Set<String> collectWeaponTags(@Nullable ItemStack stack, @Nullable ResourceLocation weaponId) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (stack != null && com.example.taczmeshloader.item.SkinWeapon.isMelee(stack)) {
            out.add("melee");
            return out;
        }
        out.add("gun");
        String type = resolveWeaponType(stack, weaponId);
        if (type != null && !type.isEmpty()) {
            out.add(type.toLowerCase(java.util.Locale.ROOT));
        }
        return out;
    }

    /** Reloads server datapack {@code tml/killfx/*.json} entries via {@link ResourceManager}. */
    public static void reloadServerDatapack(ResourceManager manager) {
        if (manager == null) return;
        Map<ResourceLocation, KillFxDefinition> next = scanResourceDefinitions(manager);
        datapackDefinitions = Collections.unmodifiableMap(next);
        if (TmlDebug.ENABLED) {
            LOG.info("[KillFx] Loaded {} server datapack killfx definitions", next.size());
        }
    }

    /** Client reload listener preparing resourcepacks/assets overlays off-thread and swapping atomically in apply. */
    @OnlyIn(Dist.CLIENT)
    public static PreparableReloadListener createClientReloadListener() {
        return new SimplePreparableReloadListener<PreparedClientOverlay>() {
            @Override
            protected PreparedClientOverlay prepare(ResourceManager manager, ProfilerFiller profiler) {
                Map<ResourceLocation, KillFxDefinition> defs = scanResourceDefinitions(manager);
                ClientDisplayScan dispScan = scanClientDisplays(manager);
                return new PreparedClientOverlay(
                        Collections.unmodifiableMap(defs),
                        Collections.unmodifiableMap(dispScan.bindings),
                        Collections.unmodifiableSet(dispScan.slotSupport)
                );
            }

            @Override
            protected void apply(PreparedClientOverlay prepared, ResourceManager manager, ProfilerFiller profiler) {
                CLIENT_GEO_SLOT_CACHE.clear();
                KillFxCardItem.clearClientIconCache();
                clientOverlayDefinitions = prepared.definitions;
                clientOverlayDisplayBindings = prepared.bindings;
                clientOverlayDisplaySlotSupport = prepared.slotSupport;
                clientReloadHook.run();
                if (TmlDebug.ENABLED) {
                    LOG.info("[KillFx] Client overlay loaded {} definitions, {} display bindings, {} slot displays",
                            prepared.definitions.size(), prepared.bindings.size(), prepared.slotSupport.size());
                }
            }
        };
    }

    private static Map<ResourceLocation, KillFxDefinition> scanResourceDefinitions(ResourceManager manager) {
        Map<ResourceLocation, KillFxDefinition> out = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> found;
        try {
            found = manager.listResources(KILLFX_DIR, rl -> rl.getPath().endsWith(JSON_EXT));
        } catch (Throwable t) {
            LOG.warn("[KillFx] Failed listing resources under {}: {}", KILLFX_DIR, t.toString());
            return out;
        }
        List<Map.Entry<ResourceLocation, Resource>> entries = new ArrayList<>(found.entrySet());
        entries.sort(Comparator.comparing(e -> e.getKey().toString()));
        for (Map.Entry<ResourceLocation, Resource> entry : entries) {
            ResourceLocation fileId = entry.getKey();
            ResourceLocation defId = toKillFxId(fileId);
            if (defId == null) continue;
            try (InputStream is = entry.getValue().open()) {
                String raw = TmlGunpackScanner.readBoundedUtf8(is, MAX_META_BYTES);
                if (raw == null) continue;
                KillFxDefinition parsed = KillFxDefinition.parse(defId, raw);
                if (parsed != null) out.put(defId, parsed);
            } catch (Throwable t) {
                LOG.warn("[KillFx] Invalid killfx JSON {}: {}", fileId, t.toString());
            }
        }
        return out;
    }

    @OnlyIn(Dist.CLIENT)
    private static ClientDisplayScan scanClientDisplays(ResourceManager manager) {
        Map<ResourceLocation, GeoExtras> geoCache = new HashMap<>();
        Map<ResourceLocation, KillFxBinding> dispBindings = new LinkedHashMap<>();
        Set<ResourceLocation> slotSupport = new LinkedHashSet<>();
        for (String sub : new String[]{"display/guns", "display/melee"}) {
            Map<ResourceLocation, Resource> displays;
            try {
                displays = manager.listResources(sub, rl -> rl.getPath().endsWith(JSON_EXT));
            } catch (Throwable ignored) {
                continue;
            }
            for (Map.Entry<ResourceLocation, Resource> entry : displays.entrySet()) {
                ResourceLocation fileId = entry.getKey();
                ResourceLocation dispId = stripDisplayPrefix(fileId, sub);
                if (dispId == null) continue;
                try (InputStream is = entry.getValue().open()) {
                    String raw = TmlGunpackScanner.readBoundedUtf8(is, MAX_META_BYTES);
                    if (raw == null) continue;
                    DisplayEntry disp = parseDisplayJson(raw);
                    if (disp == null) continue;
                    java.util.function.Function<ResourceLocation, GeoExtras> geoLookup = geoPath ->
                            geoCache.computeIfAbsent(geoPath, p -> readGeoExtrasFromManager(manager, p));
                    KillFxBinding binding = resolveDisplayBinding(disp, dispId, geoLookup);
                    if (binding != null) dispBindings.put(dispId, binding);
                    if (resolveDisplaySlotSupport(disp, geoLookup)) {
                        slotSupport.add(dispId);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return new ClientDisplayScan(dispBindings, slotSupport);
    }

    @OnlyIn(Dist.CLIENT)
    private static GeoExtras readGeoExtrasFromManager(ResourceManager manager, ResourceLocation geoPath) {
        Optional<Resource> res = manager.getResource(geoPath);
        if (res.isEmpty()) return GeoExtras.EMPTY;
        try (InputStream is = res.get().open()) {
            return parseGeoExtrasStreaming(is);
        } catch (Throwable ignored) {
            return GeoExtras.EMPTY;
        }
    }

    private static void applyGunpackScan(ScanAccumulator acc) {
        Map<ResourceLocation, KillFxBinding> resolvedDisp = new LinkedHashMap<>();
        Set<ResourceLocation> nextDisplaySlotSupport = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, DisplayEntry> e : acc.displays.entrySet()) {
            DisplayEntry disp = e.getValue();
            KillFxBinding binding = resolveDisplayBinding(disp, e.getKey(), acc.geoExtras::get);
            if (binding != null) {
                resolvedDisp.put(e.getKey(), binding);
            }
            if (resolveDisplaySlotSupport(disp, acc.geoExtras::get)) {
                nextDisplaySlotSupport.add(e.getKey());
            }
        }
        Map<ResourceLocation, KillFxBinding> resolvedWeapons = new LinkedHashMap<>();
        Set<ResourceLocation> nextWeaponSlotSupport = new LinkedHashSet<>();
        for (Map.Entry<ResourceLocation, ResourceLocation> e : acc.weaponToDisplay.entrySet()) {
            KillFxBinding binding = resolvedDisp.get(e.getValue());
            if (binding != null) {
                resolvedWeapons.put(e.getKey(), binding);
            }
            if (nextDisplaySlotSupport.contains(e.getValue())) {
                nextWeaponSlotSupport.add(e.getKey());
            }
        }
        gunpackDefinitions = Collections.unmodifiableMap(acc.definitions);
        displayBindings = Collections.unmodifiableMap(resolvedDisp);
        weaponBindings = Collections.unmodifiableMap(resolvedWeapons);
        weaponToDisplay = Collections.unmodifiableMap(new LinkedHashMap<>(acc.weaponToDisplay));
        displaySlotSupport = Collections.unmodifiableSet(nextDisplaySlotSupport);
        weaponSlotSupport = Collections.unmodifiableSet(nextWeaponSlotSupport);
    }

    @Nullable
    private static KillFxBinding resolveDisplayBinding(
            DisplayEntry disp,
            ResourceLocation dispId,
            java.util.function.Function<ResourceLocation, GeoExtras> geoLookup) {
        if (disp.directBinding != null) return disp.directBinding;
        if (disp.modelId == null) return null;
        ResourceLocation geoPath = KillFxDefinition.normalizeWeaponGeoPath(disp.modelId);
        if (geoPath == null) return null;
        GeoExtras extras = geoLookup.apply(geoPath);
        if (extras == null) return null;
        if (extras.hasKillFx()) {
            return extras.toBinding(dispId.getNamespace());
        }
        if (extras.hasKillFxSlot() && !DEFAULT_SKIN_NBT_KEY.equals(extras.skinNbtKey)) {
            return new KillFxBinding(null, Collections.emptyMap(), extras.skinNbtKey);
        }
        return null;
    }

    private static boolean resolveDisplaySlotSupport(
            DisplayEntry disp,
            java.util.function.Function<ResourceLocation, GeoExtras> geoLookup) {
        if (disp.explicitSlot != null) {
            return disp.explicitSlot;
        }
        if (disp.modelId == null) return false;
        ResourceLocation geoPath = KillFxDefinition.normalizeWeaponGeoPath(disp.modelId);
        if (geoPath == null) return false;
        GeoExtras extras = geoLookup.apply(geoPath);
        return extras != null && extras.hasKillFxSlot();
    }

    @Nullable
    private static ResourceLocation parseIndexDisplayId(String rawJson) {
        JsonObject obj = parseLenientObject(rawJson);
        if (obj == null || !obj.has("display")) return null;
        JsonElement el = obj.get("display");
        if (el == null || !el.isJsonPrimitive()) return null;
        return ResourceLocation.tryParse(el.getAsString().trim());
    }

    @Nullable
    private static DisplayEntry parseDisplayJson(String rawJson) {
        JsonObject obj = parseLenientObject(rawJson);
        if (obj == null) return null;
        ResourceLocation modelId = null;
        if (obj.has("model") && obj.get("model").isJsonPrimitive()) {
            modelId = ResourceLocation.tryParse(obj.get("model").getAsString().trim());
        }
        KillFxBinding direct = obj.has("killfx") ? parseKillFxBindingValue(obj.get("killfx"), DEFAULT_SKIN_NBT_KEY) : null;
        Boolean explicitSlot = null;
        if (obj.has("killfx_slot")) {
            explicitSlot = parseExplicitSlotFlag(obj.get("killfx_slot"));
        } else if (direct != null) {
            explicitSlot = Boolean.TRUE;
        } else if (obj.has("killfx") && obj.get("killfx").isJsonPrimitive()
                && obj.get("killfx").getAsJsonPrimitive().isBoolean()) {
            explicitSlot = obj.get("killfx").getAsBoolean();
        }
        if (modelId == null && direct == null && explicitSlot == null) return null;
        return new DisplayEntry(modelId, direct, explicitSlot);
    }

    @Nullable
    static Boolean parseExplicitSlotFlag(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive()) {
            if (el.getAsJsonPrimitive().isBoolean()) {
                return el.getAsBoolean();
            }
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

    static GeoExtras parseGeoExtrasObject(@Nullable JsonObject extras) {
        if (extras == null) return GeoExtras.EMPTY;
        String skinKey = DEFAULT_SKIN_NBT_KEY;
        if (extras.has("skin_nbt_key") && extras.get("skin_nbt_key").isJsonPrimitive()
                && extras.get("skin_nbt_key").getAsJsonPrimitive().isString()) {
            String v = extras.get("skin_nbt_key").getAsString().trim();
            if (!v.isEmpty()) skinKey = v;
        }
        JsonElement killfxEl = extras.get("killfx");
        JsonElement killfxSlotEl = extras.get("killfx_slot");
        return killfxEl == null && killfxSlotEl == null && DEFAULT_SKIN_NBT_KEY.equals(skinKey)
                ? GeoExtras.EMPTY
                : new GeoExtras(skinKey, killfxEl, killfxSlotEl);
    }

    static GeoExtras parseGeoExtrasStreaming(InputStream is) throws IOException {
        return parseGeoExtrasObject(TmlGunpackScanner.extractGeoExtras(is));
    }

    @Nullable
    private static KillFxBinding parseKillFxBindingValue(@Nullable JsonElement el, String skinNbtKey) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            ResourceLocation id = ResourceLocation.tryParse(el.getAsString().trim());
            return id != null ? new KillFxBinding(id, Collections.emptyMap(), skinNbtKey) : null;
        }
        if (el.isJsonObject()) {
            JsonObject obj = el.getAsJsonObject();
            ResourceLocation defId = null;
            if (obj.has("default") && obj.get("default").isJsonPrimitive()) {
                defId = ResourceLocation.tryParse(obj.get("default").getAsString().trim());
            }
            Map<String, ResourceLocation> skinMap = new LinkedHashMap<>();
            if (obj.has("skins") && obj.get("skins").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("skins").entrySet()) {
                    if (e.getValue() != null && e.getValue().isJsonPrimitive()) {
                        ResourceLocation eff = ResourceLocation.tryParse(e.getValue().getAsString().trim());
                        String skin = normalizeSkinId(e.getKey());
                        if (eff != null && !skin.isEmpty()) {
                            skinMap.put(skin, eff);
                        }
                    }
                }
            }
            if (defId != null || !skinMap.isEmpty()) {
                return new KillFxBinding(defId, skinMap, skinNbtKey);
            }
        }
        return null;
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
    private static ResourceLocation toKillFxId(ResourceLocation resourceFileId) {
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

    public static String normalizeSkinId(@Nullable String skinId) {
        if (skinId == null) return "";
        return skinId.trim().toLowerCase(Locale.ROOT);
    }

    public record ResolvedEffect(KillFxDefinition definition, String skinId) {}

    public static final class KillFxBinding {
        @Nullable
        public final ResourceLocation defaultEffectId;
        public final Map<String, ResourceLocation> skinEffects;
        public final String skinNbtKey;

        public KillFxBinding(
                @Nullable ResourceLocation defaultEffectId,
                Map<String, ResourceLocation> skinEffects,
                String skinNbtKey) {
            this.defaultEffectId = defaultEffectId;
            this.skinEffects = skinEffects == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(skinEffects));
            this.skinNbtKey = (skinNbtKey == null || skinNbtKey.isBlank()) ? DEFAULT_SKIN_NBT_KEY : skinNbtKey.trim();
        }

        @Nullable
        public ResourceLocation resolveEffectId(@Nullable String skinId) {
            String key = normalizeSkinId(skinId);
            if (!key.isEmpty()) {
                ResourceLocation exact = skinEffects.get(key);
                if (exact != null) return exact;
            }
            return defaultEffectId;
        }
    }

    private record ClientDisplayScan(
            Map<ResourceLocation, KillFxBinding> bindings,
            Set<ResourceLocation> slotSupport) {}

    private record PreparedClientOverlay(
            Map<ResourceLocation, KillFxDefinition> definitions,
            Map<ResourceLocation, KillFxBinding> bindings,
            Set<ResourceLocation> slotSupport) {}

    private record DisplayEntry(
            @Nullable ResourceLocation modelId,
            @Nullable KillFxBinding directBinding,
            @Nullable Boolean explicitSlot) {}

    static final class GeoExtras {
        static final GeoExtras EMPTY = new GeoExtras(DEFAULT_SKIN_NBT_KEY, null, null);
        final String skinNbtKey;
        @Nullable
        final JsonElement killfxElement;
        @Nullable
        final JsonElement killfxSlotElement;

        GeoExtras(String skinNbtKey, @Nullable JsonElement killfxElement, @Nullable JsonElement killfxSlotElement) {
            this.skinNbtKey = skinNbtKey;
            this.killfxElement = killfxElement;
            this.killfxSlotElement = killfxSlotElement;
        }

        boolean hasKillFx() {
            if (killfxElement == null || killfxElement.isJsonNull()) return false;
            if (killfxElement.isJsonPrimitive() && killfxElement.getAsJsonPrimitive().isBoolean()) {
                return killfxElement.getAsBoolean();
            }
            return true;
        }

        boolean hasKillFxSlot() {
            if (killfxSlotElement != null && !killfxSlotElement.isJsonNull()) {
                Boolean explicit = parseExplicitSlotFlag(killfxSlotElement);
                if (explicit != null) return explicit;
            }
            return hasKillFx();
        }

        boolean hasAnyMetadata() {
            return hasKillFx() || killfxSlotElement != null || !DEFAULT_SKIN_NBT_KEY.equals(skinKeyOrEmpty());
        }

        private String skinKeyOrEmpty() {
            return skinNbtKey;
        }

        @Nullable
        KillFxBinding toBinding(String fallbackNamespace) {
            return parseKillFxBindingValue(killfxElement, skinNbtKey);
        }
    }

    private static final class ScanAccumulator {
        final Map<ResourceLocation, KillFxDefinition> definitions = new LinkedHashMap<>();
        final Map<ResourceLocation, ResourceLocation> weaponToDisplay = new LinkedHashMap<>();
        final Map<ResourceLocation, DisplayEntry> displays = new LinkedHashMap<>();
        final Map<ResourceLocation, GeoExtras> geoExtras = new LinkedHashMap<>();
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientSlotLookup {
        private ClientSlotLookup() {}

        static void registerReload(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) {
            setClientReloadHook(() -> {
                KillFxWorldRenderer.clearAssetCaches();
                KillFxCardItem.clearClientIconCache();
                KillFxWorldRenderer.INSTANCE.scheduleBackgroundPrewarm();
            });
            event.registerReloadListener(createClientReloadListener());
        }

        static boolean supports(ItemStack stack) {
            ResourceLocation weaponId = SkinWeapon.id(stack);
            ResourceLocation displayId = resolveClientDisplayId(stack);
            if (supportsKillFxSlot(weaponId, displayId)) {
                return true;
            }
            ResourceLocation geo = GunSkinCatalog.geoOfStack(stack);
            if (geo == null) return false;
            return CLIENT_GEO_SLOT_CACHE.computeIfAbsent(geo, ClientSlotLookup::readGeoSupportsSlot);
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
                return LrtMeleeBridge.resolveDisplayId(stack);
            }
            return null;
        }

        private static final class LrtMeleeBridge {
            @Nullable
            static ResourceLocation resolveDisplayId(ItemStack stack) {
                var melee = me.xjqsh.lrtactical.api.item.IMeleeWeapon.of(stack);
                if (melee != null) {
                    ResourceLocation id = melee.getDisplayId(stack);
                    if (id != null && !me.xjqsh.lrtactical.api.item.IMeleeWeapon.EMPTY.equals(id)) {
                        return id;
                    }
                }
                return null;
            }
        }

        private static boolean readGeoSupportsSlot(ResourceLocation geoLoc) {
            try {
                Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(geoLoc);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open()) {
                        return parseGeoExtrasStreaming(is).hasKillFxSlot();
                    }
                }
            } catch (Throwable ignored) {
            }
            byte[] fallback = CharmCatalog.readTaczAssetBytes(geoLoc);
            if (fallback != null) {
                try (InputStream is = new ByteArrayInputStream(fallback)) {
                    return parseGeoExtrasStreaming(is).hasKillFxSlot();
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
    }
}
