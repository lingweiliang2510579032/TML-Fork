package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.item.ItemDisplayContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Explicit presentation action eligibility; an absent rule preserves legacy behavior. */
final class NativeActionContexts {
    private record Key(String skin, String mode, String action) {}
    private final Map<Key, Set<ItemDisplayContext>> rules;

    private NativeActionContexts(Map<Key, Set<ItemDisplayContext>> rules) {
        this.rules = Map.copyOf(rules);
    }

    static NativeActionContexts read(JsonObject root) {
        Map<Key, Set<ItemDisplayContext>> rules = new HashMap<>();
        if (!root.has("action_contexts")) return new NativeActionContexts(rules);
        JsonObject skins = root.getAsJsonObject("skins");
        for (var skin : root.getAsJsonObject("action_contexts").entrySet()) {
            if (!skins.has(skin.getKey())) throw new IllegalArgumentException("Unknown action-context skin: " + skin.getKey());
            JsonObject modes = skins.getAsJsonObject(skin.getKey()).getAsJsonObject("modes");
            for (var mode : skin.getValue().getAsJsonObject().entrySet()) {
                if (!modes.has(mode.getKey())) throw new IllegalArgumentException("Unknown action-context mode: " + mode.getKey());
                JsonObject actions = modes.getAsJsonObject(mode.getKey());
                for (var action : mode.getValue().getAsJsonObject().entrySet()) {
                    if (!actions.has(action.getKey())) throw new IllegalArgumentException("Unknown action-context action: " + action.getKey());
                    Set<ItemDisplayContext> contexts = new HashSet<>();
                    for (JsonElement value : action.getValue().getAsJsonArray()) {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
                            throw new IllegalArgumentException("Action context must be a string");
                        if (!contexts.add(ItemDisplayContext.valueOf(value.getAsString())))
                            throw new IllegalArgumentException("Duplicate action context");
                    }
                    if (contexts.isEmpty()) throw new IllegalArgumentException("Empty action contexts");
                    rules.put(new Key(skin.getKey(), mode.getKey(), action.getKey()), Set.copyOf(contexts));
                }
            }
        }
        return new NativeActionContexts(rules);
    }

    boolean allows(String skin, String mode, String action, ItemDisplayContext context) {
        Set<ItemDisplayContext> allowed = rules.get(new Key(skin, mode, action));
        return allowed == null || context != null && allowed.contains(context);
    }
}
