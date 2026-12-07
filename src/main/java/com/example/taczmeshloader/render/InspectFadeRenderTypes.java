package com.example.taczmeshloader.render;
import com.mojang.blaze3d.vertex.*;import net.minecraft.client.renderer.*;import net.minecraft.resources.ResourceLocation;import java.util.function.Function;
public final class InspectFadeRenderTypes extends RenderType {
 private InspectFadeRenderTypes(String n,VertexFormat f,VertexFormat.Mode m,int s,boolean c,boolean o,Runnable a,Runnable b){super(n,f,m,s,c,o,a,b);}
 private static final Function<ResourceLocation,RenderType> CACHE=net.minecraft.Util.memoize(t->create("inspect_mesh_fade",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,256,true,true,CompositeState.builder().setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER).setTextureState(new RenderStateShard.TextureStateShard(t,false,false)).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL).setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).setWriteMaskState(COLOR_WRITE).createCompositeState(true)));
 public static RenderType get(ResourceLocation t){return CACHE.apply(t);}
}
