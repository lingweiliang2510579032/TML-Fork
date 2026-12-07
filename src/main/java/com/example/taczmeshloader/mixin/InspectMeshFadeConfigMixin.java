package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.tacz.GunConfig;import com.example.taczmeshloader.render.InspectMeshFade;import com.google.gson.JsonObject;import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=GunConfig.class,remap=false) public class InspectMeshFadeConfigMixin {
 @Inject(method="parse",at=@At("RETURN"),remap=false) private static void tml$fadeParse(JsonObject raw,CallbackInfoReturnable<GunConfig> ci){InspectMeshFade.parse(ci.getReturnValue(),raw);}
}
