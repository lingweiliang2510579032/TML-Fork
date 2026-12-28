package com.example.taczmeshloader.lrtactical;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data-driven registry for passive melee lifesteal parsed from optional {@code tml_melee_lifesteal}
 * blocks inside LRTactical melee index JSONs. Zero weapon or pack IDs are hardcoded.
 */
public final class MeleeLifestealRegistry {

    public static final String JSON_KEY = "tml_melee_lifesteal";

    public static final class LifestealSpec {
        public final float ratio;
        public final float maxHealPerHit;
        public final int cooldownTicks;
        public final boolean nonPlayerOnly;
        public final boolean hostileOnly;
        public final boolean particle;

        public LifestealSpec(float ratio, float maxHealPerHit, int cooldownTicks,
                             boolean nonPlayerOnly, boolean hostileOnly, boolean particle) {
            this.ratio = Math.max(0.0f, Math.min(1.0f, ratio));
            this.maxHealPerHit = Math.max(0.05f, Math.min(40.0f, maxHealPerHit));
            this.cooldownTicks = Math.max(0, Math.min(200, cooldownTicks));
            this.nonPlayerOnly = nonPlayerOnly;
            this.hostileOnly = hostileOnly;
            this.particle = particle;
        }
    }

    private static final Map<ResourceLocation, LifestealSpec> SPECS = new ConcurrentHashMap<>();

    private MeleeLifestealRegistry() {}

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
        float ratio = obj.has("ratio") && obj.get("ratio").isJsonPrimitive()
                ? obj.get("ratio").getAsFloat() : 0.12f;
        float maxHeal = obj.has("max_heal_per_hit") && obj.get("max_heal_per_hit").isJsonPrimitive()
                ? obj.get("max_heal_per_hit").getAsFloat() : 2.5f;
        int cd = obj.has("cooldown_ticks") && obj.get("cooldown_ticks").isJsonPrimitive()
                ? obj.get("cooldown_ticks").getAsInt() : 10;
        boolean nonPlayerOnly = !obj.has("non_player_only") || obj.get("non_player_only").getAsBoolean();
        boolean hostileOnly = obj.has("hostile_only") && obj.get("hostile_only").getAsBoolean();
        boolean particle = !obj.has("particle") || obj.get("particle").getAsBoolean();
        if (ratio <= 0f || maxHeal <= 0f) {
            SPECS.remove(id);
            return;
        }
        SPECS.put(id, new LifestealSpec(ratio, maxHeal, cd, nonPlayerOnly, hostileOnly, particle));
    }

    @Nullable
    public static LifestealSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : SPECS.get(id);
    }
}
