package com.example.taczmeshloader.render;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
/** Keep the vanilla numbered sampler inputs valid through VertexBuffer.drawWithShader. */
public final class SurfaceSamplerBinding {
 private SurfaceSamplerBinding() {}
 public static void bind(ShaderInstance shader,String name,int texture) {
  shader.setSampler(name,texture);
  for(int unit=0;unit<12;unit++)if(name.equals("Sampler"+unit)){RenderSystem.setShaderTexture(unit,texture);break;}
 }
}
