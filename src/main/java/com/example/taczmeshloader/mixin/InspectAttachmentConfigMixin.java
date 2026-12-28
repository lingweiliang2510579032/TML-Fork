package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.InspectAttachmentPolicy;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value=GunConfig.class, remap=false)
public abstract class InspectAttachmentConfigMixin {
 @Inject(method="parse",at=@At("RETURN"),remap=false)
 private static void tml$readAttachmentPolicy(JsonObject root, CallbackInfoReturnable<GunConfig> ci) {
  InspectAttachmentPolicy.read(ci.getReturnValue(),root);
 }
}
