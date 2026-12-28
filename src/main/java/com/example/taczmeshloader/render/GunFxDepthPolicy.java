package com.example.taczmeshloader.render;
import com.example.taczmeshloader.tacz.GunConfig;
import com.google.gson.JsonObject;
import java.util.Collections;import java.util.Map;import java.util.WeakHashMap;
/** Explicit opt-in; weak-map values never retain their keys. */
public final class GunFxDepthPolicy {
 private static final Map<GunConfig,Boolean> CONFIG=Collections.synchronizedMap(new WeakHashMap<>());
 private static final Map<Object,Boolean> MODELS=Collections.synchronizedMap(new WeakHashMap<>());
 public static void parse(GunConfig c,JsonObject json){if(c==null)return;CONFIG.remove(c);try{if(json!=null&&json.has("fx")&&json.getAsJsonObject("fx").has("held_depth_occlusion")&&json.getAsJsonObject("fx").get("held_depth_occlusion").isJsonPrimitive()&&json.getAsJsonObject("fx").getAsJsonPrimitive("held_depth_occlusion").isBoolean()&&json.getAsJsonObject("fx").get("held_depth_occlusion").getAsBoolean())CONFIG.put(c,true);}catch(RuntimeException ignored){}}
 public static void bind(Object model,GunConfig c){MODELS.remove(model);if(Boolean.TRUE.equals(CONFIG.get(c)))MODELS.put(model,true);}
 public static boolean enabled(Object model){return Boolean.TRUE.equals(MODELS.get(model));}
}
