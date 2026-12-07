package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.GunConfig;import com.example.taczmeshloader.render.GunFxDepthPolicy;import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.injection.At;import org.spongepowered.asm.mixin.injection.Inject;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value=GunConfig.class,remap=false) public class GunFxDepthConfigMixin {
 @Inject(method="parse",at=@At("RETURN"),require=1) private static void tml$readGunDepth(JsonObject json,CallbackInfoReturnable<GunConfig> ci){GunFxDepthPolicy.parse(ci.getReturnValue(),json);}
}
