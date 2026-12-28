package com.example.taczmeshloader.mixin;
import com.example.taczmeshloader.render.*;import net.minecraft.client.renderer.ShaderInstance;import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.Unique;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value=FxHeldDepth.class,remap=false) public class GunFxDepthUniformMixin {
 @Unique private static boolean tml$gunDepth;
 @Inject(method="prepare",at=@At("HEAD"),require=1) private static void tml$prepareGun(FxParticleSource current,Matrix4f view,Matrix4f pose,CallbackInfo ci){tml$gunDepth=GunFxDepthPolicy.enabled(current)||(current instanceof com.example.taczmeshloader.lrtactical.LrFxSource lr&&lr.isHeldDepthOcclusionEnabled());}
 @Inject(method="uniforms",at=@At("RETURN"),require=1) private static void tml$gunUniform(ShaderInstance shader,int fallback,CallbackInfo ci){shader.safeGetUniform("FxGunOcclusion").set(tml$gunDepth?1f:0f);}
 @Inject(method={"endDraw","invalidate"},at=@At("RETURN"),require=1) private static void tml$resetGun(CallbackInfo ci){tml$gunDepth=false;}
}
