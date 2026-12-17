package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;

/** Data-driven UI card emitter4 adaptation loaded from the gunpack ex FX profile. */
final class ScorpionUiCardMaterial {
    private ScorpionUiCardMaterial() {}

    /** The reserved operation can only originate from successful frozen admission. */
    static String renderOperation(String requested, boolean admitted) {
        return admitted ? "ui_card_masked" : "ui_card_masked".equals(requested) ? "" : requested;
    }

    /** All JSON is checked at admission; callers must clear admitted particles on reload. */
    static boolean isTarget(JsonObject data, JsonObject system, JsonObject emitter,
                            JsonObject modules, JsonObject material) {
        if (data == null || system == null || emitter == null || modules == null || material == null) return false;
        ExGunFxProfile profile = ExGunFxProfile.get();
        String prefix = profile.uiCardPrefix();
        List<ExGunFxProfile.UiCardEntry> entries = profile.uiCardEntries();
        if (prefix.isEmpty() || entries.isEmpty()) return false;
        JsonObject systems = object(data, "systems");
        JsonObject materials = object(data, "materials");
        for (ExGunFxProfile.UiCardEntry entry : entries) {
            JsonObject expectedSystem = object(systems, prefix + entry.suffix());
            if (expectedSystem != system) continue;
            JsonArray emitters = array(system, "emitters");
            if (emitters == null || emitters.size() <= 4 || emitters.get(4) != emitter) return false;
            if (!entry.systemProperties().equals(object(system, "properties")) || !entry.emitter().equals(emitter)) return false;
            if (object(materials, entry.materialKey()) != material || !entry.material().equals(material)) return false;
            JsonObject effective = new JsonObject();
            for (JsonElement element : array(emitter, "modules")) {
                JsonObject module = element.getAsJsonObject();
                String type = module.get("Type").getAsString();
                if (type.endsWith("_Seeded")) {
                    type = type.substring(0, type.length() - 7);
                }
                JsonObject properties = object(module, "Properties");
                if (!"ParticleModuleRequired".equals(type) && properties.has("bEnabled")
                        && !properties.get("bEnabled").getAsBoolean()) continue;
                effective.add(type, properties);
            }
            return effective.equals(modules);
        }
        return false;
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }
    private static JsonArray array(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }
}
