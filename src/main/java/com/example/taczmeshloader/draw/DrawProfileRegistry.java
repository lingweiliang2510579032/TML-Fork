package com.example.taczmeshloader.draw;
import com.google.gson.*;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.*;
import net.minecraft.util.profiling.ProfilerFiller;
public final class DrawProfileRegistry extends SimpleJsonResourceReloadListener {
 private static volatile int revision;
 public static int revision(){return revision;}
 private static volatile Map<String,DrawProfile> profiles=Map.of();
 public DrawProfileRegistry(){super(new Gson(),"tml/draw_profiles");}
 public static DrawProfile get(String gun){return profiles.get(gun);}
 public static Set<String> gunIds(){return profiles.keySet();}
 @Override protected void apply(Map<ResourceLocation,JsonElement> entries,ResourceManager resources,ProfilerFiller profiler){
  Map<ResourceLocation,JsonElement> merged=new HashMap<>();
  try{GunpackDrawProfileLoader.loadActive().forEach((id,json)->merged.put(new ResourceLocation(id),json));}
  catch(java.io.IOException ex){throw new IllegalStateException("Cannot load server draw profiles from tacz gun packs",ex);}
  merged.putAll(entries); // Explicit server datapack overrides same resource ID.
  Map<String,DrawProfile> next=new HashMap<>();Set<String> duplicates=new HashSet<>();
  merged.forEach((id,json)->{try{DrawProfile p=DrawProfile.parse(json.getAsJsonObject());if(next.putIfAbsent(p.gunId(),p)!=null)duplicates.add(p.gunId());}catch(RuntimeException ex){org.slf4j.LoggerFactory.getLogger(DrawProfileRegistry.class).warn("Rejected draw profile {}: {}",id,ex.getClass().getSimpleName());}});
  duplicates.forEach(id->{next.remove(id);org.slf4j.LoggerFactory.getLogger(DrawProfileRegistry.class).warn("Rejected duplicate draw gun id {}",id);});if(next.size()>4096)throw new IllegalStateException("Draw registry exceeds protocol limit 4096");profiles=Map.copyOf(next);revision++;if(profiles.isEmpty())DrawIdentitySync.clear();
 }
 public static void clear(){profiles=Map.of();}
}



