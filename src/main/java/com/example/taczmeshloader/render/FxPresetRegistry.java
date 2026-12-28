package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Unit;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Data-driven FX preset library loader ({@code assets/<namespace>/tml/fx_presets/<name>.json}).
 *
 * <p>Loads across all active resource namespaces on resource reload and allows inline FX configs
 * (weapons, melee, future kill-FX) to reference {@code "preset": "<ns>:<name>"} with optional
 * local overrides ({@code bone}, {@code offset}, {@code scale}, {@code tint}, {@code rate},
 * {@code enabled}, etc.).</p>
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FxPresetRegistry {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final String PREFIX = "tml/fx_presets/";
    private static final String SUFFIX = ".json";

    private static final Map<ResourceLocation, JsonObject> PRESETS = new ConcurrentHashMap<>();
    private static final Set<String> WARNED_MISSING = ConcurrentHashMap.newKeySet();

    private FxPresetRegistry() {}

    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new PreparableReloadListener() {
            @Override
            public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager rm,
                                                  ProfilerFiller prepProfiler, ProfilerFiller reloadProfiler,
                                                  Executor prepExecutor, Executor applyExecutor) {
                return barrier.wait(Unit.INSTANCE).thenRunAsync(() -> reloadFromManager(rm), applyExecutor);
            }

            @Override
            public String getName() {
                return "taczmeshloader_fx_presets";
            }
        });
    }

    /** Clears cached presets and scans all namespaces for {@code tml/fx_presets/*.json}. */
    public static void reloadFromManager(ResourceManager rm) {
        PRESETS.clear();
        WARNED_MISSING.clear();
        if (rm == null) return;
        Map<ResourceLocation, Resource> found;
        try {
            found = rm.listResources(PREFIX.substring(0, PREFIX.length() - 1),
                    rl -> rl.getPath().endsWith(SUFFIX));
        } catch (RuntimeException err) {
            LOG.warn("[FxPresetRegistry] Failed listing FX presets: {}", err.toString());
            return;
        }
        int loaded = 0;
        for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
            ResourceLocation fileLoc = entry.getKey();
            ResourceLocation id = toPresetId(fileLoc);
            if (id == null) continue;
            try (var reader = new InputStreamReader(entry.getValue().open(), StandardCharsets.UTF_8)) {
                JsonObject parsed = parseLenientObject(reader);
                if (parsed != null) {
                    PRESETS.put(id, parsed);
                    loaded++;
                }
            } catch (Exception err) {
                LOG.warn("[FxPresetRegistry] Failed parsing preset {} ({}): {}", id, fileLoc, err.toString());
            }
        }
        if (loaded > 0) {
            LOG.info("[FxPresetRegistry] Loaded {} FX preset(s).", loaded);
        }
    }

    /** Resolves {@code <ns>:<name>} (defaults namespace to {@code taczmeshloader}). */
    @Nullable
    public static ResourceLocation parsePresetId(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        ResourceLocation parsed = trimmed.contains(":")
                ? ResourceLocation.tryParse(trimmed)
                : ResourceLocation.tryParse("taczmeshloader:" + trimmed);
        if (parsed == null) return null;
        String path = parsed.getPath();
        if (path.startsWith(PREFIX)) path = path.substring(PREFIX.length());
        if (path.endsWith(SUFFIX)) path = path.substring(0, path.length() - SUFFIX.length());
        return path.isEmpty() ? null : new ResourceLocation(parsed.getNamespace(), path);
    }

    @Nullable
    private static ResourceLocation toPresetId(ResourceLocation resourceFile) {
        String path = resourceFile.getPath();
        if (!path.startsWith(PREFIX) || !path.endsWith(SUFFIX)) return null;
        String name = path.substring(PREFIX.length(), path.length() - SUFFIX.length());
        return name.isEmpty() ? null : new ResourceLocation(resourceFile.getNamespace(), name);
    }

    @Nullable
    public static JsonObject getPresetJson(String id) {
        ResourceLocation rl = parsePresetId(id);
        return rl == null ? null : getPresetJson(rl);
    }

    @Nullable
    public static JsonObject getPresetJson(ResourceLocation id) {
        if (id == null) return null;
        JsonObject cached = PRESETS.get(id);
        if (cached != null) return cached.deepCopy();

        // Lazy-load on demand if accessed before a full client reload pass completes.
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getResourceManager() != null) {
            ResourceLocation fileLoc = new ResourceLocation(id.getNamespace(), PREFIX + id.getPath() + SUFFIX);
            try {
                var opt = mc.getResourceManager().getResource(fileLoc);
                if (opt.isPresent()) {
                    try (var reader = new InputStreamReader(opt.get().open(), StandardCharsets.UTF_8)) {
                        JsonObject parsed = parseLenientObject(reader);
                        if (parsed != null) {
                            PRESETS.put(id, parsed);
                            return parsed.deepCopy();
                        }
                    }
                }
            } catch (Exception err) {
                LOG.warn("[FxPresetRegistry] Lazy load failed for {}: {}", id, err.toString());
            }
        }
        return null;
    }

    public static boolean hasPreset(String id) {
        return getPresetJson(id) != null;
    }

    public static Map<ResourceLocation, JsonObject> allPresets() {
        Map<ResourceLocation, JsonObject> copy = new HashMap<>(PRESETS.size());
        for (Map.Entry<ResourceLocation, JsonObject> e : PRESETS.entrySet()) {
            copy.put(e.getKey(), e.getValue().deepCopy());
        }
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Expands an emitter JSON object that may reference {@code "preset": "<ns>:<name>"}
     * into one or more merged emitter JSON objects (supports single-emitter and multi-emitter
     * preset bundles, including chained preset references up to depth 4).
     */
    public static void resolvePresetEmitters(JsonObject entry, List<JsonObject> out) {
        resolveRecursive(entry, out, 0);
    }

    private static void resolveRecursive(JsonObject entry, List<JsonObject> out, int depth) {
        if (entry == null) return;
        if (!entry.has("preset") || !entry.get("preset").isJsonPrimitive()
                || !entry.get("preset").getAsJsonPrimitive().isString()) {
            out.add(entry);
            return;
        }
        if (depth >= 4) {
            LOG.warn("[FxPresetRegistry] Preset inheritance depth exceeded for {}", entry.get("preset"));
            return;
        }
        String rawId = entry.get("preset").getAsString();
        JsonObject preset = getPresetJson(rawId);
        if (preset == null) {
            if (WARNED_MISSING.add(rawId)) {
                LOG.warn("[FxPresetRegistry] Missing FX preset '{}'; emitter skipped.", rawId);
            }
            return;
        }

        if (preset.has("emitters") && preset.get("emitters").isJsonArray()) {
            JsonArray children = preset.getAsJsonArray("emitters");
            for (JsonElement childEl : children) {
                if (!childEl.isJsonObject()) continue;
                JsonObject child = childEl.getAsJsonObject();
                JsonObject merged = mergeOverrides(child, entry);
                // Preserve internal child emitter names inside composite preset bundles
                // so intra-bundle location_emitter links stay intact.
                if (child.has("name") && child.get("name").isJsonPrimitive()
                        && !child.get("name").getAsString().isEmpty()) {
                    merged.add("name", child.get("name").deepCopy());
                }
                resolveRecursive(merged, out, depth + 1);
            }
        } else {
            JsonObject merged = mergeOverrides(preset, entry);
            resolveRecursive(merged, out, depth + 1);
        }
    }

    /**
     * Merges a base preset JSON object with local emitter overrides.
     * Local fields override preset fields; {@code scale} and {@code tint} accumulate
     * multiplicatively into {@code preset_scale} and {@code preset_tint} so preset curves
     * remain intact; {@code offset_add} adds to {@code offset} when specified.
     */
    public static JsonObject mergeOverrides(JsonObject basePreset, JsonObject localOverride) {
        JsonObject merged = basePreset == null ? new JsonObject() : basePreset.deepCopy();
        if (localOverride == null) return merged;

        // Avoid re-applying the outer preset key infinitely during recursive resolution.
        if (merged.has("preset") && localOverride.has("preset")
                && merged.get("preset").equals(localOverride.get("preset"))) {
            merged.remove("preset");
        }

        for (Map.Entry<String, JsonElement> e : localOverride.entrySet()) {
            String key = e.getKey();
            JsonElement val = e.getValue();
            if ("preset".equals(key)) continue;

            if ("scale".equals(key) && val.isJsonPrimitive() && val.getAsJsonPrimitive().isNumber()) {
                float localScale = val.getAsFloat();
                float prevScale = merged.has("preset_scale") && merged.get("preset_scale").isJsonPrimitive()
                        ? merged.get("preset_scale").getAsFloat() : 1f;
                if (Float.isFinite(localScale)) {
                    merged.addProperty("preset_scale", prevScale * localScale);
                }
                continue;
            }

            if ("tint".equals(key) && val.isJsonArray()) {
                JsonArray tintArr = val.getAsJsonArray();
                float[] prev = {1f, 1f, 1f, 1f};
                if (merged.has("preset_tint") && merged.get("preset_tint").isJsonArray()) {
                    JsonArray pa = merged.getAsJsonArray("preset_tint");
                    for (int i = 0; i < Math.min(4, pa.size()); i++) prev[i] = pa.get(i).getAsFloat();
                }
                JsonArray next = new JsonArray();
                for (int i = 0; i < 4; i++) {
                    float factor = i < tintArr.size() ? tintArr.get(i).getAsFloat() : 1f;
                    next.add(prev[i] * (Float.isFinite(factor) ? factor : 1f));
                }
                merged.add("preset_tint", next);
                continue;
            }

            if ("offset_add".equals(key) && val.isJsonArray()) {
                JsonArray addArr = val.getAsJsonArray();
                float[] baseOff = {0f, 0f, 0f};
                if (merged.has("offset") && merged.get("offset").isJsonArray()) {
                    JsonArray oa = merged.getAsJsonArray("offset");
                    for (int i = 0; i < Math.min(3, oa.size()); i++) baseOff[i] = oa.get(i).getAsFloat();
                }
                JsonArray nextOff = new JsonArray();
                for (int i = 0; i < 3; i++) {
                    float d = i < addArr.size() ? addArr.get(i).getAsFloat() : 0f;
                    nextOff.add(baseOff[i] + (Float.isFinite(d) ? d : 0f));
                }
                merged.add("offset", nextOff);
                continue;
            }

            merged.add(key, val.deepCopy());
        }
        return merged;
    }

    /** Programmatic registration hook for runtime/test preset injection without disk files. */
    public static void registerPreset(ResourceLocation id, JsonObject preset) {
        if (id != null && preset != null) {
            PRESETS.put(id, preset.deepCopy());
        }
    }

    @Nullable
    private static JsonObject parseLenientObject(InputStreamReader reader) {
        JsonReader jr = new JsonReader(reader);
        jr.setLenient(true);
        JsonElement parsed = JsonParser.parseReader(jr);
        return parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
    }
}
