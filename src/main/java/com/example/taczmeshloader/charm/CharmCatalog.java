package com.example.taczmeshloader.charm;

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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dual-side weapon charm &amp; doll catalog ({@code tml/charms/*.json}) for MC 1.21.1 NeoForge.
 * Scans both {@code tacz/} gunpack folders/zips and Minecraft's {@link ResourceManager}.
 */
public final class CharmCatalog {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String CHARM_FOLDER = "tml/charms";
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;

    private static volatile Map<ResourceLocation, CharmDefinition> commonRegistry = Collections.emptyMap();
    private static volatile Map<ResourceLocation, CharmDefinition> clientRegistry = Collections.emptyMap();
    private static volatile boolean commonLoaded = false;
    private static volatile boolean clientLoaded = false;
    private static final Set<ResourceLocation> disabledWeapons = ConcurrentHashMap.newKeySet();
    private static final Object INIT_LOCK = new Object();

    private CharmCatalog() {}

    public static void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener((ResourceManagerReloadListener) CharmCatalog::reloadCommon);
    }

    @OnlyIn(Dist.CLIENT)
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Map<ResourceLocation, CharmDefinition>>() {
            @Override
            protected Map<ResourceLocation, CharmDefinition> prepare(ResourceManager rm, ProfilerFiller profiler) {
                Map<ResourceLocation, CharmDefinition> defs = scanGunpacks(defaultTaczDir());
                layerFromResourceManager(rm, defs);
                return Collections.unmodifiableMap(sortByKey(defs));
            }

            @Override
            protected void apply(Map<ResourceLocation, CharmDefinition> prepared, ResourceManager rm, ProfilerFiller profiler) {
                clientRegistry = prepared;
                clientLoaded = true;
                CharmSocketConfig.clearCache();
                CharmRenderer.clearCaches();
                WeaponCharmItem.clearClientIconCache();
                LOGGER.info("[TML CharmCatalog] Client loaded {} charm definition(s)", clientRegistry.size());
            }
        });
    }

    public static boolean supportsCharmSlot(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        if (weaponId == null) return false;
        return !disabledWeapons.contains(weaponId);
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
        if (commonLoaded) return;
        synchronized (INIT_LOCK) {
            if (!commonLoaded) {
                commonRegistry = Collections.unmodifiableMap(sortByKey(scanGunpacks(defaultTaczDir())));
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
    }

    private static Path defaultTaczDir() {
        try {
            return FMLPaths.GAMEDIR.get().resolve("tacz");
        } catch (Throwable ignored) {
            return Path.of("tacz");
        }
    }

    private static void layerFromResourceManager(ResourceManager rm, Map<ResourceLocation, CharmDefinition> out) {
        try {
            Map<ResourceLocation, Resource> found = rm.listResources(CHARM_FOLDER,
                    rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> e : found.entrySet()) {
                ResourceLocation rl = e.getKey();
                String path = rl.getPath();
                if (!path.startsWith(CHARM_FOLDER + "/") || !path.endsWith(".json")) continue;
                String stem = path.substring((CHARM_FOLDER + "/").length(), path.length() - 5);
                ResourceLocation charmId = ResourceLocation.tryBuild(rl.getNamespace(), stem);
                if (charmId == null) continue;
                try (InputStream is = e.getValue().open()) {
                    parseAndPut(charmId, is, out);
                } catch (Exception ex) {
                    LOGGER.debug("[TML CharmCatalog] Failed reading {}: {}", rl, ex.toString());
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[TML CharmCatalog] ResourceManager scan skipped: {}", t.toString());
        }
    }

    private static Map<ResourceLocation, CharmDefinition> scanGunpacks(Path taczDir) {
        Map<ResourceLocation, CharmDefinition> out = new LinkedHashMap<>();
        if (taczDir == null || !Files.isDirectory(taczDir)) return out;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(taczDir)) {
            for (Path entry : stream) {
                try {
                    if (Files.isDirectory(entry)) {
                        scanDirPack(entry, out);
                    } else if (entry.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                        scanZipPack(entry, out);
                    }
                } catch (Exception ex) {
                    LOGGER.debug("[TML CharmCatalog] Skipping pack {}: {}", entry, ex.toString());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void scanDirPack(Path packDir, Map<ResourceLocation, CharmDefinition> out) {
        for (String rootName : new String[]{"data", "assets"}) {
            Path root = packDir.resolve(rootName);
            if (!Files.isDirectory(root)) continue;
            try (DirectoryStream<Path> nsStream = Files.newDirectoryStream(root)) {
                for (Path nsDir : nsStream) {
                    if (!Files.isDirectory(nsDir)) continue;
                    String ns = nsDir.getFileName().toString();
                    Path charmsDir = nsDir.resolve(CHARM_FOLDER);
                    if (!Files.isDirectory(charmsDir)) continue;
                    try (var walk = Files.walk(charmsDir)) {
                        walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).forEach(p -> {
                            String rel = charmsDir.relativize(p).toString().replace('\\', '/');
                            String stem = rel.substring(0, rel.length() - 5);
                            ResourceLocation id = ResourceLocation.tryBuild(ns, stem);
                            if (id == null) return;
                            try (InputStream is = Files.newInputStream(p)) {
                                parseAndPut(id, is, out);
                            } catch (Exception ignored) {
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void scanZipPack(Path zipPath, Map<ResourceLocation, CharmDefinition> out) {
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName().replace('\\', '/');
                if (!name.endsWith(".json")) continue;
                String prefix = name.startsWith("assets/") ? "assets/" : (name.startsWith("data/") ? "data/" : null);
                if (prefix == null) continue;
                int slash = name.indexOf('/', prefix.length());
                if (slash < 0) continue;
                String ns = name.substring(prefix.length(), slash);
                String rest = name.substring(slash + 1);
                if (!rest.startsWith(CHARM_FOLDER + "/")) continue;
                String stem = rest.substring((CHARM_FOLDER + "/").length(), rest.length() - 5);
                ResourceLocation id = ResourceLocation.tryBuild(ns, stem);
                if (id == null) continue;
                try (InputStream is = zf.getInputStream(ze)) {
                    parseAndPut(id, is, out);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void parseAndPut(ResourceLocation id, InputStream is, Map<ResourceLocation, CharmDefinition> out) throws Exception {
        byte[] bytes = is.readNBytes(MAX_JSON_BYTES);
        String raw = CharmDefinition.stripJsonComments(new String(bytes, StandardCharsets.UTF_8));
        JsonElement el = JsonParser.parseString(raw);
        if (!el.isJsonObject()) return;
        JsonObject obj = el.getAsJsonObject();
        CharmDefinition def = CharmDefinition.parse(id, obj);
        if (def != null) {
            out.put(id, def);
        }
    }

    private static Map<ResourceLocation, CharmDefinition> sortByKey(Map<ResourceLocation, CharmDefinition> in) {
        return new TreeMap<>(in);
    }

    /**
     * Reads raw asset bytes from {@code tacz/} folders or zip gunpacks when a resource is not
     * mounted in Minecraft's {@link ResourceManager}.
     */
    @Nullable
    public static byte[] readTaczAssetBytes(@Nullable ResourceLocation loc) {
        if (loc == null) return null;
        Path taczDir = defaultTaczDir();
        if (taczDir == null || !Files.isDirectory(taczDir)) return null;
        String relPath = "assets/" + loc.getNamespace() + "/" + loc.getPath();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(taczDir)) {
            for (Path entry : stream) {
                try {
                    if (Files.isDirectory(entry)) {
                        Path candidate = entry.resolve(relPath);
                        if (Files.isRegularFile(candidate)) {
                            long size = Files.size(candidate);
                            if (size <= 16L * 1024L * 1024L) {
                                return Files.readAllBytes(candidate);
                            }
                        }
                    } else if (entry.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                        try (ZipFile zf = new ZipFile(entry.toFile())) {
                            ZipEntry ze = zf.getEntry(relPath);
                            if (ze != null && !ze.isDirectory()) {
                                try (InputStream is = zf.getInputStream(ze)) {
                                    byte[] bytes = is.readNBytes(16 * 1024 * 1024 + 1);
                                    if (bytes.length <= 16 * 1024 * 1024) {
                                        return bytes;
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
