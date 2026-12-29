package com.example.taczmeshloader.tacz;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import javax.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Streaming 8KB probe and shared DOM cache for Bedrock {@code .geo.json} files.
 *
 * <p>Uses Gson's streaming {@link JsonReader} over an 8KB buffer and aborts immediately upon seeing
 * a {@code "poly_mesh"} (or native skeletal/rig marker) property token instead of materializing multi-megabyte
 * coordinate arrays into Strings or DOM trees.</p>
 */
public final class GeoMeshProbe {

    public static final int STREAM_BUFFER_BYTES = 8192;
    public static final int MARKER_POLY_MESH = 1 << 0;
    public static final int MARKER_NZM_NATIVE = 1 << 1;
    public static final int MARKER_RIG = 1 << 2;

    private static final String KEY_POLY_MESH = "poly_mesh";
    private static final String KEY_NZM_NATIVE = "nzm_native";
    private static final String KEY_RIG = "rig";

    private static final int MAX_CACHE_ENTRIES = 32;
    private static WeakReference<ResourceManager> lastResourceManager = new WeakReference<>(null);
    private static final Map<ResourceLocation, SoftReference<JsonObject>> GEO_CACHE =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, SoftReference<JsonObject>> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };
    private static final Map<ResourceLocation, SoftReference<JsonObject>> GEO_HANDOFF =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, SoftReference<JsonObject>> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    private GeoMeshProbe() {}

    /** Alias matching {@link #containsPolyMesh(ResourceLocation)}. */
    public static boolean hasPolyMesh(@Nullable ResourceLocation geoPath) {
        return containsPolyMesh(geoPath);
    }

    /** Returns true if {@code geoPath} exists and contains a {@code "poly_mesh"} property token. */
    public static boolean containsPolyMesh(@Nullable ResourceLocation geoPath) {
        return containsMarker(geoPath, MARKER_POLY_MESH);
    }

    /** Returns true if {@code geoPath} contains any of {@code poly_mesh}, {@code nzm_native}, or {@code rig}. */
    public static boolean containsAnyMarker(@Nullable ResourceLocation geoPath) {
        return containsMarker(geoPath, MARKER_POLY_MESH | MARKER_NZM_NATIVE | MARKER_RIG);
    }

    private static boolean containsMarker(@Nullable ResourceLocation geoPath, int targetMask) {
        if (geoPath == null) return false;
        try {
            ResourceManager rm = Minecraft.getInstance().getResourceManager();
            Optional<Resource> resource = rm.getResource(geoPath);
            if (resource.isEmpty()) return false;
            try (InputStream in = resource.get().open()) {
                return containsMarker(in, targetMask);
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Streaming 8KB probe over a raw {@link InputStream}; exits immediately on first matching token. */
    public static boolean containsPolyMesh(InputStream in) throws IOException {
        return containsMarker(in, MARKER_POLY_MESH);
    }

    /** Streaming 8KB probe over a raw {@link Reader}; exits immediately on first {@code "poly_mesh"} token. */
    public static boolean containsPolyMesh(Reader rawReader) throws IOException {
        return containsMarker(rawReader, MARKER_POLY_MESH);
    }

    public static boolean containsMarker(InputStream in, int targetMask) throws IOException {
        if (in == null || targetMask == 0) return false;
        try (BufferedInputStream bis = new BufferedInputStream(in, STREAM_BUFFER_BYTES);
             InputStreamReader isr = new InputStreamReader(bis, StandardCharsets.UTF_8);
             BufferedReader br = new BufferedReader(isr, STREAM_BUFFER_BYTES)) {
            return scanForMarker(br, targetMask) != 0;
        }
    }

    public static boolean containsMarker(Reader rawReader, int targetMask) throws IOException {
        if (rawReader == null || targetMask == 0) return false;
        BufferedReader br = rawReader instanceof BufferedReader b
                ? b
                : new BufferedReader(rawReader, STREAM_BUFFER_BYTES);
        return scanForMarker(br, targetMask) != 0;
    }

    private static int scanForMarker(BufferedReader br, int targetMask) throws IOException {
        JsonReader jr = new JsonReader(br);
        jr.setLenient(true);
        while (true) {
            JsonToken tok = jr.peek();
            switch (tok) {
                case BEGIN_OBJECT -> jr.beginObject();
                case END_OBJECT -> jr.endObject();
                case BEGIN_ARRAY -> jr.beginArray();
                case END_ARRAY -> jr.endArray();
                case NAME -> {
                    String name = jr.nextName();
                    if ((targetMask & MARKER_POLY_MESH) != 0 && KEY_POLY_MESH.equals(name)) {
                        return MARKER_POLY_MESH;
                    }
                    if ((targetMask & MARKER_NZM_NATIVE) != 0 && KEY_NZM_NATIVE.equals(name)) {
                        return MARKER_NZM_NATIVE;
                    }
                    if ((targetMask & MARKER_RIG) != 0 && KEY_RIG.equals(name)) {
                        return MARKER_RIG;
                    }
                    // Skip non-geometry subtrees completely without descending into cube arrays.
                    if ("cubes".equals(name) || "locators".equals(name) || "uv".equals(name)
                            || "visible_bounds_offset".equals(name) || "origin".equals(name)
                            || "size".equals(name) || "pivot".equals(name) || "rotation".equals(name)) {
                        jr.skipValue();
                    }
                }
                case END_DOCUMENT -> {
                    return 0;
                }
                default -> jr.skipValue();
            }
        }
    }

    // =========================================================================
    // Shared / Single-Shot Geo DOM Parse Cache
    // =========================================================================

    private static void syncResourceManagerLocked(ResourceManager rm) {
        if (rm != null && lastResourceManager.get() != rm) {
            GEO_CACHE.clear();
            GEO_HANDOFF.clear();
            lastResourceManager = new WeakReference<>(rm);
        }
    }

    /**
     * Reads and caches the parsed {@link JsonObject} for {@code geoPath} across multiple subsystems
     * loading the same model during resource pack / weapon initialization.
     */
    public static JsonObject readGeoJsonCached(ResourceManager rm, ResourceLocation geoPath) throws IOException {
        synchronized (GEO_CACHE) {
            syncResourceManagerLocked(rm);
            SoftReference<JsonObject> ref = GEO_CACHE.get(geoPath);
            JsonObject cached = ref != null ? ref.get() : null;
            if (cached != null && !com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(cached)) {
                return cached;
            }
            if (cached != null) {
                GEO_CACHE.remove(geoPath);
            }
        }
        Resource resource = rm.getResource(geoPath).orElseThrow();
        JsonObject parsed;
        try (InputStream in = resource.open()) {
            byte[] rawBytes = in.readAllBytes();
            parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(rawBytes);
            if (com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(parsed)) {
                parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseRaw(rawBytes);
            }
        }
        if (parsed != null && (parsed.has("extras") || parsed.has(KEY_NZM_NATIVE) || parsed.has(KEY_RIG))) {
            com.example.taczmeshloader.client.TmlPackOwnership.registerRuntimeOwnedNamespace(geoPath.getNamespace());
        }
        synchronized (GEO_CACHE) {
            syncResourceManagerLocked(rm);
            SoftReference<JsonObject> sr = new SoftReference<>(parsed);
            GEO_CACHE.put(geoPath, sr);
            GEO_HANDOFF.put(geoPath, sr);
        }
        return parsed;
    }

    /**
     * Single-shot handoff parse cache: returns (and consumes) a pre-parsed {@link JsonObject}
     * if available, otherwise reads and parses once.
     */
    public static JsonObject takeOrReadGeoJson(ResourceManager rm, ResourceLocation geoPath) throws IOException {
        synchronized (GEO_CACHE) {
            syncResourceManagerLocked(rm);
            SoftReference<JsonObject> ref = GEO_HANDOFF.remove(geoPath);
            JsonObject handed = ref != null ? ref.get() : null;
            if (handed != null && !com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(handed)) {
                return handed;
            }
            SoftReference<JsonObject> cachedRef = GEO_CACHE.get(geoPath);
            JsonObject cached = cachedRef != null ? cachedRef.get() : null;
            if (cached != null && !com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(cached)) {
                return cached;
            }
            if (cached != null) {
                GEO_CACHE.remove(geoPath);
            }
        }
        Resource resource = rm.getResource(geoPath).orElseThrow();
        JsonObject parsed;
        try (InputStream in = resource.open()) {
            byte[] rawBytes = in.readAllBytes();
            parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(rawBytes);
            if (com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(parsed)) {
                parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseRaw(rawBytes);
            }
        }
        if (parsed != null && (parsed.has("extras") || parsed.has(KEY_NZM_NATIVE) || parsed.has(KEY_RIG))) {
            com.example.taczmeshloader.client.TmlPackOwnership.registerRuntimeOwnedNamespace(geoPath.getNamespace());
        }
        synchronized (GEO_CACHE) {
            syncResourceManagerLocked(rm);
            GEO_CACHE.put(geoPath, new SoftReference<>(parsed));
        }
        return parsed;
    }

    /** Stores a parsed geo DOM into the single-shot handoff + LRU cache for downstream consumers. */
    public static void putGeoJsonHandoff(ResourceLocation geoPath, JsonObject parsed) {
        if (geoPath == null || parsed == null) return;
        synchronized (GEO_CACHE) {
            SoftReference<JsonObject> sr = new SoftReference<>(parsed);
            GEO_HANDOFF.put(geoPath, sr);
            GEO_CACHE.put(geoPath, sr);
        }
    }

    /** Test/benchmark overload avoiding Minecraft {@link ResourceManager} dependencies. */
    public static JsonObject takeOrParseGeoJson(ResourceLocation key, Supplier<Reader> readerSupplier) throws IOException {
        synchronized (GEO_CACHE) {
            SoftReference<JsonObject> ref = GEO_HANDOFF.remove(key);
            JsonObject handed = ref != null ? ref.get() : null;
            if (handed != null) return handed;
            SoftReference<JsonObject> cachedRef = GEO_CACHE.get(key);
            JsonObject cached = cachedRef != null ? cachedRef.get() : null;
            if (cached != null) return cached;
        }
        JsonObject parsed;
        try (Reader raw = readerSupplier.get();
             BufferedReader br = raw instanceof BufferedReader b ? b : new BufferedReader(raw, STREAM_BUFFER_BYTES)) {
            parsed = JsonParser.parseReader(br).getAsJsonObject();
        }
        synchronized (GEO_CACHE) {
            GEO_CACHE.put(key, new SoftReference<>(parsed));
        }
        return parsed;
    }

    public static void clearCache() {
        synchronized (GEO_CACHE) {
            GEO_CACHE.clear();
            GEO_HANDOFF.clear();
        }
    }
}
