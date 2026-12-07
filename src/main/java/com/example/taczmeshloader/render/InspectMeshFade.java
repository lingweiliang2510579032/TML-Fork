package com.example.taczmeshloader.render;
import com.example.taczmeshloader.tacz.GunConfig;import com.google.gson.*;import java.util.*;
public final class InspectMeshFade {
 public record Policy(Set<String> bones,float[] times,float[] values){
  public float alpha(float t){if(!Float.isFinite(t)||t<0)return 1;for(int i=1;i<times.length;i++)if(t<times[i]){float f=Math.max(0,(t-times[i-1])/(times[i]-times[i-1]));return values[i-1]+f*(values[i]-values[i-1]);}return values[values.length-1];}
 }
 private static final Map<GunConfig,Policy> CONFIG=Collections.synchronizedMap(new WeakHashMap<>());
 private InspectMeshFade(){}
 public static Policy get(GunConfig c){return CONFIG.get(c);}
 public static void parse(GunConfig c,JsonObject raw){if(c==null)return;CONFIG.remove(c);try{
  if(raw==null||!raw.has("inspect_mesh_fade"))return;var j=raw.getAsJsonObject("inspect_mesh_fade");if(!j.has("enabled")||!j.get("enabled").getAsBoolean())return;
  Set<String>b=new HashSet<>();for(var v:j.getAsJsonArray("bones"))b.add(v.getAsString());if(b.isEmpty())return;
  var a=j.getAsJsonArray("curve");if(a.size()<2)return;float[]t=new float[a.size()],v=new float[a.size()];for(int i=0;i<t.length;i++){var row=a.get(i).getAsJsonArray();if(row.size()!=2)return;t[i]=row.get(0).getAsFloat();v[i]=row.get(1).getAsFloat();if(!Float.isFinite(t[i])||!Float.isFinite(v[i])||t[i]<0||v[i]<0||v[i]>1||(i>0&&t[i]<=t[i-1]))return;}
  if(v[0]!=1||v[v.length-1]!=1)return;CONFIG.put(c,new Policy(Set.copyOf(b),t,v));
 }catch(RuntimeException ignored){}}
}
