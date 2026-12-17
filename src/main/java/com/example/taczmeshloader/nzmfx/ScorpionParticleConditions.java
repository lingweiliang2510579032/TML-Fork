package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;

import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.array;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.object;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.str;

/** Evaluates source boolean TargetTag and EventTag condition groups. Unknown inputs never become true. */
final class ScorpionParticleConditions {
    static boolean equipped(JsonObject condition, boolean equipped) {
        return targetState(condition, Map.of("Weapon.State.IsEquipped", equipped));
    }

    static boolean targetState(JsonObject condition, Map<String, Boolean> booleanTags) {
        if (condition == null || condition.size() == 0 || booleanTags == null || booleanTags.isEmpty()) {
            return false;
        }
        JsonArray entries = array(object(object(condition, "GroupConditions"), "RuntimeInstancedStructs"), "Structs");
        if (entries.isEmpty()) return false;
        boolean any = str(condition, "GroupConditionType").endsWith("AnyMatch");
        boolean result = !any;
        boolean sawEvaluatedEntry = false;
        for (JsonElement el : entries) {
            boolean match = false;
            if (el != null && el.isJsonObject()) {
                JsonObject e = el.getAsJsonObject();
                String tagName = str(object(e, "TargetTag"), "TagName");
                JsonElement target = e.get("TargetValue");
                if (!tagName.isEmpty() && target != null && target.isJsonPrimitive() && target.getAsJsonPrimitive().isBoolean()) {
                    sawEvaluatedEntry = true;
                    Boolean actual = booleanTags.get(tagName);
                    if (actual != null) {
                        boolean equal = target.getAsBoolean() == actual.booleanValue();
                        String compare = str(e, "Compare");
                        match = compare.endsWith("::Equal") ? equal : compare.endsWith("::NotEqual") && !equal;
                    }
                }
            }
            result = any ? (result || match) : (result && match);
        }
        return sawEvaluatedEntry && result;
    }

    static boolean event(JsonObject condition, String tag) {
        JsonArray entries = array(object(object(condition, "GroupConditions"), "RuntimeInstancedStructs"), "Structs");
        if (entries.isEmpty()) return false;
        boolean any = str(condition, "GroupConditionType").endsWith("AnyMatch"), result = !any;
        for (JsonElement el : entries) {
            boolean match = el != null && el.isJsonObject() && str(object(el.getAsJsonObject(), "EventTag"), "TagName").equals(tag);
            result = any ? result || match : result && match;
        }
        return result;
    }

    static String family(String skin) {
        return ExGunFxProfile.get().resolveSkinFamily(skin);
    }
}
