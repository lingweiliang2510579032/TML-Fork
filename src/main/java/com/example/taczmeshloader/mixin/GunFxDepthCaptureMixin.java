package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.*;import com.example.taczmeshloader.core.PolyMeshModel;import com.example.taczmeshloader.render.*;
import com.mojang.blaze3d.vertex.PoseStack;import net.minecraft.client.Minecraft;import net.minecraft.client.renderer.RenderType;import net.minecraft.world.item.*;
import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.Shadow;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value=TaczPolyMeshGunModel.class,remap=false) public class GunFxDepthCaptureMixin {
 @Shadow private PolyMeshModel polyMeshModel;
 @Inject(method="applyGunConfig",at=@At("RETURN"),require=1) private void tml$bindGunDepth(GunConfig cfg,CallbackInfo ci){GunFxDepthPolicy.bind(this,cfg);}
 @Inject(method="render",at=@At("RETURN"),require=1) private void tml$captureGunDepth(PoseStack pose,ItemStack stack,ItemDisplayContext context,RenderType type,int light,int overlay,CallbackInfo ci){
  if(!context.firstPerson()||com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()||!GunFxDepthPolicy.enabled(this)||polyMeshModel==null)return;
  FxParticleSource source=(FxParticleSource)(Object)this;Minecraft mc=Minecraft.getInstance();
  if(!source.validLocalOwner(mc)||source.activeFxEmitters().isEmpty()||ScreenRenderTracker.isRenderingScreen())return;
  double item=com.tacz.guns.client.event.CameraSetupEvent.ITEM_MODEL_FOV_DYNAMICS.get();double world=com.tacz.guns.client.event.CameraSetupEvent.WORLD_FOV_DYNAMICS.get();
  float scale=item>0&&world>0?(float)(Math.tan(Math.toRadians(item)/2)/Math.tan(Math.toRadians(world)/2)):1f;
  if(!Float.isFinite(scale)||scale<=0)return;
  if((OculusStateGuard.isShaderPipelineLoaded()
          ||com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack())
          &&!OculusStateGuard.isOculusHandPass())return;
  var buffers=mc.renderBuffers().bufferSource();
  if(!MeshyBuffers.endOculusBatch(buffers))buffers.endBatch();
  FxHeldDepth.capture(source,1f,scale,polyMeshModel.wasCutoutDirectVbo());
 }
}
