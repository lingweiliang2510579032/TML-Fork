package com.example.taczmeshloader.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Loads data-driven material operation aliases and shader metadata from
 * {@code assets/<namespace>/tml/fx_materials/*.json} across loaded packs.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FxMaterialAliasRegistry {
    private static final Logger LOGGER = LogManager.getLogger("MeshyLoader");
    private static final String DIRECTORY = "tml/fx_materials";

    public record Definition(int operation, String blend, boolean distortion, boolean sourceCoordinates,
                             JsonObject params) {
        public Definition {
            blend = blend == null ? "" : blend;
            params = params == null ? new JsonObject() : params.deepCopy();
        }
    }

    private static volatile Object cachedManager;
    private static volatile boolean loaded;
    private static volatile Map<String, Definition> aliases = Map.of();
    private static volatile Set<Integer> distortionOps = Set.of();
    private static volatile Set<Integer> sourceCoordinateOps = Set.of();

    private FxMaterialAliasRegistry() {}

    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) FxMaterialAliasRegistry::reload);
    }

    public static void invalidate() {
        cachedManager = null;
        loaded = false;
        aliases = Map.of();
        distortionOps = Set.of();
        sourceCoordinateOps = Set.of();
    }

    public static synchronized void reload(ResourceManager rm) {
        invalidate();
        if (rm == null) return;
        loadFrom(rm);
    }

    @Nullable
    public static Definition resolve(@Nullable String material) {
        if (material == null || material.isEmpty()) return null;
        ensureLoaded();
        return aliases.get(material);
    }

    public static int operation(@Nullable String material) {
        Definition def = resolve(material);
        return def != null ? def.operation() : -1;
    }

    public static boolean isDistortionOperation(int operation) {
        ensureLoaded();
        return distortionOps.contains(operation);
    }

    public static boolean requiresSourceCoordinates(int operation) {
        ensureLoaded();
        return sourceCoordinateOps.contains(operation);
    }

    private static void ensureLoaded() {
        Minecraft mc = Minecraft.getInstance();
        ResourceManager rm = mc != null ? mc.getResourceManager() : null;
        if (rm == null) return;
        if (loaded && cachedManager == rm) return;
        synchronized (FxMaterialAliasRegistry.class) {
            if (loaded && cachedManager == rm) return;
            loadFrom(rm);
        }
    }

    private static void loadFrom(ResourceManager rm) {
        Map<String, Definition> loadedAliases = new HashMap<>();
        Set<Integer> loadedDistortion = new HashSet<>();
        Set<Integer> loadedSourceCoords = new HashSet<>();
        try {
            Map<ResourceLocation, Resource> files = rm.listResources(DIRECTORY,
                    id -> id.getPath().endsWith(".json"));
            for (var file : files.entrySet()) {
                readFile(file.getKey(), file.getValue(), loadedAliases, loadedDistortion, loadedSourceCoords);
            }
        } catch (Exception ex) {
            LOGGER.warn("[FxMaterialAliasRegistry] Failed to scan {}: {}", DIRECTORY, ex.toString());
        }
        aliases = Map.copyOf(loadedAliases);
        distortionOps = Set.copyOf(loadedDistortion);
        sourceCoordinateOps = Set.copyOf(loadedSourceCoords);
        cachedManager = rm;
        loaded = true;
    }

    private static void readFile(ResourceLocation id, Resource resource, Map<String, Definition> outAliases,
                                 Set<Integer> outDistortion, Set<Integer> outSourceCoords) {
        try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (parsed == null || !parsed.isJsonObject()) return;
            JsonObject root = parsed.getAsJsonObject();
            if (root.has("materials") && root.get("materials").isJsonObject()) {
                parseMap(id, root.getAsJsonObject("materials"), outAliases, outDistortion, outSourceCoords);
            } else if (root.has("operation")) {
                String fallbackKey = stripExtension(id.getPath());
                String key = root.has("material") && root.get("material").isJsonPrimitive()
                        ? root.get("material").getAsString() : fallbackKey;
                registerEntry(id, key, root, outAliases, outDistortion, outSourceCoords);
            } else {
                parseMap(id, root, outAliases, outDistortion, outSourceCoords);
            }
        } catch (Exception ex) {
            LOGGER.warn("[FxMaterialAliasRegistry] Skipping malformed material definition {}: {}", id, ex.toString());
        }
    }

    private static void parseMap(ResourceLocation id, JsonObject map, Map<String, Definition> outAliases,
                                 Set<Integer> outDistortion, Set<Integer> outSourceCoords) {
        for (var entry : map.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                registerEntry(id, entry.getKey(), entry.getValue().getAsJsonObject(),
                        outAliases, outDistortion, outSourceCoords);
            }
        }
    }

    private static void registerEntry(ResourceLocation fileId, String key, JsonObject obj,
                                      Map<String, Definition> outAliases,
                                      Set<Integer> outDistortion, Set<Integer> outSourceCoords) {
        if (key == null || key.isEmpty() || !obj.has("operation") || !obj.get("operation").isJsonPrimitive()) {
            LOGGER.warn("[FxMaterialAliasRegistry] Missing operation for '{}' in {}", key, fileId);
            return;
        }
        int op = obj.get("operation").getAsInt();
        if (op < 0) {
            LOGGER.warn("[FxMaterialAliasRegistry] Negative operation {} for '{}' in {}", op, key, fileId);
            return;
        }
        String blend = obj.has("blend") && obj.get("blend").isJsonPrimitive()
                ? obj.get("blend").getAsString() : "";
        boolean distortion = obj.has("distortion") && obj.get("distortion").isJsonPrimitive()
                && obj.get("distortion").getAsBoolean();
        boolean sourceCoords = obj.has("source_coordinates") && obj.get("source_coordinates").isJsonPrimitive()
                && obj.get("source_coordinates").getAsBoolean();
        JsonObject params = obj.has("params") && obj.get("params").isJsonObject()
                ? obj.getAsJsonObject("params") : null;
        Definition def = new Definition(op, blend, distortion, sourceCoords, params);
        outAliases.put(key, def);
        if (distortion) outDistortion.add(op);
        if (sourceCoords) outSourceCoords.add(op);
    }

    private static String stripExtension(String path) {
        int slash = path.lastIndexOf('/');
        String file = slash >= 0 ? path.substring(slash + 1) : path;
        return file.endsWith(".json") ? file.substring(0, file.length() - 5) : file;
    }
}
