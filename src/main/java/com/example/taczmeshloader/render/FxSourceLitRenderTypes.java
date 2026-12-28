package com.example.taczmeshloader.render;
import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.*;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.io.IOException;import java.util.*;
@EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT,bus = EventBusSubscriber.Bus.MOD)
public final class FxSourceLitRenderTypes extends RenderType {
 private static ShaderInstance shader;private static final Map<String,RenderType> CACHE=new HashMap<>();
 private FxSourceLitRenderTypes(){super("source_lit_unused",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,1536,false,false,()->{},()->{});}
 @SubscribeEvent public static void register(RegisterShadersEvent event)throws IOException{
  CACHE.clear();event.registerShader(new FxSourceLitShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("taczmeshloader", "fx_source_lit"),DefaultVertexFormat.NEW_ENTITY,FxSourceLitShaderInstance.Blend.MASKED),s->shader=s);
 }
 static ShaderInstance shader(){return shader;}
 public static RenderType type(ResourceLocation t0,ResourceLocation t1,ResourceLocation t2,ResourceLocation t3,ResourceLocation t4,ResourceLocation t5,int operation,float unit,int mode,float clip){
  if((mode!=1&&mode!=2)||!Float.isFinite(clip)||clip<0||clip>1)throw new IllegalArgumentException("Source lit requires explicit mode and mask clip");
  if((mode==1&&operation!=509)||(mode==2&&operation!=508))throw new IllegalArgumentException("No certified source-lit graph for operation/mode");
  String key=t0+"|"+t1+"|"+t2+"|"+t3+"|"+t4+"|"+t5+"|"+operation+"|"+unit+"|"+mode+"|"+clip;
  return CACHE.computeIfAbsent(key,k->create("meshy_fx_source_lit",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,1536,false,false,CompositeState.builder()
   .setShaderState(new ShaderStateShard(()->FxCascadeShader.getLit(operation,unit,mode,clip)))
   .setTextureState(MultiTextureStateShard.builder().add(t0,true,false).add(t1,true,false).add(t2,true,false).add(t3,true,false).add(t4,true,false).add(t5,true,false).build())
   .setTransparencyState(NO_TRANSPARENCY).setCullState(NO_CULL).setLightmapState(NO_LIGHTMAP).setOverlayState(NO_OVERLAY)
   .setWriteMaskState(COLOR_DEPTH_WRITE).setDepthTestState(LEQUAL_DEPTH_TEST).createCompositeState(false)));
 }
}
