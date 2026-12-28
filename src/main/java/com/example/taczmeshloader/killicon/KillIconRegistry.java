package com.example.taczmeshloader.killicon;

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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dual-side registry for HUD Kill Icon definitions ({@code tml/killicons/*.json}).
 * All weapons support Kill Icon slots by default unless explicitly opted out.
 */
public final class KillIconRegistry {

    public static final String KILLICON_FOLDER = "tml/killicons";
    public static final String NBT_KILLICON_OVERRIDE = KillIconLogic.TAG_WEAPON_KILLICON_ID;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final Object INIT_LOCK = new Object();

    private static volatile Map<ResourceLocation, KillIconDefinition> commonRegistry = Collections.emptyMap();
    private static volatile Map<ResourceLocation, KillIconDefinition> clientRegistry = Collections.emptyMap();
    private static volatile boolean commonLoaded = false;
    private static volatile boolean clientLoaded = false;
    private static final Set<ResourceLocation> disabledWeapons = ConcurrentHashMap.newKeySet();

    private KillIconRegistry() {}

    public static void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener((ResourceManagerReloadListener) KillIconRegistry::reloadCommon);
    }

    @OnlyIn(Dist.CLIENT)
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Map<ResourceLocation, KillIconDefinition>>() {
            @Override
            protected Map<ResourceLocation, KillIconDefinition> prepare(ResourceManager rm, ProfilerFiller profiler) {
                Map<ResourceLocation, KillIconDefinition> defs = scanGunpacks(defaultTaczDir());
                layerFromResourceManager(rm, defs);
                return Collections.unmodifiableMap(new TreeMap<>(defs));
            }

            @Override
            protected void apply(Map<ResourceLocation, KillIconDefinition> prepared, ResourceManager rm, ProfilerFiller profiler) {
                clientRegistry = prepared;
                clientLoaded = true;
                KillIconCardItem.clearClientIconCache();
                KillIconHudOverlay.clear();
                LOGGER.info("[TML KillIconRegistry] Client loaded {} killicon definition(s)", clientRegistry.size());
            }
        });
    }

    public static boolean supportsKillIconSlot(@Nullable ResourceLocation weaponId, @Nullable ResourceLocation displayId) {
        if (weaponId == null) return false;
        return !disabledWeapons.contains(weaponId);
    }

    @Nullable
    public static KillIconDefinition getDefinition(@Nullable ResourceLocation id) {
        if (id == null) return null;
        ensureInitialized();
        if (FMLEnvironment.dist == Dist.CLIENT && clientLoaded) {
            KillIconDefinition def = clientRegistry.get(id);
            if (def != null) return def;
        }
        return commonRegistry.get(id);
    }

    public static Collection<KillIconDefinition> allDefinitions() {
        ensureInitialized();
        if (FMLEnvironment.dist == Dist.CLIENT && clientLoaded) {
            if (clientRegistry.isEmpty()) return commonRegistry.values();
            if (commonRegistry.isEmpty()) return clientRegistry.values();
            Map<ResourceLocation, KillIconDefinition> merged = new LinkedHashMap<>(commonRegistry);
            merged.putAll(clientRegistry);
            return Collections.unmodifiableCollection(merged.values());
        }
        return commonRegistry.values();
    }

    public static void ensureInitialized() {
        if (commonLoaded) return;
        synchronized (INIT_LOCK) {
            if (!commonLoaded) {
                commonRegistry = Collections.unmodifiableMap(new TreeMap<>(scanGunpacks(defaultTaczDir())));
                commonLoaded = true;
            }
        }
    }

    public static void reloadFromGunpacks() {
        reloadFromDirectory(defaultTaczDir());
    }

    public static void reloadFromDirectory(@Nullable Path taczDir) {
        commonRegistry = Collections.unmodifiableMap(new TreeMap<>(scanGunpacks(taczDir)));
        commonLoaded = true;
    }

    public static void reloadCommon(@Nullable ResourceManager rm) {
        Map<ResourceLocation, KillIconDefinition> map = scanGunpacks(defaultTaczDir());
        if (rm != null) {
            layerFromResourceManager(rm, map);
        }
        commonRegistry = Collections.unmodifiableMap(new TreeMap<>(map));
        commonLoaded = true;
    }

    private static Path defaultTaczDir() {
        try {
            return FMLPaths.GAMEDIR.get().resolve("tacz");
        } catch (Throwable ignored) {
            return Path.of("tacz");
        }
    }

    private static void layerFromResourceManager(ResourceManager rm, Map<ResourceLocation, KillIconDefinition> out) {
        try {
            Map<ResourceLocation, Resource> found = rm.listResources(KILLICON_FOLDER,
                    rl -> rl.getPath().endsWith(".json"));
            for (Map.Entry<ResourceLocation, Resource> e : found.entrySet()) {
                ResourceLocation rl = e.getKey();
                String path = rl.getPath();
                if (!path.startsWith(KILLICON_FOLDER + "/") || !path.endsWith(".json")) continue;
                String stem = path.substring((KILLICON_FOLDER + "/").length(), path.length() - 5);
                ResourceLocation iconId = ResourceLocation.tryBuild(rl.getNamespace(), stem);
                if (iconId == null) continue;
                try (InputStream is = e.getValue().open()) {
                    parseAndPut(iconId, is, out);
                } catch (Exception ex) {
                    LOGGER.debug("[TML KillIconRegistry] Failed reading {}: {}", rl, ex.toString());
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[TML KillIconRegistry] ResourceManager scan skipped: {}", t.toString());
        }
    }

    private static Map<ResourceLocation, KillIconDefinition> scanGunpacks(@Nullable Path taczDir) {
        Map<ResourceLocation, KillIconDefinition> out = new LinkedHashMap<>();
        if (taczDir == null || !Files.isDirectory(taczDir)) return out;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(taczDir)) {
            for (Path entry : stream) {
                try {
                    if (Files.isDirectory(entry)) {
                        scanDirPack(entry, out);
                    } else if (entry.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                        scanZipPack(entry, out);
                    }
                } catch (Exception ex) {
                    LOGGER.debug("[TML KillIconRegistry] Skipping pack {}: {}", entry, ex.toString());
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void scanDirPack(Path packDir, Map<ResourceLocation, KillIconDefinition> out) {
        for (String rootName : new String[]{"data", "assets"}) {
            Path root = packDir.resolve(rootName);
            if (!Files.isDirectory(root)) continue;
            try (DirectoryStream<Path> nsStream = Files.newDirectoryStream(root)) {
                for (Path nsDir : nsStream) {
                    if (!Files.isDirectory(nsDir)) continue;
                    String ns = nsDir.getFileName().toString();
                    Path dir = nsDir.resolve(KILLICON_FOLDER);
                    if (!Files.isDirectory(dir)) continue;
                    try (var walk = Files.walk(dir)) {
                        walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).forEach(p -> {
                            String rel = dir.relativize(p).toString().replace('\\', '/');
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

    private static void scanZipPack(Path zipPath, Map<ResourceLocation, KillIconDefinition> out) {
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
                if (!rest.startsWith(KILLICON_FOLDER + "/")) continue;
                String stem = rest.substring((KILLICON_FOLDER + "/").length(), rest.length() - 5);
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

    private static void parseAndPut(ResourceLocation id, InputStream is, Map<ResourceLocation, KillIconDefinition> out) throws Exception {
        byte[] bytes = is.readNBytes(MAX_JSON_BYTES);
        String raw = new String(bytes, StandardCharsets.UTF_8);
        KillIconDefinition def = KillIconDefinition.parse(id, raw);
        if (def != null) {
            out.put(id, def);
        }
    }
}
