package com.example.taczmeshloader.mixin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Map;

/**
 * Normalizes legacy uppercase {@code "Count"} keys in custom recipe result objects to lowercase
 * {@code "count"} before TaCZ's {@code LegacyItemStackUpgrader} validates allowed field names.
 */
@Mixin(targets = "com.tacz.guns.resource.convert.LegacyItemStackUpgrader", remap = false)
public class LegacyItemStackUpgraderMixin {

    @ModifyVariable(
            method = "upgrade(Lcom/google/gson/JsonObject;Lcom/tacz/guns/resource/convert/PackConversionPlan;Ljava/lang/String;)Lcom/google/gson/JsonObject;",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0,
            remap = false,
            require = 0
    )
    private JsonObject tml$normalizeUppercaseCount(JsonObject raw) {
        if (raw == null || !raw.has("Count") || raw.has("count")) {
            return raw;
        }
        JsonObject copy = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : raw.entrySet()) {
            String key = entry.getKey();
            copy.add("Count".equals(key) ? "count" : key, entry.getValue());
        }
        return copy;
    }
}
