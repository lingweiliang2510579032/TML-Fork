package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.client.TmlPackOwnership;
import com.example.taczmeshloader.core.PolyMesh;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LrDisplayInstanceMixin から呼ばれる静的ヘルパークラス。
 *
 * <p>Mixinクラス自身（com.example.taczmeshloader.mixin.* 配下）は
 * 他クラスから直接参照できないというMixinの制約があるため、
 * ヘルパーロジックをMixinパッケージの外であるこのクラスに分離している。</p>
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class LrPolyMeshInjector {

    private static final org.apache.logging.log4j.Logger LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");

    private static final Cache<ResourceLocation, JsonObject> GEO_JSON_CACHE =
            CacheBuilder.newBuilder().softValues().build();

    private LrPolyMeshInjector() {}

    @SubscribeEvent
    public static void registerReloadListener(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Void>() {
            @Override
            protected Void prepare(ResourceManager resources, ProfilerFiller profiler) {
                GEO_JSON_CACHE.invalidateAll();
                PolyMesh.clearBakeCache();
                TmlPackOwnership.ensureDiskScanned();
                var found = resources.listResources("geo_models", id -> {
                    String path = id.getPath();
                    return path.endsWith(".json")
                            && (path.startsWith("geo_models/melee/") || path.startsWith("geo_models/throwable/"))
                            && TmlPackOwnership.isOwnedNamespace(id.getNamespace());
                });
                List<CompletableFuture<Void>> futures = new ArrayList<>(found.size());
                for (var entry : found.entrySet()) {
                    ResourceLocation id = entry.getKey();
                    futures.add(CompletableFuture.runAsync(() -> {
                        try (var in = entry.getValue().open()) {
                            JsonObject obj = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(
                                    in.readAllBytes());
                            GEO_JSON_CACHE.put(id, obj);
                            prebakeGeoMeshes(obj);
                        } catch (Exception ex) {
                            LOG.warn("[MeshyLoader] Failed async geo prepare for {}", id, ex);
                        }
                    }, Util.backgroundExecutor()));
                }
                CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
                return null;
            }

            @Override
            protected void apply(Void unused, ResourceManager resources, ProfilerFiller profiler) {
                // Prepared asynchronously; LrPolyMeshModel reuses cached JsonObjects and baked PolyMesh buffers.
            }
        });
    }

    private static void prebakeGeoMeshes(JsonObject rawJson) {
        try {
            if (!rawJson.has("minecraft:geometry") || !rawJson.get("minecraft:geometry").isJsonArray()) return;
            var geomArr = rawJson.getAsJsonArray("minecraft:geometry");
            if (geomArr.isEmpty()) return;
            JsonObject geo = geomArr.get(0).getAsJsonObject();
            JsonObject desc = geo.has("description") && geo.get("description").isJsonObject()
                    ? geo.getAsJsonObject("description") : null;
            float texW = desc != null && desc.has("texture_width") ? desc.get("texture_width").getAsFloat() : 64f;
            float texH = desc != null && desc.has("texture_height") ? desc.get("texture_height").getAsFloat() : 64f;
            if (!geo.has("bones") || !geo.get("bones").isJsonArray()) return;
            for (JsonElement boneEl : geo.getAsJsonArray("bones")) {
                if (!boneEl.isJsonObject()) continue;
                JsonObject bone = boneEl.getAsJsonObject();
                if (!bone.has("poly_mesh") || !bone.get("poly_mesh").isJsonObject()) continue;
                float[] pivot = new float[]{0f, 0f, 0f};
                if (bone.has("pivot") && bone.get("pivot").isJsonArray()) {
                    var p = bone.getAsJsonArray("pivot");
                    if (p.size() >= 3) {
                        pivot[0] = p.get(0).getAsFloat();
                        pivot[1] = p.get(1).getAsFloat();
                        pivot[2] = p.get(2).getAsFloat();
                    }
                }
                new PolyMesh(bone.getAsJsonObject("poly_mesh"), texW, texH, pivot);
            }
        } catch (Throwable ignored) {
            // Fall back cleanly if any exotic bone schema does not match standard pivot/texture rules.
        }
    }

    public static void invalidateCache() {
        GEO_JSON_CACHE.invalidateAll();
    }

    public static JsonObject parseGeoJsonFresh(ResourceLocation geoPath, ResourceManager resources) throws IOException {
        var resource = resources.getResource(geoPath).orElseThrow();
        try (var in = resource.open()) {
            JsonObject fresh = com.example.taczmeshloader.core.PolyMeshDiskCache.parseRaw(in.readAllBytes());
            GEO_JSON_CACHE.put(geoPath, fresh);
            return fresh;
        }
    }

    public static JsonObject getOrParseGeoJson(ResourceLocation geoPath, ResourceManager resources) throws IOException {
        JsonObject cached = GEO_JSON_CACHE.getIfPresent(geoPath);
        if (cached != null) {
            if (!com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(cached)) {
                return cached;
            }
            LOG.warn("[MeshyLoader] Evicting stale .tmesh stub from GEO_JSON_CACHE and reloading: {}", geoPath);
            GEO_JSON_CACHE.invalidate(geoPath);
        }
        var resource = resources.getResource(geoPath).orElseThrow();
        try (var in = resource.open()) {
            byte[] rawBytes = in.readAllBytes();
            JsonObject parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(rawBytes);
            if (com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(parsed)) {
                LOG.warn("[MeshyLoader] Detected unresolved .tmesh stub after cached parse for {}; reading raw JSON", geoPath);
                parsed = com.example.taczmeshloader.core.PolyMeshDiskCache.parseRaw(rawBytes);
                GEO_JSON_CACHE.put(geoPath, parsed);
                return parsed;
            }
            JsonObject raced = GEO_JSON_CACHE.asMap().putIfAbsent(geoPath, parsed);
            return raced != null && !com.example.taczmeshloader.core.PolyMeshDiskCache.hasUnresolvedStub(raced)
                    ? raced : parsed;
        }
    }

    /**
     * DisplayInstance の model フィールドを LrPolyMeshModel に差し替える。
     *
     * <p>geo_models/ 以下に対応する geo.json が存在しない場合は何もしない（後方互換）。</p>
     *
     * @param modelLocation  display JSON の "model" フィールド値
     * @param rawTexLocation display JSON の "texture" フィールド値（textures/ プレフィックスなし）
     * @param displayInstance 上書き対象の DisplayInstance
     * @param displayClass    リフレクション用クラス参照
     */
    public static void tryInject(
            ResourceLocation modelLocation,
            ResourceLocation rawTexLocation,
            Object displayInstance,
            Class<?> displayClass) {

        if (modelLocation == null) return;

        // display JSON の "model": "mypack:melee/knife"
        // → geo_models/melee/knife.json を探す
        ResourceLocation geoPath = new ResourceLocation(
                modelLocation.getNamespace(),
                "geo_models/" + modelLocation.getPath() + ".json"
        );

        if (!com.example.taczmeshloader.tacz.GeoMeshProbe.containsPolyMesh(geoPath)) {
            return; // geo.json が存在しない、または poly_mesh を含まない場合は通常の CustomBedrockModel を使う
        }

        BedrockModelPOJO modelPOJO = ClientAssetsManager.INSTANCE.getBedrockModelPOJO(modelLocation);
        if (modelPOJO == null) return;

        BedrockVersion version = BedrockVersion.isLegacyVersion(modelPOJO)
                ? BedrockVersion.LEGACY : BedrockVersion.NEW;

        // テクスチャパスを textures/〜.png 形式に変換（LesRaisins の create() と同じ変換）
        ResourceLocation texture = rawTexLocation == null ? null
                : new ResourceLocation(rawTexLocation.getNamespace(),
                                       "textures/" + rawTexLocation.getPath() + ".png");

        LrPolyMeshModel polyModel = new LrPolyMeshModel(modelPOJO, version);
        polyModel.loadPolyMesh(geoPath, texture);
        if (!polyModel.hasPolyMesh()) return;

        // リフレクションで DisplayInstance の private model フィールドを上書き
        try {
            Field field = findField(displayClass, "model");
            field.setAccessible(true);
            field.set(displayInstance, polyModel);
        } catch (Exception e) {
            LOG.error("[MeshyLoader] Failed to inject LrPolyMeshModel into {}",
                    displayClass.getSimpleName(), e);
        }
    }

    private static Field findField(Class<?> clazz, String name) throws NoSuchFieldException {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try { return c.getDeclaredField(name); }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name + " not found in " + clazz.getName());
    }
}
