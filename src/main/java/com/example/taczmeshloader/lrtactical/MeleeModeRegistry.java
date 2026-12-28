package com.example.taczmeshloader.lrtactical;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data-driven registry for multi-mode melee weapons parsed from optional {@code tml_mode_switch}
 * blocks inside LRTactical melee index JSONs. Zero weapon or pack IDs are hardcoded in TML.
 */
public final class MeleeModeRegistry {

    public static final String JSON_KEY = "tml_mode_switch";

    public static final class ModeSwitchSpec {
        public final ResourceLocation nextId;
        public final String hintKey;
        public final boolean hiddenInCreative;
        public final int cooldownTicks;

        public ModeSwitchSpec(ResourceLocation nextId, String hintKey, boolean hiddenInCreative, int cooldownTicks) {
            this.nextId = nextId;
            this.hintKey = hintKey == null ? "" : hintKey;
            this.hiddenInCreative = hiddenInCreative;
            this.cooldownTicks = Math.max(4, cooldownTicks);
        }
    }

    private static final Map<ResourceLocation, ModeSwitchSpec> SPECS = new ConcurrentHashMap<>();

    private MeleeModeRegistry() {}

    public static void clear() {
        SPECS.clear();
    }

    public static void parseAndRegister(@Nullable ResourceLocation id, @Nullable JsonObject root) {
        if (id == null || root == null) return;
        if (!root.has(JSON_KEY) || !root.get(JSON_KEY).isJsonObject()) {
            SPECS.remove(id);
            return;
        }
        JsonObject obj = root.getAsJsonObject(JSON_KEY);
        ResourceLocation nextId = null;
        if (obj.has("next_id") && obj.get("next_id").isJsonPrimitive()) {
            nextId = ResourceLocation.tryParse(obj.get("next_id").getAsString().trim());
        }
        boolean hidden = obj.has("hidden_in_creative") && obj.get("hidden_in_creative").isJsonPrimitive()
                && obj.get("hidden_in_creative").getAsBoolean();
        if (nextId == null && !hidden) {
            SPECS.remove(id);
            return;
        }
        String hintKey = (obj.has("hint_key") && obj.get("hint_key").isJsonPrimitive())
                ? obj.get("hint_key").getAsString().trim()
                : "";
        int cooldownTicks = (obj.has("cooldown_ticks") && obj.get("cooldown_ticks").isJsonPrimitive())
                ? obj.get("cooldown_ticks").getAsInt()
                : 8;
        SPECS.put(id, new ModeSwitchSpec(nextId, hintKey, hidden, cooldownTicks));
    }

    @Nullable
    public static ModeSwitchSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : SPECS.get(id);
    }

    public static boolean hasSwitch(@Nullable ResourceLocation id) {
        ModeSwitchSpec spec = get(id);
        return spec != null && spec.nextId != null;
    }

    public static boolean isHiddenInCreative(@Nullable ResourceLocation id) {
        ModeSwitchSpec spec = get(id);
        return spec != null && spec.hiddenInCreative;
    }
}
