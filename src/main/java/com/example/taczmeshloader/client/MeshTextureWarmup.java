package com.example.taczmeshloader.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Discovers explicit preload lists and auto-scans gunpack display/geo/FX/surface/dissolve textures
 * across all loaded namespaces, warming explicit lists during resource reload and uploading
 * auto-discovered textures under a strict per-tick time budget (with equip priority) to prevent
 * 200ms+ first-switch spikes.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class MeshTextureWarmup extends SimplePreparableReloadListener<MeshTextureWarmup.WarmupPlan> {
    private static final Logger LOGGER = LogManager.getLogger("MeshyLoader");
    private static final long TICK_BUDGET_NS = 2_000_000L;
    private static final long EQUIP_BUDGET_NS = 4_000_000L;
    private static final int TICK_MAX_TEXTURES = 4;

    public static final class WarmupPlan {
        final Map<ResourceLocation, Boolean> immediatePreloads = new LinkedHashMap<>();
        final Map<ResourceLocation, Boolean> autoTextures = new LinkedHashMap<>();
        final Map<ResourceLocation, Boolean> uiIcons = new LinkedHashMap<>();
        final Map<ResourceLocation, List<ResourceLocation>> geoTextures = new HashMap<>();
        final Map<ResourceLocation, ResourceLocation> gunDisplayToGeo = new HashMap<>();
        final Map<ResourceLocation, ResourceLocation> meleeDisplayToGeo = new HashMap<>();
        final Map<ResourceLocation, GunSkinCatalog.Info> geoSkins = new HashMap<>();
        final Set<ResourceLocation> nativeModelIds = new LinkedHashSet<>();
    }

    private static final Deque<ResourceLocation> PENDING_QUEUE = new ArrayDeque<>();
    private static final Map<ResourceLocation, Boolean> PENDING_PBR = new HashMap<>();
    private static final Set<ResourceLocation> WARMED_SET = new HashSet<>();
    private static volatile Map<ResourceLocation, List<ResourceLocation>> GEO_TEXTURES = Map.of();
    private static volatile Set<ResourceLocation> KNOWN_PBR_TEXTURES = Set.of();
    private static ResourceLocation lastEquippedGeo = null;

    public static List<ResourceLocation> getTexturesForGeo(ResourceLocation geoId) {
        return geoId == null ? List.of() : GEO_TEXTURES.getOrDefault(geoId, List.of());
    }

    public static boolean hasKnownPbr(ResourceLocation texture) {
        return texture != null && KNOWN_PBR_TEXTURES.contains(texture);
    }

    @SubscribeEvent
    public static void register(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new MeshTextureWarmup());
    }

    @Override
    protected WarmupPlan prepare(ResourceManager resources, ProfilerFiller profiler) {
        com.example.taczmeshloader.nzmfx.ExGunFxProfile.invalidate();
        com.example.taczmeshloader.nzmrender.NativeGunModel.invalidatePreloadCache();
        TmlAsyncTexturePreloader.clear();
        TmlTextureQuality.clearTracking();
        WarmupPlan plan = new WarmupPlan();

        // Discover TML-Fork pack ownership from <gameDir>/tacz + active ResourceManager packs first
        // so third-party cube/mesh gunpacks are completely isolated from TML-Fork warmup & scaling.
        TmlPackOwnership.refreshFromDisk(TmlPackOwnership.resolveDefaultTaczDirSafe());
        Map<ResourceLocation, Resource> preloadResources =
                resources.listResources("tml_texture_preload", id -> id.getPath().endsWith(".json"));
        Map<ResourceLocation, Resource> skinAddonResources =
                resources.listResources("tml_skin_addons", id -> id.getPath().endsWith(".json"));
        Map<ResourceLocation, Resource> nzmNativeResources =
                resources.listResources("nzm_native", id -> id.getPath().endsWith(".json"));
        Map<ResourceLocation, Resource> tmlResources =
                resources.listResources("tml", id -> id.getPath().endsWith(".json"));
        Map<ResourceLocation, Resource> displayResources =
                resources.listResources("display", id -> id.getPath().endsWith(".json"));
        Map<ResourceLocation, Resource> geoResources =
                resources.listResources("geo_models", id -> id.getPath().endsWith(".json"));

        TmlSkinAddonRegistry.reloadFromResources(resources);

        Set<String> resourceOwnedNs = new HashSet<>();
        for (ResourceLocation id : preloadResources.keySet()) resourceOwnedNs.add(id.getNamespace());
        for (ResourceLocation id : skinAddonResources.keySet()) resourceOwnedNs.add(id.getNamespace());
        for (TmlSkinAddonRegistry.AddonManifest manifest : TmlSkinAddonRegistry.allManifests()) {
            resourceOwnedNs.add(manifest.addonId.getNamespace());
        }
        for (ResourceLocation id : nzmNativeResources.keySet()) resourceOwnedNs.add(id.getNamespace());
        for (ResourceLocation id : tmlResources.keySet()) resourceOwnedNs.add(id.getNamespace());
        for (String ns : resources.getNamespaces()) {
            if (TmlPackOwnership.isProtectedNamespace(ns)
                    || TmlPackOwnership.isOwnedNamespace(ns)
                    || resourceOwnedNs.contains(ns)) {
                continue;
            }
            if (resources.getResource(new ResourceLocation(ns, "tml_fork.json")).isPresent()) {
                resourceOwnedNs.add(ns);
            }
        }
        for (Map.Entry<ResourceLocation, Resource> entry : geoResources.entrySet()) {
            ResourceLocation geoId = entry.getKey();
            String ns = geoId.getNamespace();
            if (TmlPackOwnership.isProtectedNamespace(ns)
                    || TmlPackOwnership.isOwnedNamespace(ns)
                    || resourceOwnedNs.contains(ns)) {
                continue;
            }
            TmlGunpackScanner.CachedGeoExtras cached = TmlGunpackScanner.lookupCachedGeoExtras(geoId);
            if (cached != null) {
                if (cached.extras() != null && cached.extras().size() > 0) {
                    resourceOwnedNs.add(ns);
                }
                continue;
            }
            try (var is = entry.getValue().open()) {
                var extras = TmlGunpackScanner.extractGeoExtras(is);
                if (extras != null && extras.size() > 0) {
                    resourceOwnedNs.add(ns);
                }
            } catch (Exception ignored) {
            }
        }
        TmlPackOwnership.replaceResourceOwnedNamespaces(resourceOwnedNs);

        // 1. Explicit preload lists (warmed synchronously behind loading screen)
        preloadResources.forEach((id, resource) -> {
            try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                var root = JsonParser.parseReader(reader).getAsJsonObject();
                if (!root.has("textures") || !root.get("textures").isJsonArray()) return;
                for (var element : root.getAsJsonArray("textures")) {
                    var entry = element.getAsJsonObject();
                    ResourceLocation texture = ResourceLocation.tryParse(entry.get("texture").getAsString());
                    if (!isValidDirectPath(texture)) continue;
                    TmlPackOwnership.registerOwnedResource(texture);
                    boolean pbr = (entry.has("pbr") && entry.get("pbr").getAsBoolean())
                            || hasIrisPbrCompanion(resources, texture);
                    plan.immediatePreloads.merge(texture, pbr, (a, b) -> a || b);
                }
            } catch (Exception error) {
                LOGGER.warn("[TextureWarmup] Invalid list {}", id);
            }
        });

        // 2. Display JSONs for verified TML-Fork namespaces ONLY
        displayResources.forEach((id, resource) -> {
            if (TmlPackOwnership.isOwnedNamespace(id.getNamespace())) {
                scanDisplayJson(id, resource, resources, plan);
            }
        });

        // 3. Geo JSONs for verified TML-Fork namespaces ONLY
        geoResources.forEach((id, resource) -> {
            if (TmlPackOwnership.isOwnedNamespace(id.getNamespace())) {
                scanGeoJson(id, resource, resources, plan);
            }
        });

        // 4. Optional native FX profiles & TML charm/killfx configs
        nzmNativeResources.forEach((id, resource) -> scanGenericJsonStrings(resource, resources, plan, null));
        tmlResources.forEach((id, resource) -> scanGenericJsonStrings(resource, resources, plan, null));

        // 5. Cross-pack external skin addons (tml_skin_addons/*.json)
        mergeSkinAddonsIntoWarmupPlan(resources, plan);

        return plan;
    }

    private static void mergeSkinAddonsIntoWarmupPlan(ResourceManager resources, WarmupPlan plan) {
        List<TmlSkinAddonRegistry.AddonManifest> manifests = TmlSkinAddonRegistry.allManifests();
        if (manifests.isEmpty()) return;
        for (TmlSkinAddonRegistry.AddonManifest manifest : manifests) {
            ResourceLocation targetGeo = manifest.targetGeo;
            Set<ResourceLocation> geoBucket = new LinkedHashSet<>(plan.geoTextures.getOrDefault(targetGeo, List.of()));
            for (TmlSkinAddonRegistry.AddonSkinEntry skin : manifest.skins) {
                if (skin.textureFile != null) {
                    recordResolvedTexture(skin.textureFile, resources, plan, geoBucket);
                }
                if (skin.iconFile != null) {
                    recordResolvedUiTexture(skin.iconFile, resources, plan);
                    recordResolvedTexture(skin.iconFile, resources, plan, geoBucket);
                }
                if (skin.slotFile != null) {
                    recordResolvedUiTexture(skin.slotFile, resources, plan);
                    recordResolvedTexture(skin.slotFile, resources, plan, geoBucket);
                }
                mergeOverrideGeoBucket(skin.model, plan, geoBucket);
                mergeOverrideGeoBucket(skin.displayModel, plan, geoBucket);
                if (skin.thirdPersonHandModels != null) {
                    if (skin.thirdPersonHandModels.has("right") && skin.thirdPersonHandModels.get("right").isJsonPrimitive()) {
                        mergeOverrideGeoBucket(skin.thirdPersonHandModels.get("right").getAsString(), plan, geoBucket);
                    }
                    if (skin.thirdPersonHandModels.has("left") && skin.thirdPersonHandModels.get("left").isJsonPrimitive()) {
                        mergeOverrideGeoBucket(skin.thirdPersonHandModels.get("left").getAsString(), plan, geoBucket);
                    }
                }
            }
            for (Map<String, String> perBone : manifest.boneTextures.values()) {
                for (String rawTex : perBone.values()) {
                    recordTexture(rawTex, resources, plan, geoBucket);
                }
            }
            for (com.google.gson.JsonObject surfObj : manifest.surfaces.values()) {
                collectTextureStringsFromElement(surfObj, "surface", resources, plan, geoBucket);
            }
            if (manifest.fxEmitters != null) {
                collectTextureStringsFromElement(manifest.fxEmitters, "fx", resources, plan, geoBucket);
            }
            if (!geoBucket.isEmpty()) {
                plan.geoTextures.put(targetGeo, List.copyOf(geoBucket));
            }
        }
    }

    private static void mergeOverrideGeoBucket(@javax.annotation.Nullable String rawModel,
                                               WarmupPlan plan,
                                               Set<ResourceLocation> targetBucket) {
        ResourceLocation overrideGeo = TmlSkinAddonRegistry.normalizeGeoLocation(rawModel);
        if (overrideGeo == null) return;
        List<ResourceLocation> overrideTextures = plan.geoTextures.get(overrideGeo);
        if (overrideTextures != null && !overrideTextures.isEmpty()) {
            targetBucket.addAll(overrideTextures);
        }
    }

    private static void recordResolvedUiTexture(ResourceLocation loc, ResourceManager resources, WarmupPlan plan) {
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc) || resources.getResource(loc).isEmpty()) return;
        plan.uiIcons.putIfAbsent(loc, Boolean.FALSE);
    }

    private static void recordResolvedTexture(ResourceLocation loc, ResourceManager resources, WarmupPlan plan,
                                              Set<ResourceLocation> geoBucket) {
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc) || resources.getResource(loc).isEmpty()) return;
        boolean pbr = hasIrisPbrCompanion(resources, loc);
        plan.autoTextures.merge(loc, pbr, (a, b) -> a || b);
        if (geoBucket != null) {
            geoBucket.add(loc);
        }
    }

    @Override
    protected void apply(WarmupPlan plan, ResourceManager resources, ProfilerFiller profiler) {
        com.example.taczmeshloader.nzmfx.ExGunFxProfile.reload(resources);
        GunSkinCatalog.installPreloaded(plan.gunDisplayToGeo, plan.meleeDisplayToGeo, plan.geoSkins);
        PENDING_QUEUE.clear();
        PENDING_PBR.clear();
        WARMED_SET.clear();
        GEO_TEXTURES = Map.copyOf(plan.geoTextures);
        Set<ResourceLocation> pbrSet = new HashSet<>();
        plan.immediatePreloads.forEach((k, v) -> { if (Boolean.TRUE.equals(v)) pbrSet.add(k); });
        plan.autoTextures.forEach((k, v) -> { if (Boolean.TRUE.equals(v)) pbrSet.add(k); });
        KNOWN_PBR_TEXTURES = Set.copyOf(pbrSet);
        lastEquippedGeo = null;

        Map<ResourceLocation, Boolean> immediate = new LinkedHashMap<>();
        for (ResourceLocation shadowTex : com.example.taczmeshloader.nzmfx.ExGunFxProfile.get().shadowGpuTextures()) {
            immediate.put(shadowTex, Boolean.FALSE);
        }
        immediate.putAll(plan.immediatePreloads);
        if (!immediate.isEmpty()) {
            TmlAsyncTexturePreloader.enqueuePriority(resources, immediate);
            WARMED_SET.addAll(immediate.keySet());
        }

        Map<ResourceLocation, Boolean> asyncBatch = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, Boolean> entry : plan.uiIcons.entrySet()) {
            ResourceLocation loc = entry.getKey();
            if (!WARMED_SET.contains(loc)) {
                asyncBatch.put(loc, Boolean.FALSE);
            }
        }
        for (Map.Entry<ResourceLocation, Boolean> entry : plan.autoTextures.entrySet()) {
            ResourceLocation loc = entry.getKey();
            if (!WARMED_SET.contains(loc)) {
                asyncBatch.putIfAbsent(loc, entry.getValue());
            }
        }
        TmlAsyncTexturePreloader.enqueue(resources, asyncBatch);
        com.example.taczmeshloader.nzmrender.NativeGunModel.scheduleStartupPreload(resources, plan.nativeModelIds);
        if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
            LOGGER.info("[TextureWarmup] Queued {} priority, {} uiIcons, {} async textures across {} geos",
                    immediate.size(), plan.uiIcons.size(), asyncBatch.size(), GEO_TEXTURES.size());
        }
    }

    static void warmTextures(Map<ResourceLocation, Boolean> textures, ResourceManager resources,
                             TextureManager manager) {
        RenderSystem.assertOnRenderThreadOrInit();
        if (textures.isEmpty()) return;
        long start = System.nanoTime();
        int loaded = 0, missing = 0;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            for (var entry : textures.entrySet()) {
                if (resources.getResource(entry.getKey()).isEmpty()) { missing++; continue; }
                var texture = manager.getTexture(entry.getKey());
                if (entry.getValue()) warmPbr(texture.getId());
                loaded++;
            }
        } finally {
            GlStateManager._bindTexture((binding > 0 && GL11.glIsTexture(binding)) ? binding : 0);
        }
        if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
            LOGGER.info("[TextureWarmup] loaded={} missing={} ms={}",
                    loaded, missing, (System.nanoTime() - start) / 1e6);
        }
    }

    private static void warmBatchIncremental(long budgetNs, int maxCount, List<ResourceLocation> priorityList) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null || PENDING_QUEUE.isEmpty()) return;
        TextureManager manager = mc.getTextureManager();
        long start = System.nanoTime();
        int count = 0;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            if (priorityList != null && !priorityList.isEmpty()) {
                for (ResourceLocation loc : priorityList) {
                    if (WARMED_SET.contains(loc)) continue;
                    Boolean pbr = PENDING_PBR.remove(loc);
                    if (pbr == null) continue;
                    WARMED_SET.add(loc);
                    try {
                        var texture = manager.getTexture(loc);
                        if (pbr) warmPbr(texture.getId());
                    } catch (Throwable ignored) {
                    }
                    count++;
                    if (System.nanoTime() - start >= budgetNs) {
                        return;
                    }
                }
            }

            while (!PENDING_QUEUE.isEmpty() && count < maxCount && (System.nanoTime() - start) < budgetNs) {
                ResourceLocation loc = PENDING_QUEUE.pollFirst();
                if (loc == null || WARMED_SET.contains(loc)) continue;
                Boolean pbr = PENDING_PBR.remove(loc);
                if (pbr == null) continue;
                WARMED_SET.add(loc);
                try {
                    var texture = manager.getTexture(loc);
                    if (pbr) warmPbr(texture.getId());
                } catch (Throwable ignored) {
                }
                count++;
            }
        } finally {
            GlStateManager._bindTexture((binding > 0 && GL11.glIsTexture(binding)) ? binding : 0);
        }
    }

    @Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class ClientTickWarmup {
        private ClientTickWarmup() {}

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END || PENDING_QUEUE.isEmpty()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || mc.player == null) {
                return;
            }
            List<ResourceLocation> priorityList = null;
            long budget = TICK_BUDGET_NS;
            ItemStack held = mc.player.getMainHandItem();
            if (!held.isEmpty()) {
                ResourceLocation heldGeo = GunSkinCatalog.geoOfStack(held);
                if (heldGeo != null && !heldGeo.equals(lastEquippedGeo)) {
                    lastEquippedGeo = heldGeo;
                    priorityList = GEO_TEXTURES.get(heldGeo);
                    if (priorityList != null && !priorityList.isEmpty()) {
                        budget = EQUIP_BUDGET_NS;
                    }
                }
            } else {
                lastEquippedGeo = null;
            }
            warmBatchIncremental(budget, TICK_MAX_TEXTURES, priorityList);
        }

        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            lastEquippedGeo = null;
        }
    }

    private static boolean isValidDirectPath(ResourceLocation texture) {
        if (texture == null) return false;
        String path = texture.getPath();
        if (!TmlNativeImageIO.hasImageExtension(path)) return false;
        return path.startsWith("textures/")
                || (path.startsWith("inspection_characters/") && path.contains("/textures/"));
    }

    private static ResourceLocation resolveTexture(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.indexOf(':') < 0) return null;
        ResourceLocation rl = ResourceLocation.tryParse(s);
        if (rl == null) return null;
        String p = rl.getPath();
        if (isValidDirectPath(rl)) return rl;
        if (!p.startsWith("textures/")) {
            p = "textures/" + p;
        }
        if (!TmlNativeImageIO.hasImageExtension(p)) {
            p = p + ".png";
        }
        return new ResourceLocation(rl.getNamespace(), p);
    }

    private static boolean hasIrisPbrCompanion(ResourceManager resources, ResourceLocation baseTex) {
        String p = baseTex.getPath();
        if (!p.endsWith(".png")) return false;
        String stem = p.substring(0, p.length() - 4);
        String ns = baseTex.getNamespace();
        return resources.getResource(new ResourceLocation(ns, stem + "_n.png")).isPresent()
                || resources.getResource(new ResourceLocation(ns, stem + "_s.png")).isPresent();
    }

    private static void recordUiTexture(String raw, ResourceManager resources, WarmupPlan plan) {
        ResourceLocation loc = resolveTexture(raw);
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc) || resources.getResource(loc).isEmpty()) return;
        plan.uiIcons.putIfAbsent(loc, Boolean.FALSE);
    }

    @javax.annotation.Nullable
    private static ResourceLocation stripDisplayId(ResourceLocation fileId, String prefix) {
        String path = fileId.getPath();
        if (!path.startsWith(prefix) || !path.endsWith(".json")) return null;
        String stem = path.substring(prefix.length(), path.length() - ".json".length());
        return stem.isEmpty() ? null : ResourceLocation.tryBuild(fileId.getNamespace(), stem);
    }

    private static void recordTexture(String raw, ResourceManager resources, WarmupPlan plan,
                                      Set<ResourceLocation> geoBucket) {
        ResourceLocation loc = resolveTexture(raw);
        if (loc == null || !TmlPackOwnership.isOwnedTexture(loc) || resources.getResource(loc).isEmpty()) return;
        boolean pbr = hasIrisPbrCompanion(resources, loc);
        plan.autoTextures.merge(loc, pbr, (a, b) -> a || b);
        if (geoBucket != null) {
            geoBucket.add(loc);
        }
    }

    private static void scanDisplayJson(ResourceLocation id, Resource resource,
                                        ResourceManager resources, WarmupPlan plan) {
        try (JsonReader r = new JsonReader(new InputStreamReader(resource.open(), StandardCharsets.UTF_8))) {
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_OBJECT) return;
            String modelRaw = null;
            String modelTypeRaw = null;
            List<String> foundTex = new ArrayList<>(4);
            List<String> foundUiTex = new ArrayList<>(3);
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                switch (key) {
                    case "model" -> {
                        if (r.peek() == JsonToken.STRING) modelRaw = r.nextString();
                        else r.skipValue();
                    }
                    case "model_type" -> {
                        if (r.peek() == JsonToken.STRING) modelTypeRaw = r.nextString();
                        else r.skipValue();
                    }
                    case "texture" -> {
                        if (r.peek() == JsonToken.STRING) foundTex.add(r.nextString());
                        else r.skipValue();
                    }
                    case "slot", "slot_texture", "hud", "hud_empty" -> {
                        if (r.peek() == JsonToken.STRING) foundUiTex.add(r.nextString());
                        else r.skipValue();
                    }
                    case "lod", "shell", "ammo" -> {
                        if (r.peek() == JsonToken.BEGIN_OBJECT) {
                            collectSubObjectString(r, "texture", foundTex);
                        } else {
                            r.skipValue();
                        }
                    }
                    default -> r.skipValue();
                }
            }
            r.endObject();
            for (String ui : foundUiTex) {
                recordUiTexture(ui, resources, plan);
            }
            ResourceLocation geoId = null;
            if (modelRaw != null) {
                ResourceLocation m = ResourceLocation.tryParse(modelRaw);
                if (m != null) {
                    if ("nzm_native".equals(modelTypeRaw)) {
                        plan.nativeModelIds.add(m);
                        TmlPackOwnership.registerRuntimeOwnedNamespace(m.getNamespace());
                    }
                    geoId = new ResourceLocation(m.getNamespace(), "geo_models/" + m.getPath() + ".json");
                    String dispPath = id.getPath();
                    if (dispPath.startsWith("display/guns/")) {
                        ResourceLocation dispId = stripDisplayId(id, "display/guns/");
                        if (dispId != null) plan.gunDisplayToGeo.put(dispId, geoId);
                    } else if (dispPath.startsWith("display/melee/")) {
                        ResourceLocation dispId = stripDisplayId(id, "display/melee/");
                        if (dispId != null) plan.meleeDisplayToGeo.put(dispId, geoId);
                    }
                }
            }
            if (foundTex.isEmpty()) return;
            if (geoId != null) {
                Set<ResourceLocation> bucket = new LinkedHashSet<>(plan.geoTextures.getOrDefault(geoId, List.of()));
                for (String t : foundTex) recordTexture(t, resources, plan, bucket);
                if (!bucket.isEmpty()) plan.geoTextures.put(geoId, List.copyOf(bucket));
                return;
            }
            for (String t : foundTex) recordTexture(t, resources, plan, null);
        } catch (Exception ignored) {
        }
    }

    private static void collectSubObjectString(JsonReader r, String targetKey, List<String> out) throws IOException {
        r.beginObject();
        while (r.hasNext()) {
            String k = r.nextName();
            if (targetKey.equals(k) && r.peek() == JsonToken.STRING) {
                out.add(r.nextString());
            } else {
                r.skipValue();
            }
        }
        r.endObject();
    }

    private static void scanGeoJson(ResourceLocation geoId, Resource resource,
                                    ResourceManager resources, WarmupPlan plan) {
        Set<ResourceLocation> geoBucket = new LinkedHashSet<>(plan.geoTextures.getOrDefault(geoId, List.of()));
        GunSkinCatalog.Info skinInfo = new GunSkinCatalog.Info();
        try (JsonReader r = new JsonReader(new InputStreamReader(resource.open(), StandardCharsets.UTF_8))) {
            r.setLenient(true);
            if (r.peek() == JsonToken.BEGIN_OBJECT) {
                r.beginObject();
                while (r.hasNext()) {
                    String rootKey = r.nextName();
                    if ("extras".equals(rootKey) && r.peek() == JsonToken.BEGIN_OBJECT) {
                        scanGeoExtras(r, resources, plan, geoBucket, skinInfo);
                    } else if ("minecraft:geometry".equals(rootKey)) {
                        scanGeoModelsSection(r, resources, plan, geoBucket);
                    } else {
                        r.skipValue();
                    }
                }
                r.endObject();
            }
        } catch (Exception ignored) {
        }
        plan.geoSkins.put(geoId, (skinInfo.ids.isEmpty() && "MeshSkin".equals(skinInfo.nbtKey))
                ? GunSkinCatalog.EMPTY_INFO
                : skinInfo);
        if (!geoBucket.isEmpty()) {
            plan.geoTextures.put(geoId, List.copyOf(geoBucket));
        }
    }

    private static void scanGeoExtras(JsonReader r, ResourceManager resources,
                                      WarmupPlan plan, Set<ResourceLocation> geoBucket,
                                      GunSkinCatalog.Info skinInfo) throws IOException {
        r.beginObject();
        while (r.hasNext()) {
            String key = r.nextName();
            switch (key) {
                case "skin_nbt_key" -> {
                    if (r.peek() == JsonToken.STRING) {
                        String val = r.nextString();
                        if (val != null && !val.isEmpty()) {
                            skinInfo.nbtKey = val;
                        }
                    } else {
                        r.skipValue();
                    }
                }
                case "skin_group" -> {
                    if (r.peek() == JsonToken.STRING) {
                        String val = r.nextString();
                        if (val != null) {
                            skinInfo.group = val.trim();
                        }
                    } else {
                        r.skipValue();
                    }
                }
                case "skin_sort" -> {
                    if (r.peek() == JsonToken.NUMBER) {
                        try {
                            skinInfo.weaponSort = r.nextInt();
                        } catch (Exception ignored) {
                        }
                    } else {
                        r.skipValue();
                    }
                }
                case "skins" -> {
                    JsonElement skinsEl = JsonParser.parseReader(r);
                    GunSkinCatalog.fillSkinsElement(skinsEl, skinInfo);
                    registerSurfaceQualityHints(skinsEl);
                    collectTextureStringsFromElement(skinsEl, "skins", resources, plan, geoBucket);
                }
                case "surface_materials", "surface", "surface_defaults" -> {
                    JsonElement surfaceEl = JsonParser.parseReader(r);
                    registerSurfaceQualityHints(surfaceEl);
                    collectTextureStringsFromElement(surfaceEl, key, resources, plan, geoBucket);
                }
                case "starflow", "emissive", "linefx", "dissolve", "fx" ->
                        collectAllTextureStrings(r, key, resources, plan, geoBucket);
                default -> r.skipValue();
            }
        }
        r.endObject();
    }

    private static void scanGeoModelsSection(JsonReader r, ResourceManager resources,
                                             WarmupPlan plan, Set<ResourceLocation> geoBucket) throws IOException {
        JsonToken tok = r.peek();
        if (tok == JsonToken.BEGIN_ARRAY) {
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() == JsonToken.BEGIN_OBJECT) {
                    scanSingleGeometry(r, resources, plan, geoBucket);
                } else {
                    r.skipValue();
                }
            }
            r.endArray();
        } else if (tok == JsonToken.BEGIN_OBJECT) {
            scanSingleGeometry(r, resources, plan, geoBucket);
        } else {
            r.skipValue();
        }
    }

    private static void scanSingleGeometry(JsonReader r, ResourceManager resources,
                                           WarmupPlan plan, Set<ResourceLocation> geoBucket) throws IOException {
        r.beginObject();
        while (r.hasNext()) {
            String key = r.nextName();
            if ("bones".equals(key) && r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray();
                while (r.hasNext()) {
                    if (r.peek() == JsonToken.BEGIN_OBJECT) {
                        scanGeoBone(r, resources, plan, geoBucket);
                    } else {
                        r.skipValue();
                    }
                }
                r.endArray();
            } else {
                r.skipValue();
            }
        }
        r.endObject();
    }

    private static void scanGeoBone(JsonReader r, ResourceManager resources,
                                    WarmupPlan plan, Set<ResourceLocation> geoBucket) throws IOException {
        r.beginObject();
        while (r.hasNext()) {
            String key = r.nextName();
            if ("texture".equals(key)) {
                collectAllTextureStrings(r, "texture", resources, plan, geoBucket);
            } else if ("surface_material".equals(key)) {
                JsonElement surfaceEl = JsonParser.parseReader(r);
                registerSurfaceQualityHints(surfaceEl);
                collectTextureStringsFromElement(surfaceEl, "surface_material", resources, plan, geoBucket);
            } else {
                r.skipValue();
            }
        }
        r.endObject();
    }

    private static void scanGenericJsonStrings(Resource resource, ResourceManager resources,
                                               WarmupPlan plan, Set<ResourceLocation> geoBucket) {
        try (JsonReader r = new JsonReader(new InputStreamReader(resource.open(), StandardCharsets.UTF_8))) {
            r.setLenient(true);
            JsonElement el = JsonParser.parseReader(r);
            registerSurfaceQualityHints(el);
            collectTextureStringsFromElement(el, "", resources, plan, geoBucket);
        } catch (Exception ignored) {
        }
    }

    private static void registerSurfaceQualityHints(JsonElement el) {
        if (el == null || el.isJsonNull()) return;
        if (el.isJsonArray()) {
            for (JsonElement child : el.getAsJsonArray()) {
                registerSurfaceQualityHints(child);
            }
            return;
        }
        if (!el.isJsonObject()) return;
        JsonObject obj = el.getAsJsonObject();
        JsonObject pbrSub = getObjectMember(obj, "pbr");
        JsonObject holoSub = getObjectMember(obj, "hologram");
        boolean skipDownsample = optBoolFlag(obj, "skip_downsample", false)
                || optBoolFlag(obj, "no_resize", false)
                || (pbrSub != null && (optBoolFlag(pbrSub, "skip_downsample", false) || optBoolFlag(pbrSub, "no_resize", false)))
                || (holoSub != null && (optBoolFlag(holoSub, "skip_downsample", false) || optBoolFlag(holoSub, "no_resize", false)));
        JsonObject animSub = getObjectMember(obj, "uv_animation");
        JsonObject fbObj = animSub != null ? getObjectMember(animSub, "flipbook") : null;
        if (fbObj == null) {
            fbObj = getObjectMember(obj, "flipbook");
        }
        int cols = 1;
        int rows = 1;
        if (fbObj != null && optBoolFlag(fbObj, "enabled", true)) {
            cols = Math.max(1, optIntPositive(fbObj, "cols", 1));
            rows = Math.max(1, optIntPositive(fbObj, "rows", 1));
        }
        if (skipDownsample || cols > 1 || rows > 1) {
            Set<ResourceLocation> targets = new LinkedHashSet<>();
            collectSurfaceHintTextures(obj, "", targets);
            for (ResourceLocation loc : targets) {
                if (skipDownsample) {
                    TmlTextureQuality.protectSurfaceTexture(loc);
                }
                if (cols > 1 || rows > 1) {
                    TmlTextureQuality.registerFlipbookGrid(loc, cols, rows);
                }
            }
        }
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            JsonElement val = entry.getValue();
            if (val != null && (val.isJsonObject() || val.isJsonArray())) {
                registerSurfaceQualityHints(val);
            }
        }
    }

    private static void collectSurfaceHintTextures(JsonElement el, String key, Set<ResourceLocation> out) {
        if (el == null || el.isJsonNull()) return;
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            String val = el.getAsString();
            if (isLikelyTextureField(key) || val.contains("/")) {
                ResourceLocation loc = resolveTexture(val);
                if (loc != null) out.add(loc);
            }
            return;
        }
        if (el.isJsonArray()) {
            for (JsonElement child : el.getAsJsonArray()) {
                collectSurfaceHintTextures(child, key, out);
            }
            return;
        }
        if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : el.getAsJsonObject().entrySet()) {
                String k = entry.getKey();
                JsonElement v = entry.getValue();
                if (v == null || v.isJsonNull()) continue;
                if (v.isJsonPrimitive()) {
                    collectSurfaceHintTextures(v, k, out);
                } else if ("textures".equals(k) || "skins".equals(k) || "pbr".equals(k)
                        || "hologram".equals(k) || "uv_animation".equals(k) || "dual_flow".equals(k)
                        || "surface_material".equals(k)) {
                    collectSurfaceHintTextures(v, k, out);
                }
            }
        }
    }

    private static JsonObject getObjectMember(JsonObject obj, String key) {
        if (obj == null || !obj.has(key)) return null;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static boolean optBoolFlag(JsonObject obj, String key, boolean def) {
        if (obj == null || !obj.has(key)) return def;
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsBoolean() : def;
    }

    private static int optIntPositive(JsonObject obj, String key, int def) {
        if (obj == null || !obj.has(key)) return def;
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            try {
                return Math.max(1, Math.round(el.getAsFloat()));
            } catch (Exception ignored) {
            }
        }
        return def;
    }

    private static void collectAllTextureStrings(JsonReader r, String currentKey,
                                                 ResourceManager resources, WarmupPlan plan,
                                                 Set<ResourceLocation> geoBucket) throws IOException {
        JsonToken tok = r.peek();
        if (tok == JsonToken.BEGIN_OBJECT) {
            r.beginObject();
            while (r.hasNext()) {
                String k = r.nextName();
                collectAllTextureStrings(r, k, resources, plan, geoBucket);
            }
            r.endObject();
        } else if (tok == JsonToken.BEGIN_ARRAY) {
            r.beginArray();
            while (r.hasNext()) {
                collectAllTextureStrings(r, currentKey, resources, plan, geoBucket);
            }
            r.endArray();
        } else if (tok == JsonToken.STRING) {
            recordDiscoveredString(currentKey, r.nextString(), resources, plan, geoBucket);
        } else {
            r.skipValue();
        }
    }

    private static void collectTextureStringsFromElement(com.google.gson.JsonElement el, String currentKey,
                                                         ResourceManager resources, WarmupPlan plan,
                                                         Set<ResourceLocation> geoBucket) {
        if (el == null || el.isJsonNull()) return;
        if (el.isJsonObject()) {
            for (Map.Entry<String, com.google.gson.JsonElement> entry : el.getAsJsonObject().entrySet()) {
                collectTextureStringsFromElement(entry.getValue(), entry.getKey(), resources, plan, geoBucket);
            }
        } else if (el.isJsonArray()) {
            for (com.google.gson.JsonElement child : el.getAsJsonArray()) {
                collectTextureStringsFromElement(child, currentKey, resources, plan, geoBucket);
            }
        } else if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            recordDiscoveredString(currentKey, el.getAsString(), resources, plan, geoBucket);
        }
    }

    private static void recordDiscoveredString(String currentKey, String val,
                                               ResourceManager resources, WarmupPlan plan,
                                               Set<ResourceLocation> geoBucket) {
        if (currentKey != null && ("icon".equalsIgnoreCase(currentKey) || "slot".equalsIgnoreCase(currentKey))) {
            recordUiTexture(val, resources, plan);
            if (geoBucket == null) {
                return;
            }
        }
        if (isLikelyTextureField(currentKey) || val.contains("/")) {
            recordTexture(val, resources, plan, geoBucket);
        }
    }

    private static boolean isLikelyTextureField(String key) {
        if (key == null || key.isEmpty()) return false;
        String lower = key.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("texture") || lower.equals("diffuse") || lower.equals("albedo")
                || lower.equals("normal") || lower.equals("normal_map")
                || lower.equals("roughness") || lower.equals("orm") || lower.equals("rma") || lower.equals("arm")
                || lower.equals("metallic") || lower.equals("metalness")
                || lower.equals("ao") || lower.equals("occlusion")
                || lower.equals("emissive") || lower.equals("emission")
                || lower.equals("flow") || lower.equals("secondary")
                || lower.equals("textures");
    }

    private static volatile boolean pbrResolved;
    private static Object pbrManagerInstance;
    private static java.lang.reflect.Method pbrGetOrLoadHolder;

    private static void ensurePbrResolved() {
        if (pbrResolved) return;
        synchronized (MeshTextureWarmup.class) {
            if (pbrResolved) return;
            try {
                Class<?> type = Class.forName("net.irisshaders.iris.texture.pbr.PBRTextureManager");
                pbrManagerInstance = type.getField("INSTANCE").get(null);
                pbrGetOrLoadHolder = type.getMethod("getOrLoadHolder", int.class);
            } catch (ClassNotFoundException ignored) {
            } catch (ReflectiveOperationException | LinkageError error) {
                LOGGER.warn("[TextureWarmup] Optional PBR warmup unavailable: {}",
                        error.getClass().getSimpleName());
            } finally {
                pbrResolved = true;
            }
        }
    }

    public static void warmPbr(int texture) {
        ensurePbrResolved();
        if (pbrManagerInstance == null || pbrGetOrLoadHolder == null) return;
        try {
            pbrGetOrLoadHolder.invoke(pbrManagerInstance, texture);
        } catch (ReflectiveOperationException | LinkageError error) {
            LOGGER.warn("[TextureWarmup] Optional PBR warmup unavailable: {}",
                    error.getClass().getSimpleName());
        }
    }
}
