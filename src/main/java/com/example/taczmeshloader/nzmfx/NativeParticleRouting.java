package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.*;

/** Immutable authored selectors. Binding identity belongs to one parsed resource generation. */
public final class NativeParticleRouting {
    private record Profile(String family,List<String> shotEvents) {}
    private final NativeParticleStateRouting stateRouting;
    private final String fallback;
    private final Map<String,String> exact,folded;
    private final Map<String,Profile> profiles;
    private final IdentityHashMap<JsonObject,Set<String>> first,third;

    private NativeParticleRouting(String fallback,Map<String,String> exact,Map<String,String> folded,
            Map<String,Profile> profiles,IdentityHashMap<JsonObject,Set<String>> first,
            IdentityHashMap<JsonObject,Set<String>> third,NativeParticleStateRouting stateRouting) {
        this.stateRouting=stateRouting;
        this.fallback=fallback;this.exact=Map.copyOf(exact);this.folded=Map.copyOf(folded);
        this.profiles=Map.copyOf(profiles);this.first=first;this.third=third;
    }
    public static NativeParticleRouting read(JsonObject data) {
        JsonObject route=object(data,"particle_routing");
        if(integer(route.get("schema"))!=1)throw invalid("schema");
        JsonObject selector=object(route,"skin_profiles");
        String fallback=text(selector.get("default"));
        Map<String,String> exact=strings(object(selector,"exact")),folded=strings(object(selector,"ignore_case"));
        List<String> aliases=new ArrayList<>(folded.keySet());
        for(int i=0;i<aliases.size();i++)for(int j=i+1;j<aliases.size();j++)
            if(aliases.get(i).equalsIgnoreCase(aliases.get(j)))throw invalid("ambiguous ignore_case alias");
        Set<String> families=new HashSet<>();
        for(String perspective:List.of("bindings","bindings_3p"))
            for(JsonElement value:array(data,perspective))families.add(text(value.getAsJsonObject().get("family")));
        Map<String,Profile> profiles=new LinkedHashMap<>();
        for(var entry:object(route,"profiles").entrySet()) {
            if(entry.getKey().isEmpty()||!entry.getValue().isJsonObject())throw invalid("profile");
            JsonObject value=entry.getValue().getAsJsonObject();String family=text(value.get("family"));
            if(!families.contains(family))throw invalid("unknown binding family");
            profiles.put(entry.getKey(),new Profile(family,texts(array(value,"shot_events"))));
        }
        if(!profiles.containsKey(fallback))throw invalid("default profile");
        for(String profile:exact.values())if(!profiles.containsKey(profile))throw invalid("exact profile");
        for(String profile:folded.values())if(!profiles.containsKey(profile))throw invalid("ignore_case profile");
        IdentityHashMap<JsonObject,Set<String>> first=new IdentityHashMap<>(),third=new IdentityHashMap<>();
        for(JsonElement value:array(route,"authoritative_side_bindings")) {
            if(!value.isJsonObject())throw invalid("binding rule");
            JsonObject rule=value.getAsJsonObject();String perspective=text(rule.get("perspective"));
            boolean thirdPerson;
            if(perspective.equals("FIRST_PERSON"))thirdPerson=false;
            else if(perspective.equals("THIRD_PERSON"))thirdPerson=true;
            else throw invalid("perspective");
            JsonArray bindings=array(data,thirdPerson?"bindings_3p":"bindings");int index=integer(rule.get("binding_index"));
            if(index<0||index>=bindings.size())throw invalid("binding index");
            JsonObject binding=bindings.get(index).getAsJsonObject();
            if(!binding.equals(object(rule,"expected_binding")))throw invalid("binding identity");
            String side=text(binding.get("side"));
            if(side.equals("LEFT")||side.equals("RIGHT"))throw invalid("already resolved binding");
            List<String> events=texts(array(rule,"events"));if(events.isEmpty())throw invalid("binding events");
            IdentityHashMap<JsonObject,Set<String>> selected=thirdPerson?third:first;
            if(selected.put(binding,Set.copyOf(events))!=null)throw invalid("duplicate binding rule");
        }
        return new NativeParticleRouting(fallback,exact,folded,profiles,first,third,NativeParticleStateRouting.read(data));
    }
    public NativeParticleStateRouting stateRouting(){return stateRouting;}
    public String profile(String skin) {
        if(skin!=null) {
            String selected=exact.get(skin);if(selected!=null)return selected;
            for(var alias:folded.entrySet())if(alias.getKey().equalsIgnoreCase(skin))return alias.getValue();
        }
        return fallback;
    }
    public String family(String skin){return profiles.get(profile(skin)).family();}
    public List<String> shotEvents(String skin){return profiles.get(profile(skin)).shotEvents();}
    public boolean authoritativeSide(JsonObject binding,boolean thirdPerson,String event) {
        Set<String> events=(thirdPerson?third:first).get(binding);return events!=null&&events.contains(event);
    }
    private static Map<String,String> strings(JsonObject object) {
        Map<String,String> result=new LinkedHashMap<>();
        for(var entry:object.entrySet()) {
            if(entry.getKey().isEmpty())throw invalid("empty selector");result.put(entry.getKey(),text(entry.getValue()));
        }
        return result;
    }
    private static List<String> texts(JsonArray array) {
        List<String> result=new ArrayList<>();
        for(JsonElement value:array){String text=text(value);if(result.contains(text))throw invalid("duplicate event");result.add(text);}
        return List.copyOf(result);
    }
    private static String text(JsonElement value) {
        if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString()||value.getAsString().isEmpty())throw invalid("text");
        return value.getAsString();
    }
    private static int integer(JsonElement value) {
        try {
            if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isNumber())throw invalid("integer");
            return value.getAsBigDecimal().intValueExact();
        } catch(ArithmeticException|NumberFormatException|UnsupportedOperationException e){throw invalid("integer");}
    }
    private static JsonObject object(JsonObject parent,String key) {
        JsonElement value=parent.get(key);if(value==null||!value.isJsonObject())throw invalid(key);return value.getAsJsonObject();
    }
    private static JsonArray array(JsonObject parent,String key) {
        JsonElement value=parent.get(key);if(value==null||!value.isJsonArray())throw invalid(key);return value.getAsJsonArray();
    }
    private static IllegalArgumentException invalid(String part){return new IllegalArgumentException("Invalid native particle routing: "+part);}
}
