package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.*;

/** Immutable selection data. Graph execution, random state and clocks remain with their owners. */
public final class NativeAudioRouting {
    public record ShotRoute(String event, String emptyEvent, String firstEvent, String cueBinding) {
        public ShotRoute(String event, String emptyEvent, String cueBinding) {
            this(event, emptyEvent, "", cueBinding);
        }
    }
    private record Profile(Map<String, ShotRoute> shots, String dryFire,
                           Map<String, String> actors, Map<String, Map<String, String>> reloads) {}
    private final String defaultProfile;
    private final Map<String, String> exact, ignoreCase;
    private final Map<String, Profile> profiles;
    private final List<String> suppressedContains;

    private NativeAudioRouting(String fallback, Map<String, String> exact, Map<String, String> folded,
                               Map<String, Profile> profiles, List<String> suppressed) {
        this.defaultProfile=fallback; this.exact=Map.copyOf(exact); this.ignoreCase=Map.copyOf(folded);
        this.profiles=Map.copyOf(profiles); this.suppressedContains=List.copyOf(suppressed);
    }

    public static NativeAudioRouting read(JsonObject data) {
        JsonObject routing=requiredObject(data,"audio_routing");
        try {
            JsonElement version=routing.get("schema");
            if(version==null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                    || version.getAsBigDecimal().intValueExact()!=1)
                throw invalid("schema");
        } catch(ArithmeticException|NumberFormatException|UnsupportedOperationException e) {throw invalid("schema");}
        JsonObject selectors=requiredObject(routing,"skin_profiles");
        String fallback=requiredText(selectors,"default");
        Map<String,String> exact=strings(optionalObject(selectors,"exact"));
        Map<String,String> folded=strings(optionalObject(selectors,"ignore_case"));
        JsonObject sourceProfiles=requiredObject(routing,"profiles");
        Map<String,Profile> profiles=new LinkedHashMap<>();
        for(var entry:sourceProfiles.entrySet()) {
            if(entry.getKey().isEmpty() || !entry.getValue().isJsonObject())throw invalid("profile");
            JsonObject profile=entry.getValue().getAsJsonObject();
            Map<String,ShotRoute> shots=new LinkedHashMap<>();
            for(var mode:requiredObject(profile,"shot").entrySet()) {
                if(!mode.getValue().isJsonObject())throw invalid("shot");
                JsonObject shot=mode.getValue().getAsJsonObject();
                String event=optionalText(shot,"event"), cue=optionalText(shot,"cue_binding");
                String empty=optionalText(shot,"empty_event");
                String first=optionalText(shot,"first_event");
                if(event.isEmpty()==cue.isEmpty() || (!cue.isEmpty() && (!empty.isEmpty() || !first.isEmpty())))throw invalid("shot kind");
                if(!event.isEmpty())requireEvent(data,event);
                if(!empty.isEmpty())requireEvent(data,empty);
                if(!first.isEmpty())requireEvent(data,first);
                if(!cue.isEmpty()) {
                    JsonObject binding=requiredObject(data,cue);
                    if(!expectedIdentity(binding))throw invalid("cue identity");
                }
                shots.put(mode.getKey(),new ShotRoute(event,empty,first,cue));
            }
            String dry=optionalText(profile,"dry_fire_event");
            if(!dry.isEmpty())requireEvent(data,dry);
            Map<String,String> actors=strings(optionalObject(profile,"actor_events"));
            for(String event:actors.values())requireEvent(data,event);
            Map<String,Map<String,String>> reloads=new LinkedHashMap<>();
            for(var mode:optionalObject(profile,"reload_plan").entrySet()) {
                if(!mode.getValue().isJsonObject())throw invalid("reload mode");
                Map<String,String> targets=strings(mode.getValue().getAsJsonObject());
                for(String plan:targets.values())requiredObject(requiredObject(data,"reloads"),plan);
                reloads.put(mode.getKey(),Map.copyOf(targets));
            }
            profiles.put(entry.getKey(),new Profile(Map.copyOf(shots),dry,Map.copyOf(actors),Map.copyOf(reloads)));
        }
        if(!profiles.containsKey(fallback))throw invalid("default profile");
        for(String profile:exact.values())if(!profiles.containsKey(profile))throw invalid("exact profile");
        for(String profile:folded.values())if(!profiles.containsKey(profile))throw invalid("folded profile");
        for(var left:folded.entrySet())for(var right:folded.entrySet())
            if(left.getKey().equalsIgnoreCase(right.getKey())&&!left.getValue().equals(right.getValue()))
                throw invalid("ambiguous folded profile");
        List<String> suppressed=new ArrayList<>();
        JsonElement patterns=routing.get("suppress_animation_audio_clip_contains");
        if(patterns!=null && !patterns.isJsonNull()) {
            if(!patterns.isJsonArray())throw invalid("suppressed clips");
            for(JsonElement pattern:patterns.getAsJsonArray())suppressed.add(text(pattern));
        }
        return new NativeAudioRouting(fallback,exact,folded,profiles,suppressed);
    }

