package com.example.taczmeshloader.client;

import com.example.taczmeshloader.util.TmlDebug;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Unified, dual-side (Client &amp; Dedicated Server safe) gunpack directory/archive scanner and cache.
 *
 * <p>Eliminates 6x redundant walks/decompressions of 300MB+ {@code <gameDir>/tacz/*} gunpacks across
 * {@code CharmCatalog}, {@code KillFxRegistry}, and {@code KillIconRegistry} during startup and
 * integrated-server world entry, while using a byte-level UTF-8 structural skipper to extract
 * {@code .geo.json} {@code "extras"} without tokenizing multi-megabyte {@code "minecraft:geometry"} arrays.</p>
 *
 * <p><b>Side safety:</b> Must NOT reference {@code net.minecraft.client.*} or {@code @OnlyIn(Dist.CLIENT)}.</p>
 */
public final class TmlGunpackScanner {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final Pattern SAFE_NS = Pattern.compile("^[a-z0-9_.-]+$");
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final int MAX_EXTRAS_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 131072;

    private static final AtomicInteger WORKER_ID = new AtomicInteger(1);
    private static final ExecutorService SCAN_EXECUTOR = Executors.newFixedThreadPool(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())),
            r -> {
                Thread t = new Thread(r, "TML-GunpackScanner-" + WORKER_ID.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
    );

    private static final ConcurrentHashMap<PackFingerprint, PackSnapshot> PACK_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Path, DirectorySnapshot> DIR_CACHE = new ConcurrentHashMap<>();

    private TmlGunpackScanner() {}

    public record PackFingerprint(
            Path normalizedPath,
            boolean isZip,
            long lastModifiedMillis,
            long sizeOrTreeStamp
    ) {}

    public record IndexJsonEntry(
            ResourceLocation weaponId,
            boolean melee,
            String rawJson
    ) {}

    public record CachedGeoExtras(
            boolean scanned,
            @Nullable JsonObject extras
    ) {}

    public static final class PackSnapshot {
        public final PackFingerprint fingerprint;
        public final Path path;
        public final boolean isZip;
        public final String fileName;
        public final String metaNamespace;
        public final List<String> dependencyIds;
        public final boolean modDependenciesSatisfied;
        public final Set<String> assetNamespaces;
        private final Set<String> zipAssetPaths;
        public final boolean explicitTmlForkMarker;
        public final boolean hasTmlAssetTree;
        public final boolean hasTmlNativeDisplay;
        public final boolean isTmlForkPack;

        public final Map<ResourceLocation, String> charmJsons;
        public final Map<ResourceLocation, String> killFxJsons;
        public final Map<ResourceLocation, String> killIconJsons;
        public final Map<ResourceLocation, String> skinAddonJsons;
        public final Map<ResourceLocation, String> displayJsons;
        public final Map<ResourceLocation, String> throwableDisplayJsons;
        public final Map<ResourceLocation, IndexJsonEntry> indexEntries;
        public final Map<ResourceLocation, String> throwableIndexJsons;
        public final Map<ResourceLocation, JsonObject> geoExtras;
        public final Set<ResourceLocation> scannedGeoPaths;

        PackSnapshot(
                PackFingerprint fingerprint,
                String metaNamespace,
                List<String> dependencyIds,
                boolean modDependenciesSatisfied,
                Set<String> assetNamespaces,
                Set<String> zipAssetPaths,
                boolean explicitTmlForkMarker,
                boolean hasTmlAssetTree,
                boolean hasTmlNativeDisplay,
                Map<ResourceLocation, String> charmJsons,
                Map<ResourceLocation, String> killFxJsons,
                Map<ResourceLocation, String> killIconJsons,
                Map<ResourceLocation, String> skinAddonJsons,
                Map<ResourceLocation, String> displayJsons,
                Map<ResourceLocation, String> throwableDisplayJsons,
                Map<ResourceLocation, IndexJsonEntry> indexEntries,
                Map<ResourceLocation, String> throwableIndexJsons,
                Map<ResourceLocation, JsonObject> geoExtras,
                Set<ResourceLocation> scannedGeoPaths
        ) {
            this.fingerprint = fingerprint;
            this.path = fingerprint.normalizedPath();
            this.isZip = fingerprint.isZip();
            this.fileName = this.path.getFileName() != null ? this.path.getFileName().toString() : "";
            this.metaNamespace = metaNamespace;
            this.dependencyIds = Collections.unmodifiableList(dependencyIds);
            this.modDependenciesSatisfied = modDependenciesSatisfied;
            this.assetNamespaces = Collections.unmodifiableSet(assetNamespaces);
            this.zipAssetPaths = zipAssetPaths;
            this.explicitTmlForkMarker = explicitTmlForkMarker;
            this.hasTmlAssetTree = hasTmlAssetTree;
            this.hasTmlNativeDisplay = hasTmlNativeDisplay;
            this.isTmlForkPack = explicitTmlForkMarker
                    || hasTmlAssetTree
                    || hasTmlNativeDisplay
                    || !geoExtras.isEmpty()
                    || !skinAddonJsons.isEmpty();
            this.charmJsons = Collections.unmodifiableMap(charmJsons);
            this.killFxJsons = Collections.unmodifiableMap(killFxJsons);
            this.killIconJsons = Collections.unmodifiableMap(killIconJsons);
            this.skinAddonJsons = Collections.unmodifiableMap(skinAddonJsons);
            this.displayJsons = Collections.unmodifiableMap(displayJsons);
            this.throwableDisplayJsons = Collections.unmodifiableMap(throwableDisplayJsons);
            this.indexEntries = Collections.unmodifiableMap(indexEntries);
            this.throwableIndexJsons = Collections.unmodifiableMap(throwableIndexJsons);
            this.geoExtras = Collections.unmodifiableMap(geoExtras);
            this.scannedGeoPaths = Collections.unmodifiableSet(scannedGeoPaths);
        }

        public boolean mightContainAsset(String relAssetPath) {
            return !isZip || zipAssetPaths.contains(relAssetPath);
        }
    }

    public static final class DirectorySnapshot {
        public static final DirectorySnapshot EMPTY = new DirectorySnapshot(
                null, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());

        @Nullable
        public final Path root;
        public final List<PackFingerprint> fingerprints;
        /** Packs ordered alphabetically by filename (used by KillFxRegistry &amp; KillIconRegistry). */
        public final List<PackSnapshot> packsByName;
        /** Packs ordered topologically by {@code gunpack.meta.json} dependencies then filename (used by CharmCatalog). */
        public final List<PackSnapshot> packsTopological;
        public final Map<String, List<PackSnapshot>> packsByNamespace;
        public final Map<ResourceLocation, String> allSkinAddonJsons;

        DirectorySnapshot(
                @Nullable Path root,
                List<PackFingerprint> fingerprints,
                List<PackSnapshot> packsByName,
                List<PackSnapshot> packsTopological,
                Map<String, List<PackSnapshot>> packsByNamespace
        ) {
            this.root = root;
            this.fingerprints = Collections.unmodifiableList(fingerprints);
            this.packsByName = Collections.unmodifiableList(packsByName);
            this.packsTopological = Collections.unmodifiableList(packsTopological);
            this.packsByNamespace = Collections.unmodifiableMap(packsByNamespace);
            Map<ResourceLocation, String> sortedAddons = new java.util.TreeMap<>(Comparator.comparing(ResourceLocation::toString));
            for (PackSnapshot pack : packsTopological) {
                for (Map.Entry<ResourceLocation, String> entry : pack.skinAddonJsons.entrySet()) {
                    if (sortedAddons.containsKey(entry.getKey())) {
                        LOG.warn("[TML GunpackScanner] Duplicate skin addon manifest id {} in pack {}; keeping first entry",
                                entry.getKey(), pack.fileName);
                        continue;
                    }
                    sortedAddons.put(entry.getKey(), entry.getValue());
                }
            }
            this.allSkinAddonJsons = Collections.unmodifiableMap(sortedAddons);
        }

        public Map<ResourceLocation, String> allSkinAddonJsons() {
            return allSkinAddonJsons;
        }

        @Nullable
        public byte[] readAssetBytes(ResourceLocation assetLoc, int maxBytes) {
            if (assetLoc == null || root == null) return null;
            List<PackSnapshot> candidates = packsByNamespace.get(assetLoc.getNamespace());
            if (candidates == null || candidates.isEmpty()) return null;
            String relEntry = "assets/" + assetLoc.getNamespace() + "/" + assetLoc.getPath();
            for (int i = candidates.size() - 1; i >= 0; i--) {
                PackSnapshot pack = candidates.get(i);
                if (!pack.mightContainAsset(relEntry)) continue;
                byte[] bytes = readPackFileBytes(pack, relEntry, maxBytes);
                if (bytes != null) return bytes;
            }
            return null;
        }
    }

    public static void clearCache() {
        DIR_CACHE.clear();
        PACK_CACHE.clear();
        TmlSkinAddonRegistry.clear();
    }

    /**
     * Collects all cached {@code assets/<ns>/tml_skin_addons/*.json} payloads discovered across
     * previously scanned gunpack directories, sorted deterministically by {@code ResourceLocation::toString}.
     */
    public static Map<ResourceLocation, String> collectCachedSkinAddonJsons() {
        Map<ResourceLocation, String> out = new java.util.TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        for (DirectorySnapshot dir : DIR_CACHE.values()) {
            for (Map.Entry<ResourceLocation, String> e : dir.allSkinAddonJsons.entrySet()) {
                out.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        for (PackSnapshot pack : PACK_CACHE.values()) {
            for (Map.Entry<ResourceLocation, String> e : pack.skinAddonJsons.entrySet()) {
                out.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /**
     * Looks up already-scanned {@code .geo.json} {@code "extras"} from cached gunpack snapshots
     * without performing blocking disk IO. Dual-side safe.
     */
    @Nullable
    public static JsonObject findCachedGeoExtras(@Nullable ResourceLocation geoLoc) {
        CachedGeoExtras cached = lookupCachedGeoExtras(geoLoc);
        return cached != null ? cached.extras() : null;
    }

    /**
     * Checks already-scanned gunpack snapshots for {@code geoLoc} without blocking disk IO.
     * Returns {@code null} only if {@code geoLoc} was never seen in any cached gunpack snapshot;
     * returns a non-null result (with {@code extras == null} if the geo had no extras) when seen.
     */
    @Nullable
    public static CachedGeoExtras lookupCachedGeoExtras(@Nullable ResourceLocation geoLoc) {
        if (geoLoc == null) return null;
        for (DirectorySnapshot dir : DIR_CACHE.values()) {
            List<PackSnapshot> packs = dir.packsTopological;
            for (int i = packs.size() - 1; i >= 0; i--) {
                PackSnapshot pack = packs.get(i);
                if (pack.scannedGeoPaths.contains(geoLoc)) {
                    return new CachedGeoExtras(true, pack.geoExtras.get(geoLoc));
                }
            }
        }
        for (PackSnapshot pack : PACK_CACHE.values()) {
            if (pack.scannedGeoPaths.contains(geoLoc)) {
                return new CachedGeoExtras(true, pack.geoExtras.get(geoLoc));
            }
        }
        return null;
    }

    /**
     * Scans {@code taczDir} (or returns the cached snapshot in O(1) stat checks when unchanged).
     */
    public static DirectorySnapshot scanDirectory(@Nullable Path taczDir) {
        if (taczDir == null || !Files.isDirectory(taczDir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(taczDir)) {
            return DirectorySnapshot.EMPTY;
        }
        Path normRoot = taczDir.toAbsolutePath().normalize();
        List<Path> rawEntries = new ArrayList<>();
        try (Stream<Path> list = Files.list(normRoot)) {
            list.forEach(p -> {
                if (!Files.isSymbolicLink(p)) {
                    rawEntries.add(p);
                }
            });
        } catch (IOException e) {
            LOG.warn("[TML GunpackScanner] Failed listing '{}': {}", normRoot, e.toString());
            return DirectorySnapshot.EMPTY;
        }
        rawEntries.sort(Comparator.comparing(p -> p.getFileName().toString()));

        List<PackFingerprint> fingerprints = new ArrayList<>(rawEntries.size());
        for (Path entry : rawEntries) {
            PackFingerprint fp = computeFingerprint(entry);
            if (fp != null) {
                fingerprints.add(fp);
            }
        }

        DirectorySnapshot existing = DIR_CACHE.get(normRoot);
        if (existing != null && existing.fingerprints.equals(fingerprints)) {
            return existing;
        }

        long startNs = System.nanoTime();
        // Synchronize per normRoot so concurrent startup callers share the single scan instead of racing
        synchronized (normRoot.toString().intern()) {
            existing = DIR_CACHE.get(normRoot);
            if (existing != null && existing.fingerprints.equals(fingerprints)) {
                return existing;
            }

            List<CompletableFuture<PackSnapshot>> futures = new ArrayList<>(fingerprints.size());
            int misses = 0;
            for (PackFingerprint fp : fingerprints) {
                PackSnapshot cachedPack = PACK_CACHE.get(fp);
                if (cachedPack != null) {
                    futures.add(CompletableFuture.completedFuture(cachedPack));
                } else {
                    misses++;
                    futures.add(CompletableFuture.supplyAsync(() -> {
                        PackSnapshot built = scanSinglePack(fp);
                        PackSnapshot prev = PACK_CACHE.putIfAbsent(fp, built);
                        return prev != null ? prev : built;
                    }, SCAN_EXECUTOR));
                }
            }

            List<PackSnapshot> byName = new ArrayList<>(futures.size());
            for (CompletableFuture<PackSnapshot> f : futures) {
                PackSnapshot snap = f.join();
                if (snap != null) {
                    byName.add(snap);
                }
            }

            // Prune stale fingerprints for replaced zips/dirs so PACK_CACHE stays bounded
            if (PACK_CACHE.size() > fingerprints.size() + 32) {
                Set<PackFingerprint> active = new HashSet<>(fingerprints);
                PACK_CACHE.keySet().removeIf(k -> k.normalizedPath().startsWith(normRoot) && !active.contains(k));
            }

            List<PackSnapshot> topological = sortTopological(byName);
            Map<String, List<PackSnapshot>> nsIndex = new HashMap<>();
            for (PackSnapshot pack : topological) {
                Set<String> allNs = new LinkedHashSet<>(pack.assetNamespaces);
                if (pack.metaNamespace != null && SAFE_NS.matcher(pack.metaNamespace).matches()) {
                    allNs.add(pack.metaNamespace);
                }
                for (String ns : allNs) {
                    nsIndex.computeIfAbsent(ns, k -> new ArrayList<>(2)).add(pack);
                }
            }
            Map<String, List<PackSnapshot>> frozenNs = new HashMap<>(nsIndex.size() * 2);
            for (Map.Entry<String, List<PackSnapshot>> e : nsIndex.entrySet()) {
                frozenNs.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
            }

            DirectorySnapshot snapshot = new DirectorySnapshot(normRoot, fingerprints, byName, topological, frozenNs);
            DIR_CACHE.put(normRoot, snapshot);
            if (TmlDebug.ENABLED || misses > 0) {
                LOG.info("[TML GunpackScanner] Scanned {} gunpacks ({} cache misses) in {} ms",
                        byName.size(), misses, String.format(Locale.ROOT, "%.1f", (System.nanoTime() - startNs) / 1e6));
            }
            return snapshot;
        }
    }

    @Nullable
    private static PackFingerprint computeFingerprint(Path entry) {
        try {
            if (Files.isSymbolicLink(entry)) return null;
            BasicFileAttributes attrs = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            Path norm = entry.toAbsolutePath().normalize();
            if (attrs.isRegularFile()) {
                String name = norm.getFileName().toString();
                if (!name.toLowerCase(Locale.ROOT).endsWith(".zip")) return null;
                return new PackFingerprint(norm, true, attrs.lastModifiedTime().toMillis(), attrs.size());
            }
            if (attrs.isDirectory()) {
                long stamp = computeDirectoryStamp(norm);
                return new PackFingerprint(norm, false, attrs.lastModifiedTime().toMillis(), stamp);
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static long computeDirectoryStamp(Path dirRoot) {
        long hash = 1469598103934665603L;
        try (Stream<Path> walk = Files.walk(dirRoot, 12, new FileVisitOption[0])) {
            IteratorHolder holder = new IteratorHolder(hash);
            walk.forEach(p -> {
                if (Files.isSymbolicLink(p)) return;
                try {
                    BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!a.isRegularFile()) return;
                    long h = holder.hash;
                    h = (h ^ p.toString().hashCode()) * 1099511628211L;
                    h = (h ^ a.lastModifiedTime().toMillis()) * 1099511628211L;
                    h = (h ^ a.size()) * 1099511628211L;
                    holder.hash = h;
                } catch (IOException ignored) {
                }
            });
            return holder.hash;
        } catch (IOException ignored) {
            return hash;
        }
    }

    private static final class IteratorHolder {
        long hash;
        IteratorHolder(long hash) { this.hash = hash; }
    }

    private static PackSnapshot scanSinglePack(PackFingerprint fp) {
        PackBuildAcc acc = new PackBuildAcc(fp.normalizedPath().getFileName().toString());
        try {
            if (fp.isZip()) {
                // CharmCatalog allows only lowercase ".zip"; KillFx/KillIcon allow case-insensitive ".zip".
                scanZip(fp.normalizedPath(), acc);
            } else {
                scanDir(fp.normalizedPath(), acc);
            }
        } catch (Throwable t) {
            LOG.warn("[TML GunpackScanner] Failed scanning gunpack '{}': {}",
                    fp.normalizedPath().getFileName(), t.toString());
        }
        return new PackSnapshot(
                fp,
                acc.metaNamespace,
                acc.dependencyIds,
                acc.modDepsSatisfied,
                acc.assetNamespaces,
                acc.zipAssetPaths,
                acc.explicitTmlForkMarker,
                acc.hasTmlAssetTree,
                acc.hasTmlNativeDisplay,
                acc.charmJsons,
                acc.killFxJsons,
                acc.killIconJsons,
                acc.skinAddonJsons,
                acc.displayJsons,
                acc.throwableDisplayJsons,
                acc.indexEntries,
                acc.throwableIndexJsons,
                acc.geoExtras,
                acc.scannedGeoPaths
        );
    }

    private static void scanZip(Path zipPath, PackBuildAcc acc) throws IOException {
        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry metaEntry = zf.getEntry("gunpack.meta.json");
            if (metaEntry != null && !metaEntry.isDirectory() && metaEntry.getSize() <= MAX_JSON_BYTES) {
                try (InputStream is = zf.getInputStream(metaEntry)) {
                    String metaRaw = readBoundedUtf8(is, MAX_JSON_BYTES);
                    if (metaRaw != null) {
                        parsePackMeta(metaRaw, acc);
                    }
                }
            }

            List<ZipEntry> relevantJsonEntries = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            int seen = 0;
            while (en.hasMoreElements()) {
                if (++seen > MAX_ZIP_ENTRIES) break;
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String rawName = ze.getName();
                if (!isSafeRelPath(rawName)) continue;
                if (rawName.startsWith("assets/")) {
                    acc.zipAssetPaths.add(rawName);
                    int s = rawName.indexOf('/', "assets/".length());
                    if (s > "assets/".length()) {
                        String ns = rawName.substring("assets/".length(), s);
                        if (SAFE_NS.matcher(ns).matches()) {
                            acc.assetNamespaces.add(ns);
                        }
                    }
                }
                recordTmlPathSignals(rawName, acc);
                if (rawName.endsWith(".json") && isRelevantJsonPath(rawName)) {
                    relevantJsonEntries.add(ze);
                }
            }

            relevantJsonEntries.sort(Comparator.comparing(ZipEntry::getName));
            for (ZipEntry ze : relevantJsonEntries) {
                String name = ze.getName();
                try (InputStream is = zf.getInputStream(ze)) {
                    ingestEntry(name, ze.getSize(), is, acc);
                } catch (Throwable t) {
                    if (TmlDebug.ENABLED) {
                        LOG.warn("[TML GunpackScanner] Failed reading zip entry {} in {}: {}",
                                name, zipPath.getFileName(), t.toString());
                    }
                }
            }
        }
    }

    private static void scanDir(Path packRoot, PackBuildAcc acc) throws IOException {
        Path normRoot = packRoot.toAbsolutePath().normalize();
        Path meta = normRoot.resolve("gunpack.meta.json");
        if (Files.isRegularFile(meta, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(meta)) {
            long sz = Files.size(meta);
            if (sz > 0 && sz <= MAX_JSON_BYTES) {
                parsePackMeta(Files.readString(meta, StandardCharsets.UTF_8), acc);
            }
        }

        List<Path> files;
        try (Stream<Path> walk = Files.walk(normRoot, 12, new FileVisitOption[0])) {
            files = walk
                    .filter(p -> !Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .sorted()
                    .toList();
        }
        for (Path file : files) {
            Path normFile = file.toAbsolutePath().normalize();
            if (!normFile.startsWith(normRoot)) continue;
            String rel = normRoot.relativize(normFile).toString().replace('\\', '/');
            if (!isSafeRelPath(rel)) continue;
            if (rel.startsWith("assets/")) {
                int s = rel.indexOf('/', "assets/".length());
                if (s > "assets/".length()) {
                    String ns = rel.substring("assets/".length(), s);
                    if (SAFE_NS.matcher(ns).matches()) {
                        acc.assetNamespaces.add(ns);
                    }
                }
            }
            recordTmlPathSignals(rel, acc);
            if (!rel.endsWith(".json") || !isRelevantJsonPath(rel)) continue;
            long size = Files.size(normFile);
            try (InputStream is = Files.newInputStream(normFile)) {
                ingestEntry(rel, size, is, acc);
            } catch (Throwable t) {
                if (TmlDebug.ENABLED) {
                    LOG.warn("[TML GunpackScanner] Failed reading file {} in {}: {}",
                            rel, packRoot.getFileName(), t.toString());
                }
            }
        }
    }

    private static boolean isRelevantJsonPath(String rel) {
        if (rel.startsWith("assets/")) {
            int slash = rel.indexOf('/', "assets/".length());
            if (slash <= "assets/".length()) return false;
            String sub = rel.substring(slash + 1);
            return sub.startsWith("tml/charms/")
                    || sub.startsWith("tml/killfx/")
                    || sub.startsWith("tml/killicons/")
                    || sub.startsWith("tml_skin_addons/")
                    || sub.startsWith("display/guns/")
                    || sub.startsWith("display/melee/")
                    || sub.startsWith("display/throwable/")
                    || sub.startsWith("geo_models/")
                    || sub.startsWith("geo/");
        }
        if (rel.startsWith("data/")) {
            int slash = rel.indexOf('/', "data/".length());
            if (slash <= "data/".length()) return false;
            String sub = rel.substring(slash + 1);
            return sub.startsWith("tml/charms/")
                    || sub.startsWith("tml/killfx/")
                    || sub.startsWith("tml/killicons/")
                    || sub.startsWith("index/guns/")
                    || sub.startsWith("index/melee/")
                    || sub.startsWith("index/throwable/");
        }
        return false;
    }

    private static void ingestEntry(String relPath, long declaredSize, InputStream is, PackBuildAcc acc) throws IOException {
        boolean isAssets = relPath.startsWith("assets/");
        String afterRoot = relPath.substring(isAssets ? "assets/".length() : "data/".length());
        int slash = afterRoot.indexOf('/');
        if (slash <= 0) return;
        String ns = afterRoot.substring(0, slash);
        if (!SAFE_NS.matcher(ns).matches() || !ResourceLocation.isValidNamespace(ns)) return;
        String sub = afterRoot.substring(slash + 1);

        if (isAssets && (sub.startsWith("geo_models/") || sub.startsWith("geo/"))) {
            ResourceLocation geoLoc = ResourceLocation.tryBuild(ns, sub);
            if (geoLoc == null) return;
            acc.scannedGeoPaths.add(geoLoc);
            JsonObject extras = extractGeoExtras(is);
            if (extras != null && extras.size() > 0) {
                acc.geoExtras.put(geoLoc, extras);
            }
            return;
        }

        if (declaredSize > MAX_JSON_BYTES) return;

        if (sub.startsWith("tml/charms/")) {
            ResourceLocation id = buildStemId(ns, sub, "tml/charms/");
            if (id == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.charmJsons.put(id, raw);
        } else if (sub.startsWith("tml/killfx/")) {
            ResourceLocation id = buildStemId(ns, sub, "tml/killfx/");
            if (id == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.killFxJsons.put(id, raw);
        } else if (sub.startsWith("tml/killicons/")) {
            ResourceLocation id = buildStemId(ns, sub, "tml/killicons/");
            if (id == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.killIconJsons.put(id, raw);
        } else if (isAssets && sub.startsWith("tml_skin_addons/")) {
            ResourceLocation addonLoc = ResourceLocation.tryBuild(ns, sub);
            if (addonLoc == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.skinAddonJsons.put(addonLoc, raw);
        } else if (isAssets && (sub.startsWith("display/guns/") || sub.startsWith("display/melee/"))) {
            String prefix = sub.startsWith("display/guns/") ? "display/guns/" : "display/melee/";
            ResourceLocation dispId = buildStemId(ns, sub, prefix);
            if (dispId == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) {
                acc.displayJsons.put(dispId, raw);
                JsonObject dispObj = parseLenientJsonObject(raw);
                if (dispObj != null && dispObj.has("model_type") && dispObj.get("model_type").isJsonPrimitive()) {
                    String modelType = dispObj.get("model_type").getAsString().trim();
                    if ("nzm_native".equals(modelType) || "rig".equals(modelType)) {
                        acc.hasTmlNativeDisplay = true;
                    }
                }
            }
        } else if (isAssets && sub.startsWith("display/throwable/")) {
            ResourceLocation dispId = buildStemId(ns, sub, "display/throwable/");
            if (dispId == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.throwableDisplayJsons.put(dispId, raw);
        } else if (!isAssets && (sub.startsWith("index/guns/") || sub.startsWith("index/melee/"))) {
            boolean melee = sub.startsWith("index/melee/");
            String prefix = melee ? "index/melee/" : "index/guns/";
            ResourceLocation weaponId = buildStemId(ns, sub, prefix);
            if (weaponId == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.indexEntries.put(weaponId, new IndexJsonEntry(weaponId, melee, raw));
        } else if (!isAssets && sub.startsWith("index/throwable/")) {
            ResourceLocation weaponId = buildStemId(ns, sub, "index/throwable/");
            if (weaponId == null) return;
            String raw = readBoundedUtf8(is, MAX_JSON_BYTES);
            if (raw != null) acc.throwableIndexJsons.put(weaponId, raw);
        }
    }

    @Nullable
    private static ResourceLocation buildStemId(String ns, String sub, String prefix) {
        if (!sub.endsWith(".json") || sub.length() <= prefix.length() + 5) return null;
        String stem = sub.substring(prefix.length(), sub.length() - 5);
        if (stem.isEmpty() || stem.contains("..")) return null;
        return ResourceLocation.tryBuild(ns, stem);
    }

    private static boolean isSafeRelPath(@Nullable String name) {
        if (name == null || name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
            return false;
        }
        int start = 0;
        int len = name.length();
        while (start < len) {
            int slash = name.indexOf('/', start);
            int end = slash < 0 ? len : slash;
            int segLen = end - start;
            if (segLen == 1 && name.charAt(start) == '.') return false;
            if (segLen == 2 && name.charAt(start) == '.' && name.charAt(start + 1) == '.') return false;
            start = end + 1;
        }
        return true;
    }

    private static void recordTmlPathSignals(String relPath, PackBuildAcc acc) {
        if (relPath.startsWith("assets/")) {
            int slash = relPath.indexOf('/', "assets/".length());
            if (slash <= "assets/".length()) return;
            String sub = relPath.substring(slash + 1);
            if ("tml_fork.json".equals(sub)) {
                acc.explicitTmlForkMarker = true;
            } else if (sub.startsWith("tml/")
                    || sub.startsWith("tml_texture_preload/")
                    || sub.startsWith("tml_skin_addons/")
                    || sub.startsWith("nzm_native/")) {
                acc.hasTmlAssetTree = true;
            }
        } else if (relPath.startsWith("data/")) {
            int slash = relPath.indexOf('/', "data/".length());
            if (slash <= "data/".length()) return;
            String sub = relPath.substring(slash + 1);
            if (sub.startsWith("tml/")) {
                acc.hasTmlAssetTree = true;
            }
        }
    }

    private static void parsePackMeta(String metaRaw, PackBuildAcc acc) {
        JsonObject obj = parseLenientJsonObject(metaRaw);
        if (obj == null) {
            acc.modDepsSatisfied = false;
            return;
        }
        if (obj.has("namespace") && obj.get("namespace").isJsonPrimitive()) {
            String ns = obj.get("namespace").getAsString().trim();
            if (!ns.isEmpty()) {
                acc.metaNamespace = ns;
            }
        }
        if (obj.has("tml_fork")) {
            JsonElement tf = obj.get("tml_fork");
            if ((tf.isJsonPrimitive() && tf.getAsJsonPrimitive().isBoolean() && tf.getAsBoolean())
                    || tf.isJsonObject()) {
                acc.explicitTmlForkMarker = true;
            }
        }
        if (obj.has("tml_pipeline") && obj.get("tml_pipeline").isJsonPrimitive()) {
            String pipe = obj.get("tml_pipeline").getAsString().trim();
            if ("tml-fork".equalsIgnoreCase(pipe) || "tml_fork".equalsIgnoreCase(pipe)) {
                acc.explicitTmlForkMarker = true;
            }
        }
        if (obj.has("dependencies") && obj.get("dependencies").isJsonObject()) {
            JsonObject deps = obj.getAsJsonObject("dependencies");
            acc.dependencyIds.addAll(deps.keySet());
            acc.modDepsSatisfied = checkModDependencies(deps);
        }
    }

    private static boolean checkModDependencies(JsonObject deps) {
        try {
            ModList modList = ModList.get();
            if (modList == null) return true;
            for (Map.Entry<String, JsonElement> e : deps.entrySet()) {
                if (e.getValue() == null || !e.getValue().isJsonPrimitive()) continue;
                Optional<? extends ModContainer> mod = modList.getModContainerById(e.getKey());
                if (mod.isEmpty()) return false;
                VersionRange range = VersionRange.createFromVersionSpec(e.getValue().getAsString());
                ArtifactVersion loaded = mod.get().getModInfo().getVersion();
                if (!range.containsVersion(loaded)) return false;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<PackSnapshot> sortTopological(List<PackSnapshot> packs) {
        if (packs.size() <= 1) return new ArrayList<>(packs);
        Map<String, List<PackSnapshot>> byNs = new HashMap<>();
        for (PackSnapshot p : packs) {
            byNs.computeIfAbsent(p.metaNamespace, k -> new ArrayList<>()).add(p);
        }
        List<PackSnapshot> ordered = new ArrayList<>(packs.size());
        Set<PackSnapshot> visited = new LinkedHashSet<>();
        Set<PackSnapshot> visiting = new LinkedHashSet<>();
        for (PackSnapshot p : packs) {
            dfsPack(p, byNs, visited, visiting, ordered);
        }
        return ordered;
    }

    private static void dfsPack(
            PackSnapshot cur,
            Map<String, List<PackSnapshot>> byNs,
            Set<PackSnapshot> visited,
            Set<PackSnapshot> visiting,
            List<PackSnapshot> ordered
    ) {
        if (visited.contains(cur) || visiting.contains(cur)) return;
        visiting.add(cur);
        for (String dep : cur.dependencyIds) {
            List<PackSnapshot> depPacks = byNs.get(dep);
            if (depPacks != null) {
                for (PackSnapshot dp : depPacks) {
                    dfsPack(dp, byNs, visited, visiting, ordered);
                }
            }
        }
        visiting.remove(cur);
        visited.add(cur);
        ordered.add(cur);
    }

    @Nullable
    private static byte[] readPackFileBytes(PackSnapshot pack, String relEntry, int maxBytes) {
        try {
            if (pack.isZip) {
                try (ZipFile zip = new ZipFile(pack.path.toFile(), StandardCharsets.UTF_8)) {
                    ZipEntry entry = zip.getEntry(relEntry);
                    if (entry == null || entry.isDirectory() || entry.getSize() > maxBytes) return null;
                    try (InputStream is = zip.getInputStream(entry)) {
                        byte[] buf = is.readNBytes(maxBytes + 1);
                        return buf.length > maxBytes ? null : buf;
                    }
                }
            } else {
                Path target = pack.path.resolve(relEntry).normalize();
                if (!target.startsWith(pack.path) || Files.isSymbolicLink(target)
                        || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return null;
                }
                long size = Files.size(target);
                if (size <= 0 || size > maxBytes) return null;
                return Files.readAllBytes(target);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    public static String readBoundedUtf8(InputStream is, int maxBytes) throws IOException {
        byte[] buf = new byte[8192];
        int total = 0;
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16384));
        int read;
        while ((read = is.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) return null;
            out.write(buf, 0, read);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Nullable
    public static JsonObject parseLenientJsonObject(@Nullable String rawJson) {
        JsonElement el = parseLenientJsonElement(rawJson);
        return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : null;
    }

    @Nullable
    public static JsonElement parseLenientJsonElement(@Nullable String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return null;
        try {
            String clean = stripJsonComments(rawJson);
            JsonReader reader = new JsonReader(new StringReader(clean));
            reader.setLenient(true);
            return JsonParser.parseReader(reader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static String stripJsonComments(String text) {
        int len = text.length();
        StringBuilder out = new StringBuilder(len);
        boolean inStr = false;
        boolean inLine = false;
        boolean inBlock = false;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            char next = (i + 1 < len) ? text.charAt(i + 1) : '\0';
            if (inLine) {
                if (c == '\n' || c == '\r') {
                    inLine = false;
                    out.append(c);
                }
                continue;
            }
            if (inBlock) {
                if (c == '*' && next == '/') {
                    inBlock = false;
                    i++;
                }
                continue;
            }
            if (inStr) {
                out.append(c);
                if (c == '\\' && i + 1 < len) {
                    out.append(text.charAt(++i));
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
                out.append(c);
            } else if (c == '/' && next == '/') {
                inLine = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlock = true;
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Fast UTF-8 byte-level structural JSON/JSONC scanner that locates the top-level {@code "extras"}
     * object in a {@code .geo.json} stream without decoding or tokenizing {@code "minecraft:geometry"},
     * and stops reading the stream as soon as {@code "extras"} closes.
     */
    @Nullable
    public static JsonObject extractGeoExtras(InputStream is) {
        try {
            return new FastGeoExtrasScanner(is).scan();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final class FastGeoExtrasScanner {
        private final InputStream in;
        private final byte[] buf = new byte[32768];
        private int pos = 0;
        private int limit = 0;

        FastGeoExtrasScanner(InputStream in) {
            this.in = in;
        }

        @Nullable
        JsonObject scan() throws IOException {
            int first = nextNonWsOrComment();
            // Skip optional UTF-8 BOM (EF BB BF)
            if (first == 0xEF) {
                if (readByte() != 0xBB || readByte() != 0xBF) return null;
                first = nextNonWsOrComment();
            }
            if (first != '{') return null;

            while (true) {
                int b = nextNonWsOrComment();
                if (b < 0 || b == '}') return null;
                if (b == ',') {
                    b = nextNonWsOrComment();
                    if (b < 0 || b == '}') return null;
                }
                boolean isExtras;
                if (b == '"') {
                    isExtras = matchQuotedExtrasKey();
                } else {
                    isExtras = matchUnquotedExtrasKey(b);
                }
                int colon = nextNonWsOrComment();
                if (colon != ':') return null;
                int valStart = nextNonWsOrComment();
                if (valStart < 0) return null;

                if (isExtras) {
                    if (valStart == '{') {
                        return scanExtrasObject();
                    }
                    if (!skipValueStartingWith(valStart)) return null;
                } else {
                    if (!skipValueStartingWith(valStart)) return null;
                }
            }
        }

        @Nullable
        private JsonObject scanExtrasObject() throws IOException {
            JsonObject result = new JsonObject();
            while (true) {
                int b = nextNonWsOrComment();
                if (b < 0) return null;
                if (b == '}') return result;
                if (b == ',') {
                    b = nextNonWsOrComment();
                    if (b < 0) return null;
                    if (b == '}') return result;
                }
                String key = (b == '"') ? readQuotedKey() : readUnquotedKey(b);
                if (key == null) return null;
                int colon = nextNonWsOrComment();
                if (colon != ':') return null;
                int valStart = nextNonWsOrComment();
                if (valStart < 0) return null;

                // Skip multi-megabyte poly_mesh / fx geometry payloads in byte-space while preserving key presence
                if (("poly_mesh".equals(key) || "fx".equals(key)) && (valStart == '{' || valStart == '[')) {
                    if (!skipBalancedContainer()) return null;
                    result.add(key, valStart == '[' ? new com.google.gson.JsonArray() : new JsonObject());
                    continue;
                }

                String rawVal = captureValueStartingWith(valStart);
                if (rawVal == null) return null;
                JsonElement parsedVal = parseLenientJsonElement(rawVal);
                if (parsedVal != null) {
                    result.add(key, parsedVal);
                }
            }
        }

        @Nullable
        private String readQuotedKey() throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            while (true) {
                int c = readByte();
                if (c < 0) return null;
                if (c == '"') {
                    return out.toString(StandardCharsets.UTF_8);
                }
                if (c == '\\') {
                    int esc = readByte();
                    if (esc < 0) return null;
                    if (esc == '"' || esc == '\\' || esc == '/') {
                        out.write(esc);
                    } else if (esc == 'n') {
                        out.write('\n');
                    } else if (esc == 'r') {
                        out.write('\r');
                    } else if (esc == 't') {
                        out.write('\t');
                    } else {
                        out.write(esc);
                    }
                    continue;
                }
                if (out.size() >= 4096) return null;
                out.write(c);
            }
        }

        @Nullable
        private String readUnquotedKey(int firstByte) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(32);
            out.write(firstByte);
            while (true) {
                int p = peekByte();
                if (p < 0 || p <= ' ' || p == ':' || p == '/' || p == '#') {
                    return out.toString(StandardCharsets.UTF_8);
                }
                pos++;
                if (out.size() >= 4096) return null;
                out.write(p);
            }
        }

        @Nullable
        private String captureValueStartingWith(int first) throws IOException {
            if (first == '{') {
                return captureObjectFromOpenBrace();
            }
            if (first == '[') {
                return captureArrayFromOpenBracket();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            out.write(first);
            if (first == '"') {
                boolean escaped = false;
                while (true) {
                    int c = readByte();
                    if (c < 0 || out.size() >= MAX_EXTRAS_BYTES) return null;
                    out.write(c);
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        return out.toString(StandardCharsets.UTF_8);
                    }
                }
            }
            while (true) {
                int p = peekByte();
                if (p < 0 || p <= ' ' || p == ',' || p == '}' || p == ']' || p == '/' || p == '#') {
                    return out.toString(StandardCharsets.UTF_8);
                }
                pos++;
                if (out.size() >= MAX_EXTRAS_BYTES) return null;
                out.write(p);
            }
        }

        @Nullable
        private String captureArrayFromOpenBracket() throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(256);
            out.write('[');
            int depth = 1;
            boolean inStr = false;
            boolean escaped = false;
            boolean inLine = false;
            boolean inBlock = false;
            boolean prevStar = false;

            while (depth > 0) {
                int c = readByte();
                if (c < 0 || out.size() >= MAX_EXTRAS_BYTES) return null;
                if (inLine) {
                    out.write(c);
                    if (c == '\n' || c == '\r') inLine = false;
                    continue;
                }
                if (inBlock) {
                    out.write(c);
                    if (prevStar && c == '/') {
                        inBlock = false;
                        prevStar = false;
                    } else {
                        prevStar = (c == '*');
                    }
                    continue;
                }
                if (inStr) {
                    out.write(c);
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inStr = false;
                    }
                    continue;
                }
                if (c == '"') {
                    out.write(c);
                    inStr = true;
                } else if (c == '/') {
                    int next = peekByte();
                    if (next == '/') {
                        pos++;
                        out.write('/');
                        out.write('/');
                        inLine = true;
                    } else if (next == '*') {
                        pos++;
                        out.write('/');
                        out.write('*');
                        inBlock = true;
                        prevStar = false;
                    } else {
                        out.write('/');
                    }
                } else if (c == '#') {
                    out.write('#');
                    inLine = true;
                } else {
                    out.write(c);
                    if (c == '[') {
                        depth++;
                    } else if (c == ']') {
                        depth--;
                    }
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }

        private boolean refill() throws IOException {
            pos = 0;
            limit = in.read(buf, 0, buf.length);
            return limit > 0;
        }

        private int readByte() throws IOException {
            if (pos >= limit && !refill()) return -1;
            return buf[pos++] & 0xFF;
        }

        private int peekByte() throws IOException {
            if (pos >= limit && !refill()) return -1;
            return buf[pos] & 0xFF;
        }

        private int nextNonWsOrComment() throws IOException {
            while (true) {
                if (pos >= limit && !refill()) return -1;
                byte[] local = this.buf;
                int p = this.pos;
                int lim = this.limit;
                boolean consumedAllWs = true;
                while (p < lim) {
                    int c = local[p++] & 0xFF;
                    if (c <= ' ') continue;
                    this.pos = p;
                    consumedAllWs = false;
                    if (c == '/') {
                        int next = peekByte();
                        if (next == '/') {
                            pos++;
                            skipLineComment();
                            break;
                        } else if (next == '*') {
                            pos++;
                            if (!skipBlockComment()) return -1;
                            break;
                        }
                    } else if (c == '#') {
                        skipLineComment();
                        break;
                    }
                    return c;
                }
                if (consumedAllWs) {
                    this.pos = p;
                }
            }
        }

        private void skipLineComment() throws IOException {
            while (true) {
                if (pos >= limit && !refill()) return;
                byte[] local = this.buf;
                int p = this.pos;
                int lim = this.limit;
                while (p < lim) {
                    byte c = local[p++];
                    if (c == '\n' || c == '\r') {
                        this.pos = p;
                        return;
                    }
                }
                this.pos = p;
            }
        }

        private boolean skipBlockComment() throws IOException {
            boolean prevStar = false;
            while (true) {
                if (pos >= limit && !refill()) return false;
                byte[] local = this.buf;
                int p = this.pos;
                int lim = this.limit;
                while (p < lim) {
                    byte c = local[p++];
                    if (prevStar && c == '/') {
                        this.pos = p;
                        return true;
                    }
                    prevStar = (c == '*');
                }
                this.pos = p;
            }
        }

        private boolean matchQuotedExtrasKey() throws IOException {
            // Fast check against "extras" (6 ASCII chars followed by '"')
            final byte[] target = {'e', 'x', 't', 'r', 'a', 's'};
            int idx = 0;
            boolean possible = true;
            while (true) {
                int c = readByte();
                if (c < 0) return false;
                if (c == '"') {
                    return possible && idx == 6;
                }
                if (c == '\\') {
                    possible = false;
                    if (readByte() < 0) return false;
                    continue;
                }
                if (possible) {
                    if (idx < 6 && c == target[idx]) {
                        idx++;
                    } else {
                        possible = false;
                    }
                }
            }
        }

        private boolean matchUnquotedExtrasKey(int firstByte) throws IOException {
            final byte[] target = {'e', 'x', 't', 'r', 'a', 's'};
            boolean possible = (firstByte == 'e');
            int idx = 1;
            while (true) {
                int p = peekByte();
                if (p < 0 || p <= ' ' || p == ':' || p == '/' || p == '#') {
                    return possible && idx == 6;
                }
                pos++;
                if (possible) {
                    if (idx < 6 && p == target[idx]) {
                        idx++;
                    } else {
                        possible = false;
                    }
                }
            }
        }

        private boolean skipValueStartingWith(int first) throws IOException {
            if (first == '{' || first == '[') {
                return skipBalancedContainer();
            }
            if (first == '"') {
                return skipStringBody();
            }
            // Primitive token (number, boolean, null)
            while (true) {
                int p = peekByte();
                if (p < 0 || p <= ' ' || p == ',' || p == '}' || p == ']' || p == '/' || p == '#') {
                    return true;
                }
                pos++;
            }
        }

        private boolean skipBalancedContainer() throws IOException {
            int depth = 1;
            while (depth > 0) {
                if (pos >= limit && !refill()) return false;
                byte[] local = this.buf;
                int p = this.pos;
                int lim = this.limit;
                while (p < lim) {
                    byte c = local[p++];
                    if (c == '"') {
                        this.pos = p;
                        if (!skipStringBody()) return false;
                        local = this.buf;
                        p = this.pos;
                        lim = this.limit;
                    } else if (c == '{' || c == '[') {
                        depth++;
                    } else if (c == '}' || c == ']') {
                        if (--depth == 0) {
                            this.pos = p;
                            return true;
                        }
                    } else if (c == '/' || c == '#') {
                        this.pos = p;
                        if (c == '#') {
                            skipLineComment();
                        } else {
                            int next = peekByte();
                            if (next == '/') {
                                pos++;
                                skipLineComment();
                            } else if (next == '*') {
                                pos++;
                                if (!skipBlockComment()) return false;
                            }
                        }
                        local = this.buf;
                        p = this.pos;
                        lim = this.limit;
                    }
                }
                this.pos = p;
            }
            return true;
        }

        private boolean skipStringBody() throws IOException {
            while (true) {
                if (pos >= limit && !refill()) return false;
                byte[] local = this.buf;
                int p = this.pos;
                int lim = this.limit;
                while (p < lim) {
                    byte c = local[p++];
                    if (c == '"') {
                        this.pos = p;
                        return true;
                    }
                    if (c == '\\') {
                        if (p < lim) {
                            p++;
                        } else {
                            this.pos = p;
                            if (!refill()) return false;
                            this.pos++;
                            local = this.buf;
                            p = this.pos;
                            lim = this.limit;
                        }
                    }
                }
                this.pos = p;
            }
        }

        @Nullable
        private String captureObjectFromOpenBrace() throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(512);
            out.write('{');
            int depth = 1;
            boolean inStr = false;
            boolean escaped = false;
            boolean inLine = false;
            boolean inBlock = false;
            boolean prevStar = false;

            while (depth > 0) {
                int c = readByte();
                if (c < 0) return null;
                if (out.size() >= MAX_EXTRAS_BYTES) return null;

                if (inLine) {
                    out.write(c);
                    if (c == '\n' || c == '\r') inLine = false;
                    continue;
                }
                if (inBlock) {
                    out.write(c);
                    if (prevStar && c == '/') {
                        inBlock = false;
                        prevStar = false;
                    } else {
                        prevStar = (c == '*');
                    }
                    continue;
                }
                if (inStr) {
                    out.write(c);
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inStr = false;
                    }
                    continue;
                }

                if (c == '"') {
                    out.write(c);
                    inStr = true;
                } else if (c == '/') {
                    int next = peekByte();
                    if (next == '/') {
                        pos++;
                        out.write('/');
                        out.write('/');
                        inLine = true;
                    } else if (next == '*') {
                        pos++;
                        out.write('/');
                        out.write('*');
                        inBlock = true;
                        prevStar = false;
                    } else {
                        out.write('/');
                    }
                } else if (c == '#') {
                    out.write('#');
                    inLine = true;
                } else {
                    out.write(c);
                    if (c == '{') {
                        depth++;
                    } else if (c == '}') {
                        depth--;
                    }
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static final class PackBuildAcc {
        String metaNamespace;
        final List<String> dependencyIds = new ArrayList<>();
        boolean modDepsSatisfied = true;
        final Set<String> assetNamespaces = new LinkedHashSet<>();
        final Set<String> zipAssetPaths = new HashSet<>();
        boolean explicitTmlForkMarker = false;
        boolean hasTmlAssetTree = false;
        boolean hasTmlNativeDisplay = false;
        final Map<ResourceLocation, String> charmJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, String> killFxJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, String> killIconJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, String> skinAddonJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, String> displayJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, String> throwableDisplayJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, IndexJsonEntry> indexEntries = new LinkedHashMap<>();
        final Map<ResourceLocation, String> throwableIndexJsons = new LinkedHashMap<>();
        final Map<ResourceLocation, JsonObject> geoExtras = new LinkedHashMap<>();
        final Set<ResourceLocation> scannedGeoPaths = new HashSet<>();

        PackBuildAcc(String defaultNamespace) {
            this.metaNamespace = defaultNamespace;
        }
    }
}
