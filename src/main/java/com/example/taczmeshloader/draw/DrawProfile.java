package com.example.taczmeshloader.draw;
import com.google.gson.JsonObject;
public record DrawProfile(String gunId, Variant first, Variant normal) {
 public record Variant(String animation,double durationSeconds,String soundMode) {
  public Variant { if(animation==null||animation.isBlank()||animation.length()>128||!Double.isFinite(durationSeconds)||durationSeconds<=0||durationSeconds>60||!"animation".equals(soundMode)) throw new IllegalArgumentException("invalid draw variant"); }
 }
 public static DrawProfile parse(JsonObject j) {
  if(j.get("schema").getAsInt()!=1 || !"item_entity_pickup".equals(j.get("rearm").getAsString()) || !"accepted_draw_start".equals(j.get("consume").getAsString()))throw new IllegalArgumentException("unsupported draw profile");
  String gun=j.get("gun_id").getAsString();if(net.minecraft.resources.ResourceLocation.tryParse(gun)==null)throw new IllegalArgumentException("invalid gun id");
  return new DrawProfile(gun,variant(j.getAsJsonObject("first")),variant(j.getAsJsonObject("normal")));
 }
 private static Variant variant(JsonObject j){return new Variant(j.get("animation").getAsString(),j.get("duration_seconds").getAsDouble(),j.get("sound_mode").getAsString());}
}
