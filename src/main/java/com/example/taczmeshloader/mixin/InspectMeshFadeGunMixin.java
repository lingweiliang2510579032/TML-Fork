package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.*;import com.example.taczmeshloader.core.PolyMeshModel;import com.example.taczmeshloader.render.InspectMeshFade;
import com.mojang.blaze3d.vertex.PoseStack;import net.minecraft.world.item.*;import net.minecraft.client.renderer.*;import net.minecraft.resources.ResourceLocation;import java.util.*;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=TaczPolyMeshGunModel.class,remap=false) public abstract class InspectMeshFadeGunMixin {
 @Shadow private String activeSkinId(ItemStack stack){throw new AssertionError();}
 @Shadow private static ResourceLocation toTexFile(ResourceLocation id){throw new AssertionError();}
 @Unique private InspectMeshFade.Policy tml$fadePolicy;
 @Unique private float tml$fadeAlpha=1;
 @Unique private String tml$fadeSkin="base";
 @Inject(method="applyGunConfig",at=@At("RETURN"),remap=false) private void tml$fadeBind(GunConfig c,CallbackInfo ci){tml$fadePolicy=InspectMeshFade.get(c);tml$fadeAlpha=1;}
 @Inject(method="render",at=@At("HEAD"),remap=false) private void tml$fadeFrame(PoseStack ps,ItemStack stack,ItemDisplayContext context,RenderType type,int light,int overlay,CallbackInfo ci){
  tml$fadeAlpha=1;if(tml$fadePolicy!=null&&context.firstPerson()){tml$fadeSkin=activeSkinId(stack);tml$fadeAlpha=tml$fadePolicy.alpha(((TaczPolyMeshGunModel)(Object)this).getInspectProgressSeconds(stack));}
 }
 @Inject(method="render",at=@At("RETURN"),remap=false) private void tml$fadeEnd(PoseStack ps,ItemStack stack,ItemDisplayContext context,RenderType type,int light,int overlay,CallbackInfo ci){tml$fadeAlpha=1;}
 @Redirect(method="renderBoneTexturePass",at=@At(value="INVOKE",target="Lcom/example/taczmeshloader/core/PolyMeshModel;renderBonesSubset(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Ljava/util/Set;IIFFFF)V"),remap=false)
 private void tml$fadeSubset(PolyMeshModel model,PoseStack ps,MultiBufferSource buffers,RenderType original,Set<String>bones,int light,int overlay,float r,float g,float b,float a){
  if(tml$fadePolicy==null||tml$fadeAlpha>=1){model.renderBonesSubset(ps,buffers,original,bones,light,overlay,r,g,b,a);return;}
  Map<String,String>textures=model.getBoneTextures(tml$fadeSkin);Set<String>remaining=new HashSet<>(bones);Map<String,ResourceLocation>chosen=new LinkedHashMap<>();
  for(String bone:bones)if(tml$fadePolicy.bones().contains(bone)&&textures.containsKey(bone)&&!model.isGlowBone(bone)){try{ResourceLocation tex=toTexFile(new ResourceLocation(textures.get(bone)));if(tex!=null){chosen.put(bone,tex);remaining.remove(bone);}}catch(RuntimeException ignored){}}
  if(!remaining.isEmpty())model.renderBonesSubset(ps,buffers,original,remaining,light,overlay,r,g,b,a);
  if(tml$fadeAlpha<=0)return;
  for(var e:chosen.entrySet()){RenderType fade=com.example.taczmeshloader.render.InspectFadeRenderTypes.get(e.getValue());model.renderBonesSubset(ps,buffers,fade,Set.of(e.getKey()),light,overlay,r,g,b,a*tml$fadeAlpha);if(buffers instanceof MultiBufferSource.BufferSource source){if(!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(source))source.endBatch(fade);}}
 }
}
