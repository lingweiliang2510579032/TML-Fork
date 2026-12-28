package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import java.util.*;

/** Immutable exact state predicates for one runtime data generation. No random source is read. */
public final class NativeParticleStateRouting {
    private record Variable(Set<Integer> values,int initial) {}
    private record Predicate(String variable,int value) {}
    private final Map<String,Variable> variables;
    private final Map<String,Predicate> predicates;

    private NativeParticleStateRouting(Map<String,Variable> variables,Map<String,Predicate> predicates) {
        this.variables=Map.copyOf(variables);this.predicates=Map.copyOf(predicates);
    }
    public static NativeParticleStateRouting read(JsonObject data) {
        // Missing declaration explicitly means no state filtering; there is no built-in weapon fallback.
        if(!data.has("state_routing"))return new NativeParticleStateRouting(Map.of(),Map.of());
        JsonObject route=object(data,"state_routing");
        keys(route,Set.of("schema","variables","configurations"));
        if(integer(route.get("schema"))!=1)throw invalid("schema");
        Map<String,Variable> variables=new LinkedHashMap<>();
        for(var entry:object(route,"variables").entrySet()) {
            if(entry.getKey().isBlank()||!entry.getValue().isJsonObject())throw invalid("variable");
            JsonObject declaration=entry.getValue().getAsJsonObject();
            keys(declaration,Set.of("values","initial"));
            Set<Integer> values=new HashSet<>();
            for(JsonElement value:array(declaration,"values"))
                if(!values.add(integer(value)))throw invalid("duplicate value");
            int initial=integer(declaration.get("initial"));
            if(values.isEmpty()||!values.contains(initial))throw invalid("initial");
            variables.put(entry.getKey(),new Variable(Set.copyOf(values),initial));
        }
        Set<String> actual=new HashSet<>();
        for(String perspective:List.of("bindings","bindings_3p"))
            for(JsonElement value:array(data,perspective)) {
                if(!value.isJsonObject())throw invalid("binding");
                actual.add(text(value.getAsJsonObject().get("configuration")));
            }
        Map<String,Predicate> predicates=new LinkedHashMap<>();
        for(var entry:object(route,"configurations").entrySet()) {
            if(!actual.contains(entry.getKey()))throw invalid("unknown configuration");
            // Explicit null and an absent key both leave this configuration on its existing event path.
            if(entry.getValue().isJsonNull())continue;
            if(!entry.getValue().isJsonObject())throw invalid("predicate");
            JsonObject predicate=entry.getValue().getAsJsonObject();
            keys(predicate,Set.of("variable","equals"));
            String variable=text(predicate.get("variable"));int value=integer(predicate.get("equals"));
            Variable declaration=variables.get(variable);
            if(declaration==null||!declaration.values().contains(value))throw invalid("predicate value");
            predicates.put(entry.getKey(),new Predicate(variable,value));
        }
        return new NativeParticleStateRouting(variables,predicates);
    }
    public State newState(){return new State(this);}
    /** Mutable state belongs to a single particle renderer, never to a shared resource or static cache. */
    public static final class State {
        private final NativeParticleStateRouting routing;
        private final Map<String,Integer> values=new HashMap<>();
        private State(NativeParticleStateRouting routing){this.routing=routing;clear();}
        public void sourceVariable(String tag,int value) {
            if(tag==null)return;
            Variable variable=routing.variables.get(tag);
            if(variable!=null&&variable.values().contains(value))values.put(tag,value);
        }
        public int value(String tag,int fallback) {
            if(tag==null)return fallback;
            Integer current=values.get(tag);
            return current!=null?current.intValue():fallback;
        }
        public boolean accepts(String configuration) {
            if(configuration==null)return true;
            Predicate predicate=routing.predicates.get(configuration);
            return predicate==null||values.get(predicate.variable()).intValue()==predicate.value();
        }
        public void clear(){values.clear();routing.variables.forEach((tag,variable)->values.put(tag,variable.initial()));}
    }
    private static void keys(JsonObject object,Set<String> expected) {
        if(!object.keySet().equals(expected))throw invalid("fields");
    }
    private static String text(JsonElement value) {
        if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString()||value.getAsString().isBlank())throw invalid("text");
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
    private static IllegalArgumentException invalid(String part){return new IllegalArgumentException("Invalid native particle state routing: "+part);}
}
