package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.example.taczmeshloader.tacz.InspectAttachmentPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.item.ItemStack;
@Mixin(value=TaczPolyMeshGunModel.class, remap=false)
public abstract class InspectAttachmentModelMixin {
 @Inject(method="applyGunConfig",at=@At("RETURN"),remap=false)
 private void tml$bindAttachmentPolicy(GunConfig config, CallbackInfo ci) {
  InspectAttachmentPolicy.bind((TaczPolyMeshGunModel)(Object)this,config);
 }
 @Inject(method="getInspectProgressSeconds",at=@At("HEAD"),cancellable=true,remap=false)
 private void tml$liveInspectProgress(ItemStack stack, CallbackInfoReturnable<Float> ci) {
  TaczPolyMeshGunModel model=(TaczPolyMeshGunModel)(Object)this;
  if (InspectAttachmentPolicy.configured(model)) ci.setReturnValue(InspectAttachmentPolicy.liveProgress(model,stack));
 }
}
