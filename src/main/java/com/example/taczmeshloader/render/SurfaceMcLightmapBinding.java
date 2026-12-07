package com.example.taczmeshloader.render;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import java.lang.reflect.Field;
/** Reads Minecraft's owned texture without invoking its stateful light-layer setup. */
public final class SurfaceMcLightmapBinding {
 private static final Field LIGHTMAP=ObfuscationReflectionHelper.findField(LightTexture.class,"f_109870_");
 private SurfaceMcLightmapBinding(){}
 public static void bind(ShaderInstance shader){
  var available=shader.getUniform("SurfaceMcLightingEnabled");
  if(available==null)return;
  Minecraft mc=Minecraft.getInstance();
  if(mc==null||mc.level==null||mc.gameRenderer==null){available.set(0);return;}
  int texture;
  try{
   texture=((DynamicTexture)LIGHTMAP.get(mc.gameRenderer.lightTexture())).getId();
  }catch(IllegalAccessException e){throw new IllegalStateException("MC_LIGHTMAP_ACCESS_FAILED",e);}
  SurfaceSamplerBinding.bind(shader,"Sampler6",texture);
  available.set(texture>0?1:0);
 }
}