    public String profile(String skin) {
        if(skin!=null) {
            String selected=exact.get(skin);
            if(selected!=null)return selected;
            for(var alias:ignoreCase.entrySet())if(alias.getKey().equalsIgnoreCase(skin))return alias.getValue();
        }
        return defaultProfile;
    }
    public ShotRoute shot(String skin,String mode) {return profiles.get(profile(skin)).shots().get(mode);}
    public String dryFire(String skin) {return profiles.get(profile(skin)).dryFire();}
    public String actor(String skin,String tag) {return profiles.get(profile(skin)).actors().getOrDefault(tag,"");}
    public String reload(String skin,String mode,String target) {
        return profiles.get(profile(skin)).reloads().getOrDefault(mode,Map.of()).getOrDefault(target,"");
    }
    public boolean suppresses(String clip) {
        for(String pattern:suppressedContains)if(clip.contains(pattern))return true;
        return false;
    }

    public static boolean expectedIdentity(JsonObject binding) {
        JsonElement verified=binding.get("identity_verified");
        if(verified==null || !verified.isJsonPrimitive() || !verified.getAsJsonPrimitive().isBoolean()
                || !verified.getAsBoolean())return false;
        JsonElement expected=binding.get("identity_expected");
        if(expected==null || !expected.isJsonObject() || expected.getAsJsonObject().size()==0)return false;
        for(var field:expected.getAsJsonObject().entrySet()) {
            JsonElement actual=binding.get(field.getKey());
            if(!isText(field.getValue()) || !isText(actual)
                    || field.getValue().getAsString().isEmpty()
                    || !field.getValue().getAsString().equals(actual.getAsString()))return false;
        }
        return true;
    }
    public static boolean cueIdentity(JsonObject binding,boolean thirdPerson) {
        if(!expectedIdentity(binding))return false;
        JsonElement graph=binding.get(thirdPerson?"third_person_graph":"local_graph");
        JsonElement cue=binding.get(thirdPerson?"third_person_cue":"cue");
        if(graph==null || !graph.isJsonObject() || !isText(cue) || cue.getAsString().isEmpty())return false;
        JsonElement selected=graph.getAsJsonObject().get("cue");
        return isText(selected) && cue.getAsString().equals(selected.getAsString());
    }

    private static Map<String,String> strings(JsonObject object) {
        Map<String,String> result=new LinkedHashMap<>();
        for(var entry:object.entrySet())result.put(entry.getKey(),text(entry.getValue()));
        return result;
    }
    private static boolean isText(JsonElement value) {
        return value!=null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }
    private static String text(JsonElement value) {
        if(!isText(value) || value.getAsString().isEmpty())throw invalid("text");
        return value.getAsString();
    }
    private static String requiredText(JsonObject object,String key) {return text(object.get(key));}
    private static String optionalText(JsonObject object,String key) {
        JsonElement value=object.get(key);return value==null || value.isJsonNull()?"":text(value);
    }
    private static JsonObject requiredObject(JsonObject object,String key) {
        JsonElement value=object.get(key);
        if(value==null || !value.isJsonObject())throw invalid("object");
        return value.getAsJsonObject();
    }
    private static JsonObject optionalObject(JsonObject object,String key) {
        JsonElement value=object.get(key);
        if(value==null)return new JsonObject();
        if(!value.isJsonObject())throw invalid("object");
        return value.getAsJsonObject();
    }
    private static void requireEvent(JsonObject data,String event) {requiredObject(requiredObject(data,"events"),event);}
    private static IllegalArgumentException invalid(String part) {return new IllegalArgumentException("Invalid native audio routing: "+part);}
}
