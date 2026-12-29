package com.example.taczmeshloader.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Persistent content-addressed binary disk cache ({@code .tmesh}) for baked Bedrock {@code poly_mesh}
 * geometry and stripped metadata JSON.
 *
 * <p>Avoids re-parsing multi-megabyte coordinate arrays with Gson on subsequent game launches while
 * keeping gunpack download sizes unchanged. Weighted {@code "skin"} meshes remain untouched inside
 * the JSON payload so dynamic skinning metadata is always preserved.</p>
 */
public final class PolyMeshDiskCache {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("tml.meshCache", "true"));
    private static final byte[] MAGIC = new byte[]{'T', 'M', 'E', 'S', 'H', '0', '1', 0};
    private static final int FORMAT_VERSION = 1;
    private static final long MAX_CACHE_BYTES = 512L * 1024L * 1024L; // 512 MiB guard
    private static final String REF_KEY = "__tmesh_ref";
    private static final String VERSION_TAG = "tmv1";

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TML-Mesh-DiskCache");
        t.setDaemon(true);
        t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
        return t;
    });

    private static final AtomicLong HITS = new AtomicLong();
    private static final AtomicLong MISSES = new AtomicLong();
    private static final AtomicLong WRITES = new AtomicLong();
    private static final AtomicLong ESTIMATED_WRITTEN = new AtomicLong();
    private static volatile Path customDirOverride;

    private PolyMeshDiskCache() {}

    public static void setCustomDirOverride(@Nullable Path dir) {
        customDirOverride = dir;
    }

    public static boolean isEnabled() {
        return ENABLED;
    }

    public static long hits() {
        return HITS.get();
    }

    public static long misses() {
        return MISSES.get();
    }

    public static long writes() {
        return WRITES.get();
    }

    public static Path cacheDir() {
        Path ov = customDirOverride;
        if (ov != null) return ov;
        try {
            return FMLPaths.GAMEDIR.get().resolve("cache").resolve("tml_mesh");
        } catch (Throwable ignored) {
            return Path.of("cache", "tml_mesh");
        }
    }

    private record BakedEntry(int refId, float texW, float texH, float px, float py, float pz,
                              PolyMesh.BakedGeometry baked) {}

    public static JsonObject parseGeoJsonCached(byte[] rawBytes) throws IOException {
        if (!ENABLED || rawBytes == null || rawBytes.length == 0) {
            return parseRaw(rawBytes);
        }
        String key = computeKey(rawBytes);
        Path cachePath = cacheDir().resolve(key + ".tmesh");
        if (Files.isRegularFile(cachePath)) {
            JsonObject loaded = tryLoad(cachePath);
            if (loaded != null) {
                HITS.incrementAndGet();
                return loaded;
            }
            try {
                Files.deleteIfExists(cachePath);
            } catch (IOException ignored) {
            }
        }

        MISSES.incrementAndGet();
        JsonObject parsed = parseRaw(rawBytes);
        if (containsStaticPolyMesh(parsed)) {
            try {
                prepareAndQueueWrite(cachePath, parsed);
            } catch (Throwable t) {
                LOGGER.debug("[TML MeshCache] Skipped caching {}: {}", key, t.toString());
            }
        }
        return parsed;
    }

    public static JsonObject parseRaw(byte[] rawBytes) {
        String text = new String(rawBytes, StandardCharsets.UTF_8);
        return JsonParser.parseString(text).getAsJsonObject();
    }

    /** Returns true when a cached geo DOM still contains an unresolved stripped {@code .tmesh} bone stub. */
    public static boolean hasUnresolvedStub(@Nullable JsonObject root) {
        if (root == null || !root.has("minecraft:geometry") || !root.get("minecraft:geometry").isJsonArray()) {
            return false;
        }
        JsonArray geos = root.getAsJsonArray("minecraft:geometry");
        if (geos.isEmpty() || !geos.get(0).isJsonObject()) return false;
        JsonObject geo = geos.get(0).getAsJsonObject();
        if (!geo.has("bones") || !geo.get("bones").isJsonArray()) return false;
        for (JsonElement el : geo.getAsJsonArray("bones")) {
            if (!el.isJsonObject()) continue;
            JsonObject bone = el.getAsJsonObject();
            if (!bone.has("poly_mesh") || !bone.get("poly_mesh").isJsonObject()) continue;
            JsonObject pm = bone.getAsJsonObject("poly_mesh");
            if (pm.has(REF_KEY) && !PolyMesh.hasCachedBake(pm)) {
                return true;
            }
        }
        return false;
    }

    private static String computeKey(byte[] rawBytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(rawBytes);
            byte[] digest = md.digest();
            return VERSION_TAG + "_" + HexFormat.of().formatHex(digest, 0, 16);
        } catch (Throwable t) {
            return VERSION_TAG + "_" + Integer.toHexString(rawBytes.length);
        }
    }

    private static boolean containsStaticPolyMesh(JsonObject root) {
        if (root == null || !root.has("minecraft:geometry") || !root.get("minecraft:geometry").isJsonArray()) {
            return false;
        }
        JsonArray geos = root.getAsJsonArray("minecraft:geometry");
        if (geos.isEmpty() || !geos.get(0).isJsonObject()) return false;
        JsonObject geo = geos.get(0).getAsJsonObject();
        if (!geo.has("bones") || !geo.get("bones").isJsonArray()) return false;
        for (JsonElement el : geo.getAsJsonArray("bones")) {
            if (!el.isJsonObject()) continue;
            JsonObject b = el.getAsJsonObject();
            if (b.has("poly_mesh") && b.get("poly_mesh").isJsonObject()) {
                JsonObject pm = b.getAsJsonObject("poly_mesh");
                if (!pm.has("skin") && pm.has("positions") && pm.has("uvs") && pm.has("polys")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static JsonObject tryLoad(Path path) {
        try (InputStream raw = Files.newInputStream(path);
             DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw, 65536))) {
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            for (int i = 0; i < MAGIC.length; i++) {
                if (magic[i] != MAGIC[i]) return null;
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) return null;
            int metaLen = in.readInt();
            if (metaLen <= 0 || metaLen > 32 * 1024 * 1024) return null;
            byte[] metaBytes = new byte[metaLen];
            in.readFully(metaBytes);
            int entryCount = in.readInt();
            if (entryCount < 0 || entryCount > 65536) return null;

            List<BakedEntry> entries = new ArrayList<>(entryCount);
            for (int i = 0; i < entryCount; i++) {
                int refId = in.readInt();
                float texW = in.readFloat();
                float texH = in.readFloat();
                float px = in.readFloat();
                float py = in.readFloat();
                float pz = in.readFloat();
                boolean smooth = in.readByte() != 0;
                int vertexCount = in.readInt();
                if (vertexCount < 0 || vertexCount > 4_000_000 || (vertexCount % 3) != 0) return null;

                int byteLen = vertexCount * 8 * Float.BYTES;
                byte[] buf = new byte[byteLen];
                in.readFully(buf);
                ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                float[] x = new float[vertexCount];
                float[] y = new float[vertexCount];
                float[] z = new float[vertexCount];
                float[] nx = new float[vertexCount];
                float[] ny = new float[vertexCount];
                float[] nz = new float[vertexCount];
                float[] u = new float[vertexCount];
                float[] v = new float[vertexCount];
                for (int k = 0; k < vertexCount; k++) x[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) y[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) z[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) nx[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) ny[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) nz[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) u[k] = bb.getFloat();
                for (int k = 0; k < vertexCount; k++) v[k] = bb.getFloat();
                entries.add(new BakedEntry(refId, texW, texH, px, py, pz,
                        new PolyMesh.BakedGeometry(x, y, z, nx, ny, nz, u, v, vertexCount, smooth)));
            }

            JsonObject meta = JsonParser.parseString(new String(metaBytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!bindLoadedEntries(meta, entries)) return null;
            return meta;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean bindLoadedEntries(JsonObject meta, List<BakedEntry> entries) {
        if (!meta.has("minecraft:geometry") || !meta.get("minecraft:geometry").isJsonArray()) return false;
        JsonArray geos = meta.getAsJsonArray("minecraft:geometry");
        if (geos.isEmpty() || !geos.get(0).isJsonObject()) return false;
        JsonObject geo = geos.get(0).getAsJsonObject();
        if (!geo.has("bones") || !geo.get("bones").isJsonArray()) return false;

        Map<Integer, BakedEntry> byId = new java.util.HashMap<>(entries.size() * 2);
        for (BakedEntry e : entries) byId.put(e.refId, e);

        int bound = 0;
        for (JsonElement el : geo.getAsJsonArray("bones")) {
            if (!el.isJsonObject()) continue;
            JsonObject bone = el.getAsJsonObject();
            if (!bone.has("poly_mesh") || !bone.get("poly_mesh").isJsonObject()) continue;
            JsonObject pm = bone.getAsJsonObject("poly_mesh");
            if (!pm.has(REF_KEY)) continue;
            int refId = pm.get(REF_KEY).getAsInt();
            BakedEntry e = byId.get(refId);
            if (e == null) return false;
            PolyMesh.registerPrebakedGeometry(pm, e.texW, e.texH, e.px, e.py, e.pz, e.baked);
            bound++;
        }
        return bound == entries.size();
    }

    private static void prepareAndQueueWrite(Path cachePath, JsonObject originalRoot) {
        if (ESTIMATED_WRITTEN.get() >= MAX_CACHE_BYTES) return;
        JsonArray origGeos = originalRoot.getAsJsonArray("minecraft:geometry");
        JsonObject origGeo = origGeos.get(0).getAsJsonObject();
        if (!origGeo.has("description") || !origGeo.get("description").isJsonObject()) return;
        JsonObject desc = origGeo.getAsJsonObject("description");
        if (!desc.has("texture_width") || !desc.has("texture_height")) return;
        float texW = desc.get("texture_width").getAsFloat();
        float texH = desc.get("texture_height").getAsFloat();
        JsonArray origBones = origGeo.getAsJsonArray("bones");

        // Precompute absolute bone pivots matching PolyMeshModel's bone hierarchy convention.
        Map<String, float[]> bonePivots = new java.util.HashMap<>(origBones.size() * 2);
        for (JsonElement el : origBones) {
            if (!el.isJsonObject()) continue;
            JsonObject b = el.getAsJsonObject();
            if (!b.has("name")) continue;
            float[] piv = new float[]{0f, 0f, 0f};
            if (b.has("pivot") && b.get("pivot").isJsonArray()) {
                JsonArray pa = b.getAsJsonArray("pivot");
                if (pa.size() >= 3) {
                    piv[0] = pa.get(0).getAsFloat();
                    piv[1] = pa.get(1).getAsFloat();
                    piv[2] = pa.get(2).getAsFloat();
                }
            }
            bonePivots.put(b.get("name").getAsString(), piv);
        }

        // Build stripped metadata JSON without mutating originalRoot (which callers use for baking).
        JsonObject metaRoot = new JsonObject();
        for (var e : originalRoot.entrySet()) {
            if (!"minecraft:geometry".equals(e.getKey())) {
                metaRoot.add(e.getKey(), e.getValue());
            }
        }
        JsonArray metaGeos = new JsonArray();
        JsonObject metaGeo = new JsonObject();
        for (var e : origGeo.entrySet()) {
            if (!"bones".equals(e.getKey())) {
                metaGeo.add(e.getKey(), e.getValue());
            }
        }
        JsonArray metaBones = new JsonArray();
        List<BakedEntry> entries = new ArrayList<>();
        int nextRefId = 1;

        for (JsonElement el : origBones) {
            if (!el.isJsonObject()) {
                metaBones.add(el);
                continue;
            }
            JsonObject origBone = el.getAsJsonObject();
            if (origBone.has("poly_mesh") && origBone.get("poly_mesh").isJsonObject()) {
                JsonObject origPm = origBone.getAsJsonObject("poly_mesh");
                if (!origPm.has("skin") && origPm.has("positions") && origPm.has("uvs") && origPm.has("polys")) {
                    String name = origBone.has("name") ? origBone.get("name").getAsString() : "";
                    float[] piv = bonePivots.getOrDefault(name, new float[]{0f, 0f, 0f});
                    PolyMesh.BakedGeometry baked = PolyMesh.lookupBakedGeometry(origPm, texW, texH, piv[0], piv[1], piv[2]);
                    if (baked == null) {
                        baked = PolyMesh.bakeGeometry(origPm, texW, texH, piv[0], piv[1], piv[2]);
                        PolyMesh.registerPrebakedGeometry(origPm, texW, texH, piv[0], piv[1], piv[2], baked);
                    }
                    int refId = nextRefId++;
                    entries.add(new BakedEntry(refId, texW, texH, piv[0], piv[1], piv[2], baked));

                    JsonObject stubPm = new JsonObject();
                    for (var pe : origPm.entrySet()) {
                        String pk = pe.getKey();
                        if (!"positions".equals(pk) && !"normals".equals(pk) && !"uvs".equals(pk) && !"polys".equals(pk)) {
                            stubPm.add(pk, pe.getValue());
                        }
                    }
                    stubPm.addProperty(REF_KEY, refId);

                    JsonObject metaBone = new JsonObject();
                    for (var be : origBone.entrySet()) {
                        if ("poly_mesh".equals(be.getKey())) {
                            metaBone.add("poly_mesh", stubPm);
                        } else {
                            metaBone.add(be.getKey(), be.getValue());
                        }
                    }
                    metaBones.add(metaBone);
                    continue;
                }
            }
            metaBones.add(origBone);
        }
        if (entries.isEmpty()) return;
        metaGeo.add("bones", metaBones);
        metaGeos.add(metaGeo);
        for (int i = 1; i < origGeos.size(); i++) {
            metaGeos.add(origGeos.get(i));
        }
        metaRoot.add("minecraft:geometry", metaGeos);

        byte[] metaBytes = metaRoot.toString().getBytes(StandardCharsets.UTF_8);
        IO_EXECUTOR.submit(() -> writeFileAsync(cachePath, metaBytes, entries));
    }

    private static void writeFileAsync(Path target, byte[] metaBytes, List<BakedEntry> entries) {
        if (ESTIMATED_WRITTEN.get() >= MAX_CACHE_BYTES) return;
        Path dir = target.getParent();
        Path tmp = null;
        try {
            if (dir != null) Files.createDirectories(dir);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(metaBytes.length + 1024);
            try (DataOutputStream out = new DataOutputStream(bos)) {
                out.write(MAGIC);
                out.writeInt(FORMAT_VERSION);
                out.writeInt(metaBytes.length);
                out.write(metaBytes);
                out.writeInt(entries.size());
                for (BakedEntry e : entries) {
                    PolyMesh.BakedGeometry b = e.baked;
                    int vc = b.vertexCount();
                    out.writeInt(e.refId);
                    out.writeFloat(e.texW);
                    out.writeFloat(e.texH);
                    out.writeFloat(e.px);
                    out.writeFloat(e.py);
                    out.writeFloat(e.pz);
                    out.writeByte(b.smoothNormals() ? 1 : 0);
                    out.writeInt(vc);
                    ByteBuffer bb = ByteBuffer.allocate(vc * 8 * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.x()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.y()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.z()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.nx()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.ny()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.nz()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.u()[k]);
                    for (int k = 0; k < vc; k++) bb.putFloat(b.v()[k]);
                    out.write(bb.array());
                }
            }
            byte[] payload = bos.toByteArray();
            if (ESTIMATED_WRITTEN.addAndGet(payload.length) > MAX_CACHE_BYTES) {
                ESTIMATED_WRITTEN.addAndGet(-payload.length);
                return;
            }
            tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
            Files.write(tmp, payload);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            WRITES.incrementAndGet();
        } catch (Throwable t) {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
            LOGGER.debug("[TML MeshCache] Failed writing {}: {}", target, t.toString());
        }
    }
}
